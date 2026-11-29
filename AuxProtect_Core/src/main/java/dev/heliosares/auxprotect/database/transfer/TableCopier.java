package dev.heliosares.auxprotect.database.transfer;

import dev.heliosares.auxprotect.api.AuxProtectAPI;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Copies every AuxProtect table between two JDBC connections, no matter the engine.
 *
 * <p>The list of tables is read from the source database's metadata, so a table added by a future
 * plugin version is copied without touching this class. The destination's schema is never created
 * here: {@link dev.heliosares.auxprotect.database.SQLManager} owns the DDL, and a table missing from
 * the destination means the platform does not have it (for example a Spigot-only table exported to
 * a proxy) and is reported as skipped rather than treated as an error.
 */
public final class TableCopier {
    public static final int DEFAULT_BATCH_SIZE = 5000;
    /** Table names come from metadata, so they are untrusted input for identifier interpolation. */
    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[A-Za-z0-9_]+$");
    /** Seconds a streaming MySQL/MariaDB source may spend sending one result set to a paused client. */
    static final int STREAMING_WRITE_TIMEOUT_SECONDS = 3600;

    private TableCopier() {
    }

    /** Notified once per copied batch and once at the end of each table, plus once per skipped table. */
    public interface ProgressListener {
        void table(String baseName, long rows);

        void skipped(String baseName);

        ProgressListener NONE = new ProgressListener() {
            @Override
            public void table(String baseName, long rows) {
            }

            @Override
            public void skipped(String baseName) {
            }
        };
    }

