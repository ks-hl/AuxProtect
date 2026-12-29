package dev.heliosares.auxprotect.database.transfer;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.database.MigrationManager;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;
import dev.kshl.kshlib.exceptions.BusyException;
import dev.kshl.kshlib.function.ConnectionFunction;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Moves the whole database between the live (MySQL) database and a SQLite file.
 *
 * <p>Both directions pause logging for their duration ({@link SQLManager#beginTransfer()}), work
 * asynchronously and refuse to overwrite data unless {@code confirm} is given. Every message is
 * left to the command layer; this class only reports a status.
 *
 * <p>An import that fails half way leaves the MySQL tables incomplete (the DDL commits implicitly
 * on MySQL) and has to be rerun with {@code -confirm}.
 */
public class TransferService {
    /**
     * Rows per insert batch; also the listener granularity.
     */
    private static final int BATCH_SIZE = TableCopier.DEFAULT_BATCH_SIZE;
    /**
     * A whole database copy may take a while; the connection is held for up to ten minutes.
     */
    private static final long TRANSFER_TIMEOUT_MS = 10L * 60L * 1000L;

    private final IAuxProtect plugin;

    public TransferService(IAuxProtect plugin) {
        this.plugin = plugin;
    }

    public enum Status {
        OK,
        NOT_MYSQL,
        NOT_CONNECTED,
        BUSY,
        BAD_NAME,
        FILE_EXISTS,
        FILE_MISSING,
        NOT_AUXPROTECT_DB,
        VERSION_MISMATCH,
        DATA_EXISTS,
        FAILED
    }

    /**
     * Outcome of a transfer; message wording lives in the command layer.
     */
    public static final class TransferResult {
        private final Status status;
        private final Map<String, Long> rows;
        private final List<String> skipped;
        private final int fileVersion;
        private final String detail;
        private final int merged;

        private TransferResult(Status status, Map<String, Long> rows, List<String> skipped, int fileVersion,
                               String detail, int merged) {
            this.merged = merged;
            this.status = status;
            this.rows = Collections.unmodifiableMap(rows);
            this.skipped = Collections.unmodifiableList(skipped);
            this.fileVersion = fileVersion;
            this.detail = detail;
        }

        private static TransferResult of(Status status, String detail) {
            return new TransferResult(status, new LinkedHashMap<>(), new ArrayList<>(), 0, detail, 0);
        }

        private static TransferResult ok(Map<String, Long> rows, List<String> skipped, int merged) {
            return new TransferResult(Status.OK, rows, skipped, 0, null, merged);
        }

        private static TransferResult versionMismatch(int found) {
            return new TransferResult(Status.VERSION_MISMATCH, new LinkedHashMap<>(), new ArrayList<>(), found, null, 0);
        }

        private static TransferResult failed(Throwable e) {
            String detail = e.getMessage();
            if (detail == null || detail.isBlank()) {
                detail = e.getClass().getSimpleName();
            }
            return of(Status.FAILED, detail);
        }

        public Status getStatus() {
            return status;
        }

        /**
         * Base table name to rows copied, in the order the tables were listed.
         */
        public Map<String, Long> getRows() {
            return rows;
        }

        /**
         * Base names of tables that do not exist on the destination platform.
         */
        public List<String> getSkipped() {
            return skipped;
        }

        /**
         * How many uids an import merged into another because the destination treats them as equal.
         */
        public int getMerged() {
            return merged;
        }

        public int getFileVersion() {
            return fileVersion;
        }

        public String getDetail() {
            return detail;
        }

        public long getTotalRows() {
            long total = 0;
            for (long rows : this.rows.values()) {
                total += rows;
            }
            return total;
        }
    }

    /**
     * Writes the whole live database into a SQLite file under plugins/AuxProtect/database.
     */
    public TransferResult export(String fileName, boolean confirm) {
        return export(fileName, confirm, null);
    }

    /**
     * Like the two-argument export, reporting row progress to the sink when it is not null.
     */
    public TransferResult export(String fileName, boolean confirm, TransferProgress.Sink sink) {
        File directory = databaseDirectory();
        File target;
        try {
            target = TransferNames.resolve(directory, fileName);
        } catch (IllegalArgumentException e) {
            return TransferResult.of(Status.BAD_NAME, e.getMessage());
        }
        SQLManager sql = plugin.getSqlManager();
        TransferResult precheck = precheck(sql);
        if (precheck != null) {
            return precheck;
        }
        if (!sql.beginTransfer()) {
            return TransferResult.of(Status.BUSY, null);
        }
        File temp = new File(directory, target.getName() + ".tmp");
        try {
            if (target.exists() && !confirm) {
                return TransferResult.of(Status.FILE_EXISTS, target.getName());
            }
            if (!directory.isDirectory() && !directory.mkdirs()) {
                return TransferResult.of(Status.FAILED, "Unable to create " + directory.getAbsolutePath());
            }
            // A previous run may have died before the move; it must not be mistaken for the
            // finished copy.
            Files.deleteIfExists(temp.toPath());

            SQLManager.buildEmptySqliteDatabase(plugin, temp, sql);

            List<String> skipped = new ArrayList<>();
            TransferProgress[] progress = new TransferProgress[1];
            TableCopier.ProgressListener listener = listener(skipped, progress);
            String sourcePrefix = TransferNames.normalizePrefix(sql.getTablePrefix());
            Map<String, Long> rows;
            try (Connection to = openSqlite(temp)) {
                rows = withSnapshot(sql, from -> {
                    if (sink != null) {
                        progress[0] = new TransferProgress(
                                TableCopier.countRows(from, sourcePrefix, to, "", Set.of()), sink);
                    }
                    Map<String, Long> copied = TableCopier.copyAll(
                            from, sourcePrefix, to, "", BATCH_SIZE, listener);
                    if (progress[0] != null) {
                        progress[0].finish();
                    }
                    return copied;
                });
            }
            moveIntoPlace(temp, target);
            return TransferResult.ok(rows, skipped, 0);
        } catch (Throwable e) {
            deleteQuietly(temp);
            plugin.print(e);
            return TransferResult.failed(e);
        } finally {
            sql.endTransfer();
        }
    }

    /**
     * Replaces the live database's AuxProtect tables with the contents of a SQLite file.
     *
     * <p>A file without the AuxProtect version table, or without a version row, is not accepted as
     * an AuxProtect database; the schema version must match this build exactly, because no
     * migration runs here.
     */
    public TransferResult importFile(String fileName, boolean confirm) {
        return importFile(fileName, confirm, null);
    }

    /**
     * Like the two-argument import, reporting row progress to the sink when it is not null.
     */
    public TransferResult importFile(String fileName, boolean confirm, TransferProgress.Sink sink) {
        File directory = databaseDirectory();
        File source;
        try {
            source = TransferNames.resolve(directory, fileName);
        } catch (IllegalArgumentException e) {
            return TransferResult.of(Status.BAD_NAME, e.getMessage());
        }
        SQLManager sql = plugin.getSqlManager();
        TransferResult precheck = precheck(sql);
        if (precheck != null) {
            return precheck;
        }
        if (!sql.beginTransfer()) {
            return TransferResult.of(Status.BUSY, null);
        }
        try {
            // Checked before opening: the SQLite driver creates a missing file.
            if (!source.isFile()) {
                return TransferResult.of(Status.FILE_MISSING, source.getName());
            }
            String prefix = TransferNames.normalizePrefix(sql.getTablePrefix());
            List<String> skipped = new ArrayList<>();
            TransferProgress[] progress = new TransferProgress[1];
            TableCopier.ProgressListener listener = listener(skipped, progress);
            Map<String, Long> rows;
            AtomicInteger mergedHolder = new AtomicInteger();
            try (Connection from = openSqlite(source)) {
                int version = readFileVersion(from);
                if (version < 0) {
                    return TransferResult.of(Status.NOT_AUXPROTECT_DB, source.getName());
                }
                if (version != MigrationManager.TARGET_DB_VERSION) {
                    return TransferResult.versionMismatch(version);
                }
                boolean hasData = sql.execute(
                        (ConnectionFunction<Boolean>) connection -> TableCopier.hasData(connection, prefix),
                        TRANSFER_TIMEOUT_MS);
                if (hasData && !confirm) {
                    return TransferResult.of(Status.DATA_EXISTS, null);
                }
                List<String> unknown = unknownColumns(from, directory, sql);
                if (!unknown.isEmpty()) {
                    return TransferResult.of(Status.FAILED, "Unknown columns: " + String.join(", ", unknown) + ". Nothing was changed.");
                }
                try {
                    rows = sql.execute((ConnectionFunction<Map<String, Long>>) connection -> {
                        UidImport uids = UidImport.stage(from, connection, prefix, listener);
                        mergedHolder.set(uids.mergedCount());
                        try {
                            TableCopier.dropAll(connection, prefix);
                            sql.recreateSchema(connection);
                            if (sink != null) {
                                progress[0] = new TransferProgress(
                                        TableCopier.countRows(from, "", connection, prefix, Set.of()), sink);
                            }
                            long uidRows = uids.copyInto(connection, TransferNames.actualName("auxprotect_uids", prefix));
                            if (uids.hasStaging()) {
                                listener.table("auxprotect_uids", uidRows);
                                listener.tableDone("auxprotect_uids", uidRows);
                            }
                            Map<String, Long> copied = TableCopier.copyAll(from, "", connection, prefix, BATCH_SIZE,
                                    listener, Set.of("auxprotect_uids"), uids.merges());
                            Map<String, Long> all = new LinkedHashMap<>();
                            if (uids.hasStaging()) {
                                all.put("auxprotect_uids", uidRows);
                            }
                            all.putAll(copied);
                            if (progress[0] != null) {
                                progress[0].finish();
                            }
                            return all;
                        } finally {
                            uids.dropStaging(connection);
                        }
                    }, TRANSFER_TIMEOUT_MS);
                } finally {
                    // The queued entries carry uids of the data that was just replaced, and every
                    // cache (uids, usernames, blobs, worlds, last keys) describes the old tables.
                    // This runs on failure too, because a failed import leaves a mixed database.
                    try {
                        sql.reloadCaches();
                    } catch (SQLException e) {
                        plugin.print(e);
                    }
                    sql.discardPendingEntries();
                }
            }
            return TransferResult.ok(rows, skipped, mergedHolder.get());
        } catch (Throwable e) {
            plugin.print(e);
            return TransferResult.failed(e);
        } finally {
            sql.endTransfer();
        }
    }

    /**
     * The columns of the file that a new database of this version does not have.
     *
     * <p>Compared with a fresh schema: the live tables may still hold columns an import drops with them.
     */
    private List<String> unknownColumns(Connection from, File directory, SQLManager sql) throws SQLException, IOException {
        File fresh = File.createTempFile("import-check-", ".tmp", directory);
        try {
            SQLManager.buildEmptySqliteDatabase(plugin, fresh, sql);
            try (Connection to = openSqlite(fresh)) {
                return TableCopier.unknownColumns(from, "", to, "");
            }
        } finally {
            for (String suffix : List.of("", "-wal", "-shm")) deleteQuietly(new File(fresh.getPath() + suffix));
        }
    }

    /**
     * Checks both directions share, in the order the round prescribes.
     */
    private TransferResult precheck(SQLManager sql) {
        if (!sql.isMySQL()) {
            return TransferResult.of(Status.NOT_MYSQL, null);
        }
        if (!sql.isConnectedAndInitDone()) {
            return TransferResult.of(Status.NOT_CONNECTED, null);
        }
        return null;
    }

    private File databaseDirectory() {
        return new File(plugin.getDataFolder(), "database");
    }

    private TableCopier.ProgressListener listener(List<String> skipped, TransferProgress[] progress) {
        return new TableCopier.ProgressListener() {
            @Override
            public void table(String baseName, long rows) {
                plugin.debug("Transferred " + rows + " rows of " + baseName, 4);
                if (progress[0] != null) {
                    progress[0].table(baseName, rows);
                }
            }

            @Override
            public void tableDone(String baseName, long rows) {
                if (progress[0] != null) {
                    progress[0].tableDone(baseName, rows);
                }
            }

            @Override
            public void skipped(String baseName) {
                skipped.add(baseName);
            }

            @Override
            public void info(String line) {
                plugin.info(line);
            }
        };
    }

    private static Connection openSqlite(File file) throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
    }

    /**
     * The newest stored schema version, or -1 when the file has no version table or no version
     * row (which means it was never created by AuxProtect).
     */
    private static int readFileVersion(Connection connection) throws SQLException {
        String table = Table.AUXPROTECT_VERSION.name().toLowerCase(Locale.ROOT);
        try (Statement statement = connection.createStatement()) {
            try (ResultSet rs = statement.executeQuery(
                    "SELECT version FROM " + table + " ORDER BY time DESC LIMIT 1")) {
                return rs.next() ? rs.getInt(1) : -1;
            }
        } catch (SQLException e) {
            return -1;
        }
    }

    private static void moveIntoPlace(File temp, File target) throws IOException {
        try {
            Files.move(temp.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteQuietly(File file) {
        try {
            Files.deleteIfExists(file.toPath());
        } catch (IOException ignored) {
            // The next export deletes a stale temporary file itself.
        }
    }

    /**
     * Runs a copy against the live database inside a single consistent read snapshot, so rows
     * inserted while the copy runs (there are none: logging is paused, but another server may
     * write) cannot make the export inconsistent. MySQL only: SQLite serialises writers against
     * the read transaction by itself.
     */
    private <T> T withSnapshot(SQLManager sql, ConnectionFunction<T> task) throws SQLException, BusyException {
        return sql.execute(connection -> {
            boolean snapshot = sql.isMySQL();
            if (snapshot) {
                beginConsistentSnapshot(connection);
            }
            T result;
            try {
                result = task.apply(connection);
            } catch (SQLException | RuntimeException e) {
                if (snapshot) {
                    try {
                        endConsistentSnapshot(connection, false);
                    } catch (SQLException ignored) {
                        // The copy's own failure is the one worth reporting.
                    }
                }
                throw e;
            }
            if (snapshot) {
                endConsistentSnapshot(connection, true);
            }
            return result;
        }, TRANSFER_TIMEOUT_MS);
    }

    private static void beginConsistentSnapshot(Connection connection) throws SQLException {
        connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.execute("START TRANSACTION WITH CONSISTENT SNAPSHOT");
        } catch (SQLException e) {
            connection.setAutoCommit(true);
            throw e;
        }
    }

    private static void endConsistentSnapshot(Connection connection, boolean commit) throws SQLException {
        try {
            if (commit) {
                connection.commit();
            } else {
                connection.rollback();
            }
        } finally {
            connection.setAutoCommit(true);
        }
    }
}
