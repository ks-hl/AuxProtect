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
import java.util.function.Consumer;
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
    /**
     * Table names come from metadata, so they are untrusted input for identifier interpolation.
     */
    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[A-Za-z0-9_]+$");
    /**
     * Seconds a streaming MySQL/MariaDB source may spend sending one result set to a paused client.
     */
    static final int STREAMING_WRITE_TIMEOUT_SECONDS = 3600;

    /**
     * Tables whose key contains the uid, so merged uids can clash there.
     */
    private static final Set<String> KEYED_BY_UID = Set.of("auxprotect_userdata_pendinv", "auxprotect_invdiff",
            "auxprotect_userdata_settings");

    /**
     * Unused columns of old databases that are left behind: base table name to lower-case column names.
     */
    private static final Map<String, Set<String>> DROPPED_COLUMNS = Map.of("auxprotect_inventory", Set.of("hasblob"));

    private TableCopier() {
    }

    /**
     * Notified once per copied batch and once at the end of each table, plus once per skipped table.
     */
    public interface ProgressListener {
        void table(String baseName, long rows);

        void skipped(String baseName);

        /**
         * Called once when a table has been copied and committed, with its final row count.
         */
        default void tableDone(String baseName, long rows) {
        }

        /**
         * A line of information for the operator, such as a merged uid.
         */
        default void info(String line) {
        }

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

    /**
     * Drops every AuxProtect table of the connection. The migration lock table is never touched.
     */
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
        return copyAll(src, srcPrefix, dst, dstPrefix, batchSize, listener, Set.of(), Map.of());
    }

    /**
     * Copies like the shorter overload, leaving out the tables in skipBaseNames and translating uid ids.
     *
     * @param uidMap source uid id to the id that replaces it in the uid, target_id and target_id2 columns
     */
    public static Map<String, Long> copyAll(Connection src, String srcPrefix, Connection dst, String dstPrefix,
                                            int batchSize, ProgressListener listener, Set<String> skipBaseNames,
                                            Map<Integer, Integer> uidMap) throws SQLException {
        if (listener == null) {
            listener = ProgressListener.NONE;
        }
        final int batch = batchSize > 0 ? batchSize : DEFAULT_BATCH_SIZE;
        Map<String, Long> rows = new LinkedHashMap<>();
        for (TablePair pair : selectTables(src, srcPrefix, dst, dstPrefix, skipBaseNames, listener::skipped)) {
            rows.put(pair.base(), copyTable(src, pair.source(), dst, pair.target(), pair.base(), batch, listener, uidMap));
        }
        return rows;
    }

    /**
     * One source table to copy, the destination table it goes to and their shared base name.
     */
    private record TablePair(String source, String target, String base) {
    }

    /**
     * Lists the source tables to copy, in source order, checking both identifiers.
     *
     * @param missing called with the base name of each source table the destination does not have
     */
    private static List<TablePair> selectTables(Connection src, String srcPrefix, Connection dst, String dstPrefix,
                                                Set<String> skipBaseNames, Consumer<String> missing) throws SQLException {
        List<String> destinationTables = listTables(dst, dstPrefix);
        List<TablePair> pairs = new ArrayList<>();
        for (String source : listTables(src, srcPrefix)) {
            requireSafeIdentifier(source);
            String base = TransferNames.baseName(source, srcPrefix);
            if (skipBaseNames.contains(base)) {
                continue;
            }
            String target = TransferNames.actualName(base, dstPrefix);
            if (!containsIgnoreCase(destinationTables, target)) {
                missing.accept(base);
                continue;
            }
            requireSafeIdentifier(target);
            pairs.add(new TablePair(source, target, base));
        }
        return pairs;
    }

    /**
     * The columns of a source table to copy, in table order, without the dropped ones.
     */
    private static List<String> columnsToCopy(Connection src, String source, String base) throws SQLException {
        Set<String> dropped = DROPPED_COLUMNS.getOrDefault(base, Set.of());
        return columns(src, source).stream().filter(name -> !dropped.contains(name.toLowerCase(Locale.ROOT))).toList();
    }

    /**
     * Lists the columns copyAll could not copy, as {@code table.column}, over every table it would copy.
     */
    public static List<String> unknownColumns(Connection src, String srcPrefix, Connection dst, String dstPrefix) throws SQLException {
        List<String> unknown = new ArrayList<>();
        for (TablePair pair : selectTables(src, srcPrefix, dst, dstPrefix, Set.of(), base -> {
        })) {
            Set<String> known = destinationColumns(dst, pair.target());
            for (String name : columnsToCopy(src, pair.source(), pair.base())) {
                if (!known.contains(name.toLowerCase(Locale.ROOT))) unknown.add(pair.base() + "." + name);
            }
        }
        return unknown;
    }

    /**
     * Counts the rows of the tables copyAll would copy with the same arguments.
     *
     * @return the sum of the row counts of the source tables that exist in the destination
     */
    public static long countRows(Connection src, String srcPrefix, Connection dst, String dstPrefix,
                                 Set<String> skipBaseNames) throws SQLException {
        long total = 0;
        for (TablePair pair : selectTables(src, srcPrefix, dst, dstPrefix, skipBaseNames, base -> {
        })) {
            try (Statement count = src.createStatement();
                 ResultSet result = count.executeQuery("SELECT COUNT(*) FROM " + pair.source())) {
                if (result.next()) {
                    total += result.getLong(1);
                }
            }
        }
        return total;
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

    /**
     * Writes one row whose uid was merged into another. A clash with the surviving uid's row is
     * resolved by the same rule as the live uid merge: pending inventory keeps the newer time (a tie
     * keeps the existing row); invdiff and userdata_settings keep the existing (surviving uid's) row.
     *
     * @return whether the row was written
     */
    private static boolean writeMergedRow(Connection dst, String target, String base, PreparedStatement statement,
                                          Object[] values, List<Boolean> binaryColumns, int uidIndex, int timeIndex,
                                          int sourceId, ProgressListener listener) throws SQLException {
        int survivor = ((Number) values[uidIndex - 1]).intValue();
        try {
            bindRow(statement, values, binaryColumns);
            statement.executeUpdate();
            return true;
        } catch (SQLException e) {
            String state = e.getSQLState();
            if (state == null || !state.startsWith("23")) {
                throw e;
            }
        }
        boolean replace = false;
        if (base.equals("auxprotect_userdata_pendinv") && timeIndex > 0) {
            try (PreparedStatement find = dst.prepareStatement("SELECT time FROM " + target + " WHERE uid=?")) {
                find.setInt(1, survivor);
                try (ResultSet existing = find.executeQuery()) {
                    Object time = values[timeIndex - 1];
                    replace = existing.next() && time instanceof Number
                            && ((Number) time).longValue() > existing.getLong(1);
                }
            }
        }
        if (replace) {
            try (PreparedStatement delete = dst.prepareStatement("DELETE FROM " + target + " WHERE uid=?")) {
                delete.setInt(1, survivor);
                delete.executeUpdate();
            }
            bindRow(statement, values, binaryColumns);
            statement.executeUpdate();
            return true;
        }
        listener.info("Dropped a " + base + " row of uid " + sourceId + " merged into uid " + survivor
                + ": a row for uid " + survivor + " already exists.");
        return false;
    }

    private static void bindRow(PreparedStatement statement, Object[] values, List<Boolean> binaryColumns)
            throws SQLException {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == null && binaryColumns.get(i)) {
                statement.setNull(i + 1, Types.BINARY);
            } else if (values[i] instanceof byte[]) {
                statement.setBytes(i + 1, (byte[]) values[i]);
            } else {
                statement.setObject(i + 1, values[i]);
            }
        }
    }

    private static long copyTable(Connection src, String source, Connection dst, String target,
                                  String base, int batchSize, ProgressListener listener,
                                  Map<Integer, Integer> uidMap) throws SQLException {
        boolean destinationAutoCommit = dst.getAutoCommit();
        dst.setAutoCommit(false);
        boolean raised = streamsRows(src) && setNetWriteTimeout(src, String.valueOf(STREAMING_WRITE_TIMEOUT_SECONDS), base);
        try {
            Set<String> destinationColumns = destinationColumns(dst, target);
            List<String> columnNames = columnsToCopy(src, source, base);
            for (String name : columnNames) {
                requireSafeIdentifier(name);
                if (!destinationColumns.contains(name.toLowerCase(Locale.ROOT))) {
                    throw new SQLException("Column " + name + " of " + base
                            + " does not exist in the destination.");
                }
            }
            List<Boolean> binaryColumns = new ArrayList<>();
            List<Boolean> uidColumns = new ArrayList<>();
            int uidIndex = -1;
            int timeIndex = -1;

            long rows = 0;
            try (Statement select = createSourceStatement(src, batchSize)) {
                try (ResultSet rs = select.executeQuery("SELECT " + String.join(", ", columnNames) + " FROM " + source)) {
                    ResultSetMetaData meta = rs.getMetaData();
                    int columnCount = meta.getColumnCount();
                    for (int i = 1; i <= columnCount; i++) {
                        binaryColumns.add(isBinary(meta.getColumnType(i)));
                        String lowerName = columnNames.get(i - 1).toLowerCase(Locale.ROOT);
                        if (lowerName.equals("uid")) uidIndex = i;
                        if (lowerName.equals("time")) timeIndex = i;
                        uidColumns.add(!uidMap.isEmpty() && (lowerName.equals("uid")
                                || lowerName.equals("target_id") || lowerName.equals("target_id2")));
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

                    boolean perRow = !uidMap.isEmpty() && uidIndex > 0 && KEYED_BY_UID.contains(base);
                    List<Object[]> deferred = new ArrayList<>();
                    List<Integer> deferredSources = new ArrayList<>();
                    try (PreparedStatement statement = dst.prepareStatement(insert.toString())) {
                        int pending = 0;
                        while (rs.next()) {
                            if (perRow) {
                                Object sourceUid = rs.getObject(uidIndex);
                                if (sourceUid instanceof Number && uidMap.containsKey(((Number) sourceUid).intValue())) {
                                    Object[] values = new Object[columnCount];
                                    for (int i = 1; i <= columnCount; i++) {
                                        if (binaryColumns.get(i - 1)) {
                                            values[i - 1] = rs.getBytes(i);
                                        } else {
                                            values[i - 1] = rs.getObject(i);
                                        }
                                    }
                                    deferredSources.add(((Number) sourceUid).intValue());
                                    values[uidIndex - 1] = uidMap.get(((Number) sourceUid).intValue());
                                    deferred.add(values);
                                    continue;
                                }
                            }
                            for (int i = 1; i <= columnCount; i++) {
                                if (binaryColumns.get(i - 1)) {
                                    byte[] bytes = rs.getBytes(i);
                                    if (bytes == null) {
                                        statement.setNull(i, Types.BINARY);
                                    } else {
                                        statement.setBytes(i, bytes);
                                    }
                                } else if (uidColumns.get(i - 1)) {
                                    Object value = rs.getObject(i);
                                    Integer mapped = value instanceof Number
                                            ? uidMap.get(((Number) value).intValue()) : null;
                                    if (mapped != null) {
                                        statement.setInt(i, mapped);
                                    } else {
                                        statement.setObject(i, value);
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
                        for (int row = 0; row < deferred.size(); row++) {
                            if (writeMergedRow(dst, target, base, statement, deferred.get(row), binaryColumns,
                                    uidIndex, timeIndex, deferredSources.get(row), listener)) {
                                rows++;
                            }
                        }
                    }
                }
            }
            dst.commit();
            listener.table(base, rows);
            listener.tableDone(base, rows);
            return rows;
        } catch (SQLException | RuntimeException e) {
            try {
                dst.rollback();
            } catch (SQLException ignored) {
                // The original failure is the one worth reporting.
            }
            throw e;
        } finally {
            if (raised) setNetWriteTimeout(src, "DEFAULT", base);
            dst.setAutoCommit(destinationAutoCommit);
        }
    }

    /**
     * Sets the session write timeout on a streaming source; returns false when the server refuses.
     */
    private static boolean setNetWriteTimeout(Connection src, String value, String base) {
        try (Statement statement = src.createStatement()) {
            statement.execute("SET SESSION net_write_timeout = " + value);
            return true;
        } catch (SQLException e) {
            AuxProtectAPI.warning("Could not set net_write_timeout for " + base + ": " + e.getMessage());
            return false;
        }
    }

    private static Set<String> destinationColumns(Connection dst, String target) throws SQLException {
        Set<String> out = new HashSet<>();
        for (String name : columns(dst, target)) out.add(name.toLowerCase(Locale.ROOT));
        return out;
    }

    private static List<String> columns(Connection connection, String table) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT * FROM " + table + " WHERE 1=0")) {
            ResultSetMetaData meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                out.add(meta.getColumnLabel(i));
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