    /**
     * The AuxProtect tables of a connection, sorted, as actual (prefixed) names.
     *
     * <p>The filtering happens in Java instead of in the metadata pattern because {@code _} is a
     * wildcard in those patterns.
     */
    public static List<String> listTables(Connection connection, String prefix) throws SQLException {
        List<String> out = new ArrayList<>();
        DatabaseMetaData meta = connection.getMetaData();
        try (ResultSet rs = meta.getTables(connection.getCatalog(), null, "%", new String[]{"TABLE"})) {
            while (rs.next()) {
                String name = rs.getString("TABLE_NAME");
                if (TransferNames.isAuxProtectTable(name, prefix)) {
                    out.add(name);
                }
            }
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /**
     * Whether the connection holds data worth protecting: a row in any AuxProtect table except the
     * ones a fresh install fills by itself (the version and last-key tables). Without that
     * exception every newly installed database would look non-empty.
     */
    public static boolean hasData(Connection connection, String prefix) throws SQLException {
        for (String table : listTables(connection, prefix)) {
            if (TransferNames.isBookkeepingTable(table, prefix)) {
                continue;
            }
            requireSafeIdentifier(table);
            try (Statement statement = connection.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT 1 FROM " + table + " LIMIT 1")) {
                if (rs.next()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Drops every AuxProtect table of the connection. The migration lock table is never touched. */
    public static void dropAll(Connection connection, String prefix) throws SQLException {
        for (String table : listTables(connection, prefix)) {
            requireSafeIdentifier(table);
            try (Statement statement = connection.createStatement()) {
                statement.execute("DROP TABLE IF EXISTS " + table);
            }
        }
    }

    /**
     * Copies every source table that also exists in the destination.
     *
     * @return base name to number of rows copied, in the order the source tables were listed
     */
    public static Map<String, Long> copyAll(Connection src, String srcPrefix, Connection dst, String dstPrefix,
                                            int batchSize, ProgressListener listener) throws SQLException {
        if (listener == null) {
            listener = ProgressListener.NONE;
        }
        final int batch = batchSize > 0 ? batchSize : DEFAULT_BATCH_SIZE;
        List<String> destinationTables = listTables(dst, dstPrefix);
        Map<String, Long> rows = new LinkedHashMap<>();
        for (String source : listTables(src, srcPrefix)) {
            requireSafeIdentifier(source);
            String base = TransferNames.baseName(source, srcPrefix);
            String target = TransferNames.actualName(base, dstPrefix);
            if (!containsIgnoreCase(destinationTables, target)) {
                listener.skipped(base);
                continue;
            }
            requireSafeIdentifier(target);
            rows.put(base, copyTable(src, source, dst, target, base, batch, listener));
        }
        return rows;
    }

    /**
     * The statement that reads a source table. A MySQL or MariaDB source streams one row at a time
     * through Connector/J's row streaming mode; every other driver is asked for the batch size.
     */
    private static Statement createSourceStatement(Connection src, int batchSize) throws SQLException {
        if (streamsRows(src)) {
            Statement select = src.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
            try {
                select.setFetchSize(Integer.MIN_VALUE);
            } catch (SQLException e) {
                select.close();
                throw e;
            }
            return select;
        }
        Statement select = src.createStatement();
        try {
            select.setFetchSize(batchSize);
        } catch (SQLFeatureNotSupportedException ignored) {
            // Streaming is an optimisation; the driver may not support it.
        }
        return select;
    }

    /**
     * Whether the source is MySQL or MariaDB. Connector/J buffers a whole result set unless cursor
     * fetch is enabled, which this connection does not do, so a positive fetch size is not enough.
     */
    private static boolean streamsRows(Connection src) throws SQLException {
        String product = src.getMetaData().getDatabaseProductName();
        if (product == null) {
            return false;
        }
        String lower = product.toLowerCase(Locale.ROOT);
        return lower.contains("mysql") || lower.contains("mariadb");
    }

    private static long copyTable(Connection src, String source, Connection dst, String target,
                                  String base, int batchSize, ProgressListener listener) throws SQLException {
        boolean destinationAutoCommit = dst.getAutoCommit();
        dst.setAutoCommit(false);
        Integer previousWriteTimeout = streamsRows(src) ? raiseNetWriteTimeout(src, base) : null;
        try {
            Set<String> destinationColumns = destinationColumns(dst, target);
            List<String> columnNames = new ArrayList<>();
            List<Boolean> binaryColumns = new ArrayList<>();

            long rows = 0;
            try (Statement select = createSourceStatement(src, batchSize)) {
                try (ResultSet rs = select.executeQuery("SELECT * FROM " + source)) {
                    ResultSetMetaData meta = rs.getMetaData();
                    int columnCount = meta.getColumnCount();
                    for (int i = 1; i <= columnCount; i++) {
                        String name = meta.getColumnLabel(i);
                        requireSafeIdentifier(name);
                        if (!destinationColumns.contains(name.toLowerCase(Locale.ROOT))) {
                            throw new SQLException("Column " + name + " of " + base
                                    + " does not exist in the destination.");
                        }
                        columnNames.add(name);
                        binaryColumns.add(isBinary(meta.getColumnType(i)));
                    }

                    try (Statement clear = dst.createStatement()) {
                        clear.executeUpdate("DELETE FROM " + target);
                    }

                    StringBuilder insert = new StringBuilder("INSERT INTO ").append(target).append(" (");
                    insert.append(String.join(", ", columnNames)).append(") VALUES (");
                    for (int i = 0; i < columnCount; i++) {
                        if (i > 0) {
                            insert.append(", ");
                        }
                        insert.append('?');
                    }
                    insert.append(')');

                    try (PreparedStatement statement = dst.prepareStatement(insert.toString())) {
                        int pending = 0;
                        while (rs.next()) {
                            for (int i = 1; i <= columnCount; i++) {
                                if (binaryColumns.get(i - 1)) {
                                    byte[] bytes = rs.getBytes(i);
                                    if (bytes == null) {
                                        statement.setNull(i, Types.BINARY);
                                    } else {
                                        statement.setBytes(i, bytes);
                                    }
                                } else {
                                    statement.setObject(i, rs.getObject(i));
                                }
                            }
                            statement.addBatch();
                            pending++;
                            rows++;
                            if (pending >= batchSize) {
                                statement.executeBatch();
                                pending = 0;
                                listener.table(base, rows);
                            }
                        }
                        if (pending > 0) {
                            statement.executeBatch();
                        }
                    }
                }
            }
            dst.commit();
            listener.table(base, rows);
            return rows;
        } catch (SQLException | RuntimeException e) {
            try {
                dst.rollback();
            } catch (SQLException ignored) {
                // The original failure is the one worth reporting.
            }
            throw e;
        } finally {
            if (previousWriteTimeout != null) {
                restoreNetWriteTimeout(src, previousWriteTimeout, base);
            }
            dst.setAutoCommit(destinationAutoCommit);
        }
    }

    /**
     * Raises the session write timeout for a streaming copy and returns the previous value, or null when it cannot be restored.
     */
    private static Integer raiseNetWriteTimeout(Connection src, String base) {
        Integer previous = null;
        try (Statement statement = src.createStatement();
             ResultSet rs = statement.executeQuery("SELECT @@SESSION.net_write_timeout")) {
            if (rs.next()) {
                int value = rs.getInt(1);
                if (!rs.wasNull()) {
                    previous = value;
                }
            }
        } catch (SQLException e) {
            AuxProtectAPI.warning("Could not read net_write_timeout for " + base + ", streaming without raising it: " + e.getMessage());
            return null;
        }
        if (previous == null) {
            // Nothing to restore, so raising it here would leave the session changed for good.
            AuxProtectAPI.warning("Could not read net_write_timeout for " + base
                    + ", streaming without raising it: the server returned no usable value");
            return null;
        }
        try (Statement statement = src.createStatement()) {
            statement.execute("SET SESSION net_write_timeout = " + STREAMING_WRITE_TIMEOUT_SECONDS);
        } catch (SQLException e) {
            AuxProtectAPI.warning("Could not raise net_write_timeout for " + base + ": " + e.getMessage());
            return null;
        }
        return previous;
    }

    private static void restoreNetWriteTimeout(Connection src, int previous, String base) {
        try (Statement statement = src.createStatement()) {
            statement.execute("SET SESSION net_write_timeout = " + previous);
        } catch (SQLException e) {
            AuxProtectAPI.warning("Could not restore net_write_timeout for " + base + ": " + e.getMessage());
        }
    }

    private static Set<String> destinationColumns(Connection dst, String target) throws SQLException {
        Set<String> out = new HashSet<>();
        try (Statement statement = dst.createStatement();
             ResultSet rs = statement.executeQuery("SELECT * FROM " + target + " WHERE 1=0")) {
            ResultSetMetaData meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                out.add(meta.getColumnLabel(i).toLowerCase(Locale.ROOT));
            }
        }
        return out;
    }

    private static boolean isBinary(int jdbcType) {
        return jdbcType == Types.BINARY || jdbcType == Types.VARBINARY || jdbcType == Types.LONGVARBINARY
                || jdbcType == Types.BLOB;
    }

    private static boolean containsIgnoreCase(List<String> names, String name) {
        for (String other : names) {
            if (other.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    private static void requireSafeIdentifier(String name) throws SQLException {
        if (name == null || !SAFE_IDENTIFIER.matcher(name).matches()) {
            throw new SQLException("Unsafe table or column name: " + name);
        }
    }
}
