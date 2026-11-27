package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.kshl.kshlib.sql.SQLSet;
import jakarta.annotation.Nullable;
import lombok.Getter;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConnection;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Runs the database migration as ordered per-version steps, all inside the one transaction opened
 * by {@link SQLManager#init(Connection)}.
 *
 * <p>Adding a migration step:
 * <ol>
 *   <li>Bump {@link #TARGET_DB_VERSION} to N.</li>
 *   <li>Add {@code migrationActions.put(N, new MigrationAction(necessary, preTables, postTables))}
 *       in the constructor; the three argument form takes a pre-migration backup, so pass
 *       {@code warrantsBackup} false when the step has nothing to lose on SQLite.</li>
 *   <li>Steps run in ascending order inside the one transaction. Each step is stamped by
 *       {@code postTables} after its post action, so a step must NOT call {@code setVersion}.</li>
 *   <li>Steps below {@link #FIRST_STEP} (20) never run. Databases at 15-19 all start at step 20
 *       because versions 16-19 never shipped.</li>
 *   <li>Write idempotent phases, as step 20 does, and add a fixture for the previous version.</li>
 * </ol>
 */
public class MigrationManager {
    public static final int TARGET_DB_VERSION = 21;
    /**
     * Versions 16-19 never shipped; every database at 15-19 starts at step 20, which folds them. A
     * future step N is added as another map entry and TARGET_DB_VERSION is raised to N.
     */
    static final int FIRST_STEP = 20;

    /** Times below this are raw milliseconds; anything above is already a scaled snowflake. */
    private static final long UNSCALED_LIMIT = 100_000_000_000_000L;
    static final String LOCK_TABLE = "auxprotect_migration_lock";
    /** The lock row's name; one row per database, whatever the table prefix is. */
    private static final String LOCK_ROW = "migration";
    /** MySQL-only column used to target rows by a stable id while deduplicating. */
    private static final String HELPER_COLUMN = "ap_migration_row";

    /**
     * The migration lock lives beside the data it protects, so it carries the table prefix like
     * every other AuxProtect table. The unprefixed name is only the base tests and
     * {@link dev.heliosares.auxprotect.database.transfer.TransferNames} know.
     */
    private String lockTable() {
        return sql.getTablePrefix() + LOCK_TABLE;
    }

    private String lockTableDdl() {
        return "CREATE TABLE IF NOT EXISTS " + lockTable() + " (name varchar(64) PRIMARY KEY, acquired BIGINT)";
    }

    private String clearLockStatement() {
        return "DELETE FROM " + lockTable() + " WHERE name='" + LOCK_ROW + "'";
    }

    private final SQLManager sql;
    private final Connection connection;
    private final IAuxProtect plugin;
    private final Map<Integer, MigrationAction> migrationActions;
    private final SQLSet.Int migrationTaskSet;
    private final int target;
    private boolean isMigrating;
    private int firstStep;
    private boolean stepsPending;
    /** Test-only hook that runs after the uid merge; production leaves it null. */
    @Nullable
    static MigrateRunnable failureHook;
    /**
     * Test-only hook that runs between the copy and its verification, so a test can corrupt the
     * target. It receives the source connection so the test can assert the copy was taken inside
     * the read transaction. Production leaves it null.
     */
    @Nullable
    static Consumer<Connection> verificationHook;
    /** Test-only override of the target version; production leaves it null. */
    @Nullable
    static Integer targetOverride;
    /** Test-only extra migration steps; production leaves it empty. */
    static final Map<Integer, MigrationAction> extraActions = new HashMap<>();
    private Connection lockConnection;
    private boolean lockHeld;
    /** The backup this start wrote, if any; pruning never removes it. */
    @Nullable
    private File lastBackup;
    private int storedVersion;
    @Getter
    private int version;
    @Getter
    private int originalVersion;
    @Getter
    private int complete;
    @Getter
    private int total;
    private int migratingToVersion;

    MigrationManager(SQLManager sql, Connection connection, IAuxProtect plugin) {
        this.sql = sql;
        this.plugin = plugin;
        this.connection = connection;
        this.migrationTaskSet = new SQLSet.Int(sql, Table.AUXPROTECT_MIGRATION_TASKS.toString(), false);

        this.target = targetOverride != null ? targetOverride : TARGET_DB_VERSION;

        HashMap<Integer, MigrationAction> migrationActions = new HashMap<>();
        // Step 20 folds the phases of the never-shipped versions 16-19 and is idempotent, so a start
        // that dies half way through simply runs the same phases again.
        migrationActions.put(20, new MigrationAction(true, this::preMigrate, this::postMigrate));
        // Step 21 only widens an existing column on MySQL, so it has no pre-table phase.
        migrationActions.put(21, new MigrationAction(true, null, this::postWidenBlobs, false));
        migrationActions.putAll(extraActions);
        this.migrationActions = Collections.unmodifiableMap(migrationActions);

        for (int v : stepsToRun(FIRST_STEP - 1, target)) {
            if (!migrationActions.containsKey(v)) {
                throw new IllegalArgumentException("Improperly defined migration actions. DBVERSION=" + target + " missing action=" + v);
            }
        }
    }

    /**
     * The versions a database at {@code stored} runs, in ascending order: everything from the first
     * real step up to {@code target}. Empty when the database is already at or past the target.
     */
    static List<Integer> stepsToRun(int stored, int target) {
        List<Integer> steps = new ArrayList<>();
        for (int i = Math.max(stored + 1, FIRST_STEP); i <= target; i++) {
            steps.add(i);
        }
        return steps;
    }

    public String getProgressString() {
        if (!isMigrating()) return null;
        if (migratingToVersion <= 0) return null;
        int progressPercentage = (int) Math.floor((double) getComplete() / getTotal() * 100);
        return String.format("Migration to v%d %d%% complete. (%d/%d). DO NOT INTERRUPT", migratingToVersion, progressPercentage, getComplete(), getTotal());
    }

    private void setVersion(int version) throws SQLException {
        // Two steps can stamp within the same millisecond, and every reader picks the row with the
        // newest time. A strictly increasing time keeps that choice unambiguous, so a future step is
        // not re-run because its predecessor's row happened to sort first.
        long latest = sql.query(connection, "SELECT COALESCE(MAX(time), 0) FROM " + Table.AUXPROTECT_VERSION,
                rs -> rs.next() ? rs.getLong(1) : 0);
        long time = Math.max(System.currentTimeMillis(), latest + 1);
        sql.execute(connection, "INSERT INTO " + Table.AUXPROTECT_VERSION + " (time,version) VALUES (?,?)", time, this.version = version);
        plugin.info("Done migrating to version " + version);
    }

    boolean isMigrating() {
        return isMigrating;
    }

    /**
     * Takes a backup of the SQLite file and claims the migration lock, before the migration
     * transaction is opened.
     *
     * <p>MySQL gets a second connection with auto-commit, because a lock row written inside the
     * migration transaction would be invisible to another server and would vanish on rollback.
     * SQLite already allows a single writer, so there the lock row is written inside the migration
     * transaction (see {@link #preTables()}) and disappears with it if the run fails.
     */
    void prepare() throws SQLException {
        storedVersion = readStoredVersion(connection);
        if (storedVersion <= 0 || storedVersion >= target) {
            pruneBackups();
            return;
        }
        if (plannedStepWarrantsBackup(storedVersion)) {
            backup(storedVersion);
        }
        if (sql.isMySQL()) {
            lockConnection = sql.openMigrationConnection();
            sql.execute(lockConnection, lockTableDdl());
            acquireLock(lockConnection);
        }
        pruneBackups();
    }

    /**
     * Whether any planned step is necessary and asks for a backup. A run that only does work with
     * nothing to lose, such as widening a column on MySQL, leaves the SQLite file alone.
     */
    private boolean plannedStepWarrantsBackup(int storedVersion) {
        for (int step : stepsToRun(storedVersion, target)) {
            MigrationAction action = migrationActions.get(step);
            if (action != null && action.necessary() && action.warrantsBackup()) {
                return true;
            }
        }
        return false;
    }

    private int readStoredVersion(Connection connection) throws SQLException {
        if (!sql.tableExists(connection, Table.AUXPROTECT_VERSION.toString())) {
            return 0;
        }
        return sql.query(connection, "SELECT version FROM " + Table.AUXPROTECT_VERSION + " ORDER BY time DESC LIMIT 1",
                rs -> rs.next() ? rs.getInt(1) : 0);
    }

    private void backup(int storedVersion) throws SQLException {
        if (sql.isMySQL()) {
            plugin.warning("MySQL: no automatic backup can be made before migrating to v" + target
                    + ". Make sure you have your own backup; this migration cannot be undone.");
            return;
        }
        File file = sql.getSqliteFile();
        // Read inside the read transaction the copy runs through, so the value cannot go stale
        // while the backup is being taken.
        int sourcePages = sql.query(connection, "PRAGMA page_count", rs -> rs.next() ? rs.getInt(1) : -1);
        if (sourcePages < 0) {
            throw new SQLException("Unable to read the page count of " + file + " before migrating to v"
                    + target + ". Refusing to migrate without a verified backup.");
        }
        // The online backup API overwrites an existing destination, so the epoch has to be fine
        // enough that two attempts in the same second get different names; otherwise the second
        // start would silently replace the first backup.
        File backup = new File(file.getAbsolutePath() + ".pre-v" + storedVersion + "-" + System.currentTimeMillis() + ".bak");
        writeBackup(connection, backup, sourcePages, target);
        lastBackup = backup;
        plugin.info("Created a pre-migration backup at " + backup.getAbsolutePath());
    }

    /**
     * Deletes every pre-migration backup of this database whose name says it is older than the
     * configured retention. Runs on every SQLite start, after this start's backup, and never fails
     * the start.
     */
    void pruneBackups() {
        try {
            if (sql.isMySQL()) return;
            File file = sql.getSqliteFile();
            if (file == null || plugin.getAPConfig() == null) return;
            int days = plugin.getAPConfig().getMigrationBackupRetentionDays();
            for (File backup : expiredBackups(file, System.currentTimeMillis(), days)) {
                if (backup.equals(lastBackup)) continue;
                if (backup.delete()) {
                    plugin.info("Deleted pre-migration backup " + backup.getAbsolutePath()
                            + " (older than " + days + " days)");
                } else if (backup.exists()) {
                    plugin.warning("Unable to delete the pre-migration backup " + backup.getAbsolutePath());
                }
            }
        } catch (RuntimeException e) {
            plugin.warning("Unable to prune old pre-migration backups: " + e);
        }
    }

    /**
     * The pre-migration backups of {@code databaseFile} whose name carries a timestamp more than
     * {@code retentionDays} days before {@code now}. The timestamp in the name is what counts, not
     * the file's modification time, which a copy or a restore rewrites. A retention of zero or less
     * keeps everything; files that are not this database's own backups are never selected.
     */
    static List<File> expiredBackups(File databaseFile, long now, int retentionDays) {
        List<File> expired = new ArrayList<>();
        if (retentionDays <= 0) return expired;
        File directory = databaseFile.getAbsoluteFile().getParentFile();
        File[] files = directory == null ? null : directory.listFiles();
        if (files == null) return expired;
        long cutoff = now - retentionDays * 86_400_000L;
        String prefix = databaseFile.getName() + ".pre-v";
        for (File file : files) {
            Long written = backupTimestamp(file.getName(), prefix);
            if (written == null || !file.isFile()) continue;
            if (written < cutoff) expired.add(file);
        }
        return expired;
    }

    /**
     * The epoch millis in a name of the form {@code <database file name>.pre-v<digits>-<millis>.bak},
     * or null when the name is anything else.
     */
    @Nullable
    private static Long backupTimestamp(String name, String prefix) {
        String suffix = ".bak";
        if (!name.startsWith(prefix) || !name.endsWith(suffix) || name.length() <= prefix.length() + suffix.length()) {
            return null;
        }
        String middle = name.substring(prefix.length(), name.length() - suffix.length());
        int dash = middle.indexOf('-');
        if (dash <= 0) return null;
        if (!allDigits(middle.substring(0, dash)) || !allDigits(middle.substring(dash + 1))) return null;
        try {
            return Long.parseLong(middle.substring(dash + 1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean allDigits(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) < '0' || value.charAt(i) > '9') return false;
        }
        return !value.isEmpty();
    }

    /**
     * Copies the database through SQLite's online backup API on the connection that is already
     * open, which reads through the write-ahead log and needs no temporary space of its own.
     * Deletes the target on every failure and throws; nothing above this method rewraps it.
     */
    static void writeBackup(Connection source, File target, int sourcePages, int targetVersion) throws SQLException {
        // A failed copy can leave a zero byte or half written target behind; it must never be mistaken
        // for a backup. The flag keeps a verified copy, and every other exit - a result code, a
        // LinkageError, or a SQLException thrown out of unwrap or backup - deletes the target.
        boolean verified = false;
        try {
            int rc;
            try {
                rc = source.unwrap(SQLiteConnection.class).getDatabase()
                        .backup("main", target.getAbsolutePath(), null);
            } catch (LinkageError | ClassCastException e) {
                throw new SQLException("Unable to take a pre-migration backup of " + target
                        + ": the sqlite-jdbc driver loaded by this server does not expose the online backup API ("
                        + e + ", driver " + driverVersion(source) + "). Refusing to migrate without one.", e);
            }
            if (rc == 0) {
                if (verificationHook != null) {
                    verificationHook.accept(source);
                }
                verifyBackup(target, sourcePages, targetVersion);
                verified = true;
                return;
            }
            if (rc == 5 || rc == 6) {
                throw new SQLException("Refusing to migrate: SQLite refused to copy the database for the pre-migration"
                        + " backup (result code " + rc + ", SQLITE_BUSY or SQLITE_LOCKED). Something wrote through this"
                        + " connection earlier in prepare(), or another process is holding the database. The backup has"
                        + " to run before anything in prepare() writes.");
            }
            throw new SQLException("Unable to create a backup of " + target + " before migrating to v" + targetVersion
                    + ". Refusing to migrate without one: SQLite returned result code " + rc);
        } finally {
            if (!verified) {
                target.delete();
            }
        }
    }

    /** The driver version, or {@code "unknown"} when even that lookup fails on a broken connection. */
    private static String driverVersion(Connection source) {
        try {
            return source.getMetaData().getDriverVersion();
        } catch (SQLException ignored) {
            return "unknown";
        }
    }

    /**
     * Opens the copy read-only and proves it holds the same number of pages as the source and that
     * a quick check finds no corruption. A copy that fails is deleted along with its sidecars, and
     * the migration is refused.
     */
    static void verifyBackup(File target, int sourcePages, int targetVersion) throws SQLException {
        String reason = null;
        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);
        try (Connection check = DriverManager.getConnection("jdbc:sqlite:" + target.getAbsolutePath(), config.toProperties())) {
            List<String> pageRows = pragmaRows(check, "PRAGMA page_count");
            int pages = pageRows.isEmpty() ? -1 : Integer.parseInt(pageRows.get(0).trim());
            if (pages != sourcePages) {
                reason = "the backup has " + pages + " pages, the source had " + sourcePages;
            } else {
                IAuxProtect plugin = currentPlugin();
                if (plugin != null) {
                    plugin.info("Checking the pre-migration backup for corruption...");
                }
                List<String> checkRows = pragmaRows(check, "PRAGMA quick_check");
                if (checkRows.size() != 1 || !"ok".equals(checkRows.get(0).trim())) {
                    reason = "PRAGMA quick_check returned " + checkRows + " instead of a single ok row";
                }
            }
        } catch (SQLException | RuntimeException e) {
            reason = "the backup could not be opened or read: " + e.getMessage();
        }

        if (reason != null) {
            deleteQuietly(target);
            deleteSidecars(target);
            throw new SQLException("The backup at " + target + " does not match the database it was copied from,"
                    + " so it was deleted. Refusing to migrate to v" + targetVersion + " without one: " + reason);
        }
        // The copy keeps the source's WAL header, so opening it read-only leaves an empty -wal and
        // -shm beside it; the backup that stays on disk must be one self-contained file.
        deleteSidecars(target);
    }

    private static List<String> pragmaRows(Connection connection, String pragma) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(pragma)) {
            while (rs.next()) {
                rows.add(String.valueOf(rs.getString(1)));
            }
        }
        return rows;
    }

    private static void deleteSidecars(File target) {
        deleteQuietly(new File(target.getPath() + "-wal"));
        deleteQuietly(new File(target.getPath() + "-shm"));
        deleteQuietly(new File(target.getPath() + "-journal"));
    }

    private static void deleteQuietly(File file) {
        if (!file.delete() && file.exists()) {
            IAuxProtect plugin = currentPlugin();
            if (plugin != null) {
                plugin.warning("Unable to remove " + file.getAbsolutePath());
            }
        }
    }

    /**
     * The online backup path is static so it can be exercised without a manager; production always
     * has one, and the log lines are simply skipped when a test does not.
     */
    private static IAuxProtect currentPlugin() {
        SQLManager manager = SQLManager.getInstance();
        return manager == null ? null : manager.getPlugin();
    }

    private void acquireLock(Connection connection) throws SQLException {
        try {
            sql.execute(connection, "INSERT INTO " + lockTable() + " (name, acquired) VALUES ('" + LOCK_ROW + "', ?)",
                    System.currentTimeMillis());
            lockHeld = true;
        } catch (SQLException e) {
            if (sql.isConstraintViolation(e)) {
                throw new SQLException("Another server is migrating this database. If no other server is running, "
                        + "the lock is stale and can be cleared with: " + clearLockStatement(), e);
            }
            throw e;
        }
    }

    /**
     * Removes the lock row held by the migration transaction (SQLite). A failed run rolls the row
     * back instead.
     */
    private void releaseTransactionLock() throws SQLException {
        if (sql.isMySQL() || !lockHeld) return;
        sql.execute(connection, clearLockStatement());
        lockHeld = false;
    }

    void releaseLock() {
        if (lockConnection == null) return;
        try {
            if (lockHeld) {
                sql.execute(lockConnection, clearLockStatement());
            }
        } catch (SQLException e) {
            plugin.warning("Unable to release the migration lock. If no other server is running, run: " + clearLockStatement());
            plugin.print(e);
        } finally {
            try {
                lockConnection.close();
            } catch (SQLException ignored) {
            }
            lockConnection = null;
            lockHeld = false;
        }
    }

    /**
     * Creates the bookkeeping tables a brand-new database gets: the migration task set and the
     * version table. The version row itself is written by {@link #stampVersion()} once the schema
     * exists, so a failure in between cannot leave a database claiming to be current.
     */
    void createVersionTables() throws SQLException {
        migrationTaskSet.init(connection);
        sql.execute(connection, "CREATE TABLE IF NOT EXISTS " + Table.AUXPROTECT_VERSION + " (time BIGINT, version INTEGER)");
    }

    /**
     * Stamps the target version as a brand-new database does. Used by
     * {@link SQLManager#recreateSchema(Connection)} after an import replaced every table; no
     * migration step runs, because the imported data is already at this version.
     */
    void stampVersion() throws SQLException {
        setVersion(target);
        originalVersion = version;
    }

    void preTables() throws SQLException {
        migrationTaskSet.init(connection);
        sql.dropLegacyTimeActionIndexes(connection);
        sql.execute(connection, "CREATE TABLE IF NOT EXISTS " + Table.AUXPROTECT_VERSION + " (time BIGINT, version INTEGER)");

        sql.query(connection, "SELECT * FROM " + Table.AUXPROTECT_VERSION + " ORDER BY time DESC LIMIT 1", rs -> {
            if (rs.next()) version = rs.getInt("version");
        });
        sql.query(connection, "SELECT * FROM " + Table.AUXPROTECT_VERSION + " ORDER BY time ASC LIMIT 1", rs -> {
            if (rs.next()) originalVersion = rs.getInt("version");
        });

        int currentVersion = sql.getVersion();
        if (currentVersion < 1) {
            setVersion(currentVersion = target);
            originalVersion = target;
        }

        if (currentVersion < 6) {
            plugin.warning("This database version is no longer supported. Please download AuxProtect 1.2.7 and run it first to upgrade your database, wait for migration to complete, then run this version again. https://www.spigotmc.org/resources/auxprotect.99147/download?version=509785");
            throw new SQLException();
        }

        if (currentVersion < 15) {
            plugin.warning("This database version is no longer supported. Please download AuxProtect 1.3.3 and run it first to upgrade your database, wait for migration to complete, then run this version again. https://www.spigotmc.org/resources/auxprotect.99147/download?version=575276");
            throw new SQLException();
        }

        if (currentVersion < target) {
            plugin.info("Outdated DB Version: " + currentVersion + ". Migrating to version: " + target + "...");
            plugin.info("This may take a while. Please do not interrupt.");
            isMigrating = true;
            stepsPending = true;
            if (!sql.isMySQL()) {
                // SQLite has a single writer; keeping the lock row in this transaction means a failed
                // run releases it by rolling back.
                sql.execute(connection, lockTableDdl());
                acquireLock(connection);
            }
            List<Integer> steps = stepsToRun(currentVersion, target);
            firstStep = steps.get(0);
            for (int i : steps) {
                if (migrationActions.get(i) == null) {
                    plugin.warning("This database version is no longer supported. Please download an older AuxProtect version and run it first to upgrade your database, wait for migration to complete, then run this version again. https://www.spigotmc.org/resources/auxprotect.99147");
                    throw new SQLException();
                }
            }
            for (int i : steps) {
                MigrationAction action = migrationActions.get(i);
                if (!action.necessary()) continue;
                if (action.preTableAction() != null) {
                    plugin.info("Migrating to v" + i + ", performing pre-table migration... DO NOT INTERRUPT");
                    migratingToVersion = i;
                    complete = total = 0;
                    action.preTableAction().run();
                    plugin.info("Migrating to v" + i + " pre-table migration complete.");
                    migratingToVersion = -1;
                }
            }
        }
    }

    void postTables() throws SQLException {
        if (stepsPending) {
            // The stored version changes as each step stamps, so the planned range is fixed here
            // instead of being recomputed from getVersion().
            for (int i = firstStep; i <= target; i++) {
                MigrationAction action = migrationActions.get(i);
                if (action.necessary() && action.postTableAction() != null) {
                    migratingToVersion = i;
                    plugin.info("Migrating to v" + i + ", performing post-table migration... DO NOT INTERRUPT");
                    complete = total = 0;
                    action.postTableAction().run();
                    plugin.info("Migrating to v" + i + " post-table migration complete.");
                    migratingToVersion = -1;
                }
                setVersion(i);
            }
            stepsPending = false;
            releaseTransactionLock();
        }

        if (plugin.getAPConfig().isMigrateDataNormalization()) {
            migrateDataNormalization();
        }

        plugin.debug("Purging temporary tables");
        for (Table table : Table.values()) {
            sql.execute(connection, "DROP TABLE IF EXISTS " + table.toString() + "temp");
            sql.execute(connection, "DROP TABLE IF EXISTS " + table + "_temp");
        }

        isMigrating = false;
    }

    /**
     * Pre-table phase: every timestamp is scaled exactly once, into the snowflake domain the rest of
     * the migration works in. The magnitude guard makes a second run a no-op.
     */
    void preMigrate() throws SQLException {
        // Order matters: dedupe works on scaled values, so it must run after scaling.
        scaleTimestamps();
        deduplicateTimes();
    }

    void scaleTimestamps() throws SQLException {
        for (Table table : Table.values()) {
            if (!table.hasAPEntries() && table != Table.AUXPROTECT_INVDIFF) continue;
            if (!sql.tableExists(connection, table.toString())) continue;
            int rows = sql.executeReturnRows(connection, "UPDATE " + table + " SET time=time*? WHERE time<?",
                    Snowflake.COUNTER_FACTOR, UNSCALED_LIMIT);
            if (rows > 0) {
                plugin.info("Scaled " + rows + " timestamps in " + table);
            }
        }
    }

    /**
     * Gives every row in a table a unique timestamp without inventing values: duplicates are moved
     * to counters that are free within their own millisecond, so playback order and every original
     * millisecond survive.
     *
     * <p>auxprotect_invdiff is excluded: it stores one row per changed slot and those rows share a
     * timestamp by design.
     */
    void deduplicateTimes() throws SQLException {
        for (Table table : Table.values()) {
            if (!table.hasAPEntries()) continue;
            if (!sql.tableExists(connection, table.toString())) continue;
            deduplicateTable(table);
        }
    }

    private void deduplicateTable(Table table) throws SQLException {
        // A table can carry the helper column from a run that died after adding it, with or without
        // duplicates left to resolve. Clearing it before the check lets a duplicate-free table lose
        // the column too.
        dropHelperColumn(table, null);

        boolean duplicate = sql.query(connection, "SELECT 1 FROM " + table
                + " GROUP BY time HAVING COUNT(*) > 1 LIMIT 1", ResultSet::next);
        if (!duplicate) return;

        plugin.info("Fixing duplicate timestamps in " + table);
        final boolean mysql = sql.isMySQL();
        if (mysql) {
            // MySQL has no rowid, so an auto-increment helper column is used to target the rows.
            sql.execute(connection, "ALTER TABLE " + table + " ADD COLUMN " + HELPER_COLUMN + " BIGINT AUTO_INCREMENT UNIQUE");
        }
        final String idColumn = mysql ? HELPER_COLUMN : "rowid";

        // The cleanup runs again below for the column this run added, but it must never hide the
        // failure that brought us here: the primary is captured first and the cleanup failure is
        // attached to it instead of replacing it.
        Throwable primary = null;
        try {
            List<long[]> updates = new ArrayList<>();
            String plan = dedupePlanQuery(idColumn, table.toString(), Snowflake.COUNTER_FACTOR, mysql);
            sql.query(connection, plan, rs -> {
                while (rs.next()) {
                    if (rs.getInt("ap_group") < 2) continue;
                    long time = rs.getLong("ap_time");
                    long millisecond = time / Snowflake.COUNTER_FACTOR;
                    // Every duplicate is placed after the highest counter already used in its
                    // millisecond; the row number keeps two separate duplicate groups apart.
                    long newTime = rs.getLong("ap_max") + rs.getLong("ap_rn");
                    if (newTime / Snowflake.COUNTER_FACTOR != millisecond) {
                        throw new IllegalStateException("No free timestamp left in millisecond " + millisecond
                                + " of " + table + "; the largest duplicate group is " + rs.getInt("ap_group")
                                + ", which does not fit in " + Snowflake.COUNTER_FACTOR + " counters");
                    }
                    updates.add(new long[]{rs.getLong("ap_id"), newTime});
                }
                return null;
            });

            sql.executeBatch(connection, "UPDATE " + table + " SET time=? WHERE " + idColumn + "=?",
                    updates, update -> List.of(update[1], update[0]));
            plugin.info("Moved " + updates.size() + " duplicate timestamps in " + table);

            if (sql.query(connection, "SELECT 1 FROM " + table + " GROUP BY time HAVING COUNT(*) > 1 LIMIT 1", ResultSet::next)) {
                throw new IllegalStateException("Duplicate timestamps remain in " + table);
            }
        } catch (SQLException | RuntimeException | Error e) {
            primary = e;
            throw e;
        } finally {
            dropHelperColumn(table, primary);
        }
    }

    /**
     * Drops the dedupe helper column when the database still carries it, and only then: MySQL 8 has no
     * {@code DROP COLUMN IF EXISTS}. SQLite never adds the column, so this is a no-op cleanup there.
     *
     * <p>A failure here is a warning, never the reason the run fails: the dedupe result is already
     * correct, and when something else is already propagating ({@code primary}) the failure is
     * attached to it as suppressed rather than replacing it.
     */
    private void dropHelperColumn(Table table, @Nullable Throwable primary) {
        try {
            if (!sql.columnExists(connection, table.toString(), HELPER_COLUMN)) return;
            sql.execute(connection, "ALTER TABLE " + table + " DROP COLUMN " + HELPER_COLUMN);
        } catch (SQLException e) {
            plugin.warning("Unable to remove the " + HELPER_COLUMN + " helper column from " + table
                    + "; it will be retried on the next start: " + e.getMessage());
            if (primary != null) {
                primary.addSuppressed(e);
            }
        }
    }

    /**
     * MySQL 8 evaluates {@code /} as decimal division, so {@code time / factor} yields a fraction and
     * a neighbour in the same millisecond no longer shares the partition. {@code DIV} truncates there;
     * SQLite's {@code /} on integers already truncates. The Java side divides by the same rule.
     */
    static String dedupePlanQuery(String idColumn, String table, int factor, boolean mysql) {
        String divide = mysql ? " DIV " : " / ";
        return """
                SELECT %1$s AS ap_id, time AS ap_time,
                       MAX(time) OVER (PARTITION BY time%4$s%2$d) AS ap_max,
                       ROW_NUMBER() OVER (PARTITION BY time%4$s%2$d ORDER BY time, uid) AS ap_rn,
                       COUNT(*) OVER (PARTITION BY time) AS ap_group
                FROM %3$s
                WHERE time%4$s%2$d IN (
                    SELECT time%4$s%2$d FROM %3$s GROUP BY time%4$s%2$d HAVING COUNT(*) > 1
                )""".formatted(idColumn, factor, table, divide);
    }

    /**
     * Post-table phase. Tables exist by now, so the rows can be merged and rewritten. The version is
     * stamped by postTables after this step; a step must not call setVersion itself.
     */
    void postMigrate() throws SQLException {
        addMissingColumns();
        migrateUids();
        rewriteChat();
        rewriteLongterm();
        normalizeSessions();
        if (failureHook != null) {
            // Test hook: lets a test interrupt the migration after the uid merge.
            failureHook.run();
        }
        enforceUniqueTime();
    }

    /**
     * After dedupe every table can carry a unique index on time. A table that already has one, or
     * that is keyed by time, is left alone; the post-migration index pass later drops a duplicate
     * unique index from a table whose time is the primary key.
     */
    private void enforceUniqueTime() throws SQLException {
        for (Table table : Table.values()) {
            if (!table.hasAPEntries()) continue;
            String name = table.toString();
            if (!sql.tableExists(connection, name)) continue;
            String index = "uidx_" + table + "_time";
            if (sql.indexExists(connection, name, index)) continue;
            if (sql.timeIsPrimaryKey(connection, name)) continue;
            sql.createIndexIfAbsent(connection, name, index, true, "time");
            plugin.info("Enforced a unique timestamp on " + name);
        }
    }

    /**
     * Historical session rows carry the address in data (bare or behind an "IP: " prefix) while new
     * rows put it in target_id. Without this, an IP lookup silently misses everything logged before
     * the upgrade. The guard keeps a second run a no-op.
     */
    void normalizeSessions() throws SQLException {
        final String main = Table.AUXPROTECT_MAIN.toString();
        if (!sql.tableExists(connection, main)) return;
        if (!sql.columnExists(connection, main, "data") || !sql.columnExists(connection, main, "target_id")) return;

        int moved = 0;
        while (true) {
            Map<Long, String> rows = new LinkedHashMap<>();
            sql.query(connection, "SELECT time, data FROM " + main
                            // 1.3.3 stored 0 (or -1) for "no target", never NULL, so the guard has to
                            // cover both forms; a normalised row has a positive target_id.
                            + " WHERE action_id=? AND (target_id IS NULL OR target_id<=0) AND data IS NOT NULL AND data<>'' LIMIT 1000",
                    rs -> {
                        while (rs.next()) {
                            rows.put(rs.getLong(1), rs.getString(2));
                        }
                        return null;
                    }, EntryAction.SESSION.idPos);
            if (rows.isEmpty()) break;

            Map<String, List<Long>> byAddress = new LinkedHashMap<>();
            List<Long> unusable = new ArrayList<>();
            for (Map.Entry<Long, String> entry : rows.entrySet()) {
                String address = entry.getValue().startsWith("IP: ")
                        ? entry.getValue().substring(4).trim()
                        : entry.getValue().trim();
                if (address.isEmpty()) {
                    unusable.add(entry.getKey());
                } else {
                    byAddress.computeIfAbsent(address, k -> new ArrayList<>()).add(entry.getKey());
                }
            }

            if (!unusable.isEmpty()) {
                sql.execute(connection, "UPDATE " + main + " SET data=NULL WHERE time IN (" + inList(unusable) + ")");
            }
            for (Map.Entry<String, List<Long>> entry : byAddress.entrySet()) {
                int uid = getOrInsertUid(entry.getKey());
                // Ids rather than a join on LONGTEXT: the address is resolved once and the rows are
                // then found by their primary key.
                for (int i = 0; i < entry.getValue().size(); i += 400) {
                    List<Long> chunk = entry.getValue().subList(i, Math.min(entry.getValue().size(), i + 400));
                    sql.execute(connection, "UPDATE " + main + " SET target_id=?, data=NULL WHERE time IN (" + inList(chunk) + ")", uid);
                }
                moved += entry.getValue().size();
            }
        }
        if (moved > 0) {
            plugin.info("Moved " + moved + " historical session addresses to uids");
        }
    }

    private static String inList(List<Long> values) {
        StringBuilder out = new StringBuilder();
        for (Long value : values) {
            if (out.length() > 0) out.append(',');
            out.append(value);
        }
        return out.toString();
    }

    private void addMissingColumns() throws SQLException {
        for (Table table : Table.values()) {
            if (!table.hasBlob()) continue;
            String name = table.toString();
            if (!sql.tableExists(connection, name)) continue;
            if (sql.columnExists(connection, name, "ablob")) continue;
            sql.execute(connection, "ALTER TABLE " + name + " ADD COLUMN ablob MEDIUMBLOB");
        }
    }

    /**
     * The statement that widens an ablob column to MEDIUMBLOB. MySQL's BLOB holds at most 65535
     * bytes, which a single row of a large imported database exceeds, so the transfer import fails
     * with "Data too long for column 'ablob'". Modifying a column to the type it already has is
     * harmless, which keeps the step idempotent.
     */
    static String widenBlobStatement(String table) {
        return "ALTER TABLE " + table + " MODIFY ablob MEDIUMBLOB";
    }

    /**
     * Step 21: widens every existing ablob column on MySQL. SQLite has no length cap and keeps BLOB
     * affinity for MEDIUMBLOB, so there is nothing to do there.
     */
    void postWidenBlobs() throws SQLException {
        if (!sql.isMySQL()) return;
        for (Table table : Table.values()) {
            if (!table.hasBlob()) continue;
            String name = table.toString();
            if (!sql.tableExists(connection, name)) continue;
            if (!sql.columnExists(connection, name, "ablob")) continue;
            sql.execute(connection, widenBlobStatement(name));
        }
    }

    /**
     * Turns the old (uid, uuid) table into the (id, value) table, merging rows whose values differ
     * only by case onto the lowest uid and repointing every reference at it.
     */
    void migrateUids() throws SQLException {
        final String uids = Table.AUXPROTECT_UIDS.toString();
        final String temp = uids + "_aptemp";
        boolean tempExists = sql.tableExists(connection, temp);
        boolean oldShape = sql.tableExists(connection, uids)
                && sql.columnExists(connection, uids, "uid")
                && !sql.columnExists(connection, uids, "value");

        if (oldShape && !tempExists) {
            // Never drop an existing _aptemp: after a failed run it holds the only copy.
            plugin.info("Migrating the uids table");
            sql.dropIndexIfPresent(connection, uids, "idx_" + Table.AUXPROTECT_UIDS + "_hash");
            sql.execute(connection, "ALTER TABLE " + uids + " RENAME TO " + temp);
            tempExists = true;
        }
        if (!tempExists) return;

        sql.execute(connection, "CREATE TABLE IF NOT EXISTS " + uids + " (value VARCHAR(200) UNIQUE, id INTEGER PRIMARY KEY "
                + sql.autoincrement() + " UNIQUE)");
        // A previous run may have copied part of the table before failing; drop those rows so the
        // copy below is complete rather than partial.
        sql.execute(connection, "DELETE FROM " + uids + " WHERE id IN (SELECT uid FROM " + temp + ")");

        Map<Integer, Integer> remap = new LinkedHashMap<>();
        Set<Integer> canonical = new LinkedHashSet<>();
        sql.query(connection, "SELECT uid, lower(uuid) AS value FROM " + temp + " ORDER BY uid", rs -> {
            Map<String, Integer> seen = new HashMap<>();
            while (rs.next()) {
                int uid = rs.getInt("uid");
                Integer first = seen.putIfAbsent(rs.getString("value"), uid);
                if (first == null) {
                    canonical.add(uid);
                } else {
                    remap.put(uid, first);
                }
            }
            return null;
        });

        if (!remap.isEmpty()) {
            plugin.info("Merging " + remap.size() + " duplicate uids");
            for (Map.Entry<Integer, Integer> entry : remap.entrySet()) {
                repointUid(entry.getKey(), entry.getValue());
            }
        }

        List<Integer> ids = new ArrayList<>(canonical);
        for (int i = 0; i < ids.size(); i += 500) {
            StringBuilder in = new StringBuilder();
            for (int j = i; j < Math.min(ids.size(), i + 500); j++) {
                if (in.length() > 0) in.append(',');
                in.append(ids.get(j));
            }
            sql.execute(connection, "INSERT INTO " + uids + " (id, value) SELECT uid, uuid FROM " + temp
                    + " WHERE uid IN (" + in + ")");
        }

        int expected = sql.count(connection, temp) - remap.size();
        int actual = sql.count(connection, uids);
        if (actual < expected) {
            throw new IllegalStateException("Merging uids lost rows: " + temp + " holds " + expected
                    + " canonical rows but " + uids + " ended with " + actual);
        }
        sql.execute(connection, "DROP TABLE " + temp);
        plugin.info("Merged uids: " + actual + " rows");
    }

    private void repointUid(int from, int to) throws SQLException {
        for (Table table : Table.values()) {
            if (table == Table.AUXPROTECT_UIDS || table == Table.AUXPROTECT_USERDATA_PENDINV) continue;
            String name = table.toString();
            if (!sql.tableExists(connection, name)) continue;
            if (sql.columnExists(connection, name, "uid")) {
                sql.execute(connection, "UPDATE " + name + " SET uid=? WHERE uid=?", to, from);
            }
            if (sql.columnExists(connection, name, "target_id")) {
                sql.execute(connection, "UPDATE " + name + " SET target_id=? WHERE target_id=?", to, from);
            }
            if (sql.columnExists(connection, name, "target_id2")) {
                sql.execute(connection, "UPDATE " + name + " SET target_id2=? WHERE target_id2=?", to, from);
            }
        }
        mergePendingInventory(from, to);
    }

    /**
     * userdata_pendinv is keyed by uid, so the two rows have to collapse into the newest one.
     */
    private void mergePendingInventory(int from, int to) throws SQLException {
        final String pendinv = Table.AUXPROTECT_USERDATA_PENDINV.toString();
        if (!sql.tableExists(connection, pendinv)) return;
        Long fromTime = pendingInventoryTime(pendinv, from);
        if (fromTime == null) return;
        Long toTime = pendingInventoryTime(pendinv, to);
        if (toTime != null && toTime >= fromTime) {
            sql.execute(connection, "DELETE FROM " + pendinv + " WHERE uid=?", from);
            return;
        }
        if (toTime != null) {
            sql.execute(connection, "DELETE FROM " + pendinv + " WHERE uid=?", to);
        }
        sql.execute(connection, "UPDATE " + pendinv + " SET uid=? WHERE uid=?", to, from);
    }

    @Nullable
    private Long pendingInventoryTime(String pendinv, int uid) throws SQLException {
        return sql.query(connection, "SELECT time FROM " + pendinv + " WHERE uid=?", rs -> rs.next() ? rs.getLong(1) : null, uid);
    }

    private void rewriteChat() throws SQLException {
        final String chat = Table.AUXPROTECT_CHAT.toString();
        if (!sql.tableExists(connection, chat)) return;
        if (!sql.columnExists(connection, chat, "data")) {
            if (sql.isMySQL()) {
                sql.execute(connection, "ALTER TABLE " + chat + " CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci");
                sql.execute(connection, "ALTER TABLE " + chat + " ADD COLUMN data LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci");
            } else {
                sql.execute(connection, "ALTER TABLE " + chat + " ADD COLUMN data LONGTEXT");
            }
        }
        if (!sql.columnExists(connection, chat, "target_id")) {
            sql.execute(connection, "ALTER TABLE " + chat + " ADD COLUMN target_id INTEGER");
        }
        if (sql.columnExists(connection, chat, "target")) {
            // data may already exist from a partially completed run and still be empty.
            sql.execute(connection, "UPDATE " + chat + " SET data=target WHERE (data IS NULL OR data='') AND target IS NOT NULL");
            sql.execute(connection, "ALTER TABLE " + chat + " DROP COLUMN target");
            plugin.info("Moved chat targets into data");
        }
    }

    private void rewriteLongterm() throws SQLException {
        final String longterm = Table.AUXPROTECT_LONGTERM.toString();
        if (!sql.tableExists(connection, longterm)) return;
        if (!sql.columnExists(connection, longterm, "target_id")) {
            sql.execute(connection, "ALTER TABLE " + longterm + " ADD COLUMN target_id INTEGER");
        }
        if (sql.columnExists(connection, longterm, "target")) {
            plugin.info("Migrating longterm targets to uids");
            sql.createIndexIfAbsent(connection, longterm, "idx_auxprotect_longterm_target", false, "target");
            while (true) {
                Set<String> batch = sql.query(connection, "SELECT DISTINCT target FROM " + longterm
                        + " WHERE target IS NOT NULL LIMIT 10000", rs -> {
                    Set<String> targets = new HashSet<>();
                    while (rs.next()) {
                        targets.add(rs.getString(1));
                    }
                    return targets;
                });
                if (batch.isEmpty()) break;
                Map<String, Integer> ids = new LinkedHashMap<>();
                for (String target : batch) {
                    ids.put(target, getOrInsertUid(target));
                }
                sql.executeBatch(connection, "UPDATE " + longterm + " SET target_id=?, target=NULL WHERE target=?",
                        ids.entrySet(), entry -> List.of(entry.getValue(), entry.getKey()));
            }
            sql.dropIndexIfPresent(connection, longterm, "idx_auxprotect_longterm_target");
            sql.execute(connection, "ALTER TABLE " + longterm + " DROP COLUMN target");
        }
        if (sql.columnExists(connection, longterm, "target_hash")) {
            sql.execute(connection, "ALTER TABLE " + longterm + " DROP COLUMN target_hash");
        }
    }

    /**
     * The KshLib id manager is not initialized while the migration runs, so uids are inserted
     * directly. Values are unique at this point, so a plain insert is safe.
     */
    private int getOrInsertUid(String value) throws SQLException {
        sql.execute(connection, sql.getInsertOrIgnore() + " INTO " + Table.AUXPROTECT_UIDS + " (value) VALUES (?)", value);
        return sql.query(connection, "SELECT id FROM " + Table.AUXPROTECT_UIDS + " WHERE value=? LIMIT 1",
                rs -> rs.next() ? rs.getInt(1) : -1, value);
    }

    private void migrateDataNormalization() throws SQLException {
        if (migrationTaskSet.contains(connection, OptionalMigrationTask.DATA_NORMALIZATION)) {
            plugin.info("Data already normalized, skipping. You can unset \"MigrateDataNormalization\" in config.yml to remove this message.");
            return;
        }
        plugin.info("Normalizing data...");

        // Migrate IPs to UID
        {
            plugin.info("Normalizing a:session IPs. Creating temp index");

            sql.execute(connection, "CREATE INDEX idx_auxprotect_main_data ON " + Table.AUXPROTECT_MAIN + " (action_id,data)");

            plugin.info("Migrating IPs");
            while (true) {
                var toUpdate = sql.query(connection, "SELECT DISTINCT data FROM " + Table.AUXPROTECT_MAIN + " WHERE action_id=5 AND data IS NOT NULL LIMIT 10000", rs -> {
                    Set<String> newIDs = new HashSet<>();
                    while (rs.next()) {
                        String data = rs.getString("data");
                        if (data.startsWith("IP: ")) data = data.substring(4);
                        newIDs.add(data);
                    }
                    return newIDs;
                });
                if (toUpdate.isEmpty()) break;
                var toUpdateMap = sql.getUidManager().getOrInsertAll(connection, toUpdate);
                sql.executeBatch(connection, "UPDATE " + Table.AUXPROTECT_MAIN + " SET target_id=?,data=null WHERE action_id=5 AND (data=? OR data=?)", toUpdateMap.entrySet(), e -> List.of(e.getValue(), e.getKey(), "IP: " + e.getKey()));
            }

            plugin.info("Removing temp index");
            sql.execute(connection, sql.getDropIndexStatement("idx_auxprotect_main_data", Table.AUXPROTECT_MAIN.toString(), false));
        }

        // a:hurt and a:kill
        {
            plugin.info("Normalizing a:hurt and a:kill data. Creating temp index, this may take a while.");

            sql.execute(connection, "CREATE INDEX idx_auxprotect_spam_data ON " + Table.AUXPROTECT_SPAM + " (action_id,data)");

            plugin.info("Migrating IPs");
            while (true) {
                var toUpdate = sql.query(connection, "SELECT DISTINCT data FROM " + Table.AUXPROTECT_SPAM + " WHERE action_id=5 AND data IS NOT NULL LIMIT 10000", rs -> {
                    Set<String> newIDs = new HashSet<>();
                    while (rs.next()) {
                        String data = rs.getString("data");
                        if (data.startsWith("IP: ")) data = data.substring(4);
                        newIDs.add(data);
                    }
                    return newIDs;
                });
                if (toUpdate.isEmpty()) break;
                var toUpdateMap = sql.getUidManager().getOrInsertAll(connection, toUpdate);
                sql.executeBatch(connection, "UPDATE " + Table.AUXPROTECT_SPAM + " SET target_id=?,data=null WHERE action_id=5 AND (data=? OR data=?)", toUpdateMap.entrySet(), e -> List.of(e.getValue(), e.getKey(), "IP: " + e.getKey()));
            }

            plugin.info("Removing temp index");
            sql.execute(connection, sql.getDropIndexStatement("idx_auxprotect_spam_data", Table.AUXPROTECT_SPAM.toString(), false));
        }

        plugin.info("Migration complete");
        migrationTaskSet.add(connection, OptionalMigrationTask.DATA_NORMALIZATION);
        plugin.info("Completion state stored. You can unset \"MigrateDataNormalization\" in config.yml.");
    }

    @FunctionalInterface
    interface MigrateRunnable {
        void run() throws SQLException;
    }

    /**
     * One step. {@code warrantsBackup} is false for a step that changes nothing a backup could
     * restore on SQLite, so a run of only such steps leaves no copy beside the database.
     */
    record MigrationAction(boolean necessary, @Nullable MigrateRunnable preTableAction,
                           @Nullable MigrateRunnable postTableAction, boolean warrantsBackup) {
        MigrationAction(boolean necessary, @Nullable MigrateRunnable preTableAction,
                        @Nullable MigrateRunnable postTableAction) {
            this(necessary, preTableAction, postTableAction, true);
        }
    }

    private static class OptionalMigrationTask {
        static final int DATA_NORMALIZATION = 1;
    }
}
