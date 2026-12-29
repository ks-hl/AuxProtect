package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.database.migrations.DataNormalization;
import dev.heliosares.auxprotect.database.migrations.MigrationContext;
import dev.heliosares.auxprotect.database.migrations.MigrationStep;
import dev.heliosares.auxprotect.database.migrations.Step10LastsColumn;
import dev.heliosares.auxprotect.database.migrations.Step11PositionIncrement;
import dev.heliosares.auxprotect.database.migrations.Step12BucketRows;
import dev.heliosares.auxprotect.database.migrations.Step14Utf8mb4;
import dev.heliosares.auxprotect.database.migrations.Step20;
import dev.heliosares.auxprotect.database.migrations.Step21WidenBlobs;
import dev.heliosares.auxprotect.database.migrations.Step22InvDiffKey;
import dev.heliosares.auxprotect.database.migrations.Step7InvDiffBlobHash;
import dev.heliosares.auxprotect.database.migrations.Step8LegacyBlobLayout;
import dev.heliosares.auxprotect.database.migrations.SupersededStep;
import dev.kshl.kshlib.sql.SQLSet;
import jakarta.annotation.Nullable;
import lombok.Getter;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs the database migration as ordered per-version steps, all inside the one transaction opened
 * by {@link SQLManager#init(Connection)}.
 *
 * <p>Adding a migration step:
 * <ol>
 *   <li>Bump {@link #TARGET_DB_VERSION} to N.</li>
 *   <li>Add {@code migrationActions.put(N, action(new StepN()))} in the constructor.</li>
 *   <li>Steps run in ascending order inside the one transaction. Each step is stamped by
 *       {@code postTables} after its post action, so a step must NOT call {@code setVersion}.</li>
 *   <li>The oldest stored schema that upgrades is {@link #OLDEST_SUPPORTED} (6); steps 7-15 replay the
 *       old releases' upgrades, and versions 16-19 never shipped, so a database at 15-19 starts at step 20.</li>
 * <li>Write idempotent phases, as step 20 does, and add a fixture for the previous version.</li>
 * </ol>
 */
public class MigrationManager {
    public static final int TARGET_DB_VERSION = 22;
    /**
     * The first step that can run. Steps 7-15 replay the upgrades of the 1.2.x and 1.3 releases for a
     * database that skipped them; versions 16-19 never shipped and have no step, so a database at 15-19
     * starts at step 20. A future step N is added as another map entry and TARGET_DB_VERSION is raised to N.
     */
    static final int FIRST_STEP = 7;
    /**
     * The oldest stored schema that can be upgraded; anything below is refused.
     */
    static final int OLDEST_SUPPORTED = 6;

    static final String LOCK_TABLE = "auxprotect_migration_lock";
    /**
     * The lock row's name; one row per database, whatever the table prefix is.
     */
    private static final String LOCK_ROW = "migration";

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
    private List<Integer> plannedSteps = List.of();
    private boolean stepsPending;
    /**
     * Test-only hook that runs after the uid merge; production leaves it null.
     */
    @Nullable
    static MigrateRunnable failureHook;

    /**
     * The installed test failure hook, or null in production.
     */
    @Nullable
    public static MigrateRunnable getFailureHook() {
        return failureHook;
    }

    /**
     * Task mark: this upgrade started below schema 15, so step 20 still has old shop rows to convert.
     */
    static final int SHOP_ROWS_PENDING = 2;
    /**
     * Test-only override of the free bytes reported for a folder; production leaves it null.
     */
    @Nullable
    static java.util.function.ToLongFunction<java.io.File> freeSpaceOverride;
    /**
     * Test-only override of the target version; production leaves it null.
     */
    @Nullable
    static Integer targetOverride;
    /**
     * Test-only extra migration steps; production leaves it empty.
     */
    static final Map<Integer, MigrationAction> extraActions = new HashMap<>();
    private Connection lockConnection;
    private boolean lockHeld;
    private int storedVersion;
    @Getter
    private int version;
    @Getter
    private int originalVersion;
    private final MigrationContext context;
    private final MigrationBackups backups;
    private int migratingToVersion;

    MigrationManager(SQLManager sql, Connection connection, IAuxProtect plugin) {
        this.sql = sql;
        this.plugin = plugin;
        this.connection = connection;
        this.migrationTaskSet = new SQLSet.Int(sql, Table.AUXPROTECT_MIGRATION_TASKS.toString(), false);

        this.target = targetOverride != null ? targetOverride : TARGET_DB_VERSION;

        this.context = new MigrationContext(sql, connection, plugin);
        this.backups = new MigrationBackups(sql, connection, plugin, target);

        HashMap<Integer, MigrationAction> migrationActions = new HashMap<>();
        // Step 20 folds the phases of the never-shipped versions 16-19 and is idempotent, so a start
        // that dies half way through simply runs the same phases again.
        migrationActions.put(7, action(new Step7InvDiffBlobHash()));
        migrationActions.put(8, action(new Step8LegacyBlobLayout()));
        migrationActions.put(9, action(new SupersededStep(9, "BlobColumns adds position.ablob in step 20")));
        migrationActions.put(10, action(new Step10LastsColumn()));
        migrationActions.put(11, action(new Step11PositionIncrement()));
        migrationActions.put(12, action(new Step12BucketRows()));
        migrationActions.put(13, action(new SupersededStep(13, "UidMerge rebuilds the uids table and LongtermRewrite replaces longterm.target_hash in step 20")));
        migrationActions.put(14, action(new Step14Utf8mb4()));
        migrationActions.put(15, action(new SupersededStep(15, "ShopRowConversion runs in step 20, after the uids and longterm tables are rebuilt")));
        migrationActions.put(20, action(new Step20()));
        // Step 21 only widens an existing column on MySQL, so it has no pre-table phase.
        migrationActions.put(21, action(new Step21WidenBlobs()));
        migrationActions.put(22, action(new Step22InvDiffKey()));
        migrationActions.putAll(extraActions);
        this.migrationActions = Collections.unmodifiableMap(migrationActions);

        for (int v : stepsToRun(FIRST_STEP - 1, target)) {
            if (!migrationActions.containsKey(v)) {
                throw new IllegalArgumentException("Improperly defined migration actions. DBVERSION=" + target + " missing action=" + v);
            }
        }
    }

    /**
     * Turns a step into the action the manager runs and plans backups with.
     */
    private MigrationAction action(MigrationStep step) {
        return new MigrationAction(step.necessary(),
                step.hasPreTable() ? () -> step.preTable(context) : null,
                step.hasPostTable() ? () -> step.postTable(context) : null);
    }

    /**
     * The versions a database at {@code stored} runs, in ascending order: everything above it from the
     * first step up to {@code target}, without the never-shipped 16-19. Empty when the database is already
     * at or past the target.
     */
    static List<Integer> stepsToRun(int stored, int target) {
        List<Integer> steps = new ArrayList<>();
        for (int i = Math.max(stored + 1, FIRST_STEP); i <= target; i++) {
            if (i >= 16 && i <= 19) continue;
            steps.add(i);
        }
        return steps;
    }

    /**
     * The console text for an upgrade in progress; a plain notice while no total is known.
     */
    static String progressString(int version, long complete, long total) {
        if (total <= 0) {
            return "Migrating the database to v" + version + ". DO NOT INTERRUPT";
        }
        long percent = Math.floorDiv(complete * 100, total);
        return String.format("Migration to v%d %d%% complete. (%d/%d). DO NOT INTERRUPT", version, percent, complete, total);
    }

    public String getProgressString() {
        if (!isMigrating()) return null;
        if (migratingToVersion <= 0) return null;
        return progressString(migratingToVersion, context.getComplete(), context.getTotal());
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

    private static final java.util.regex.Pattern MAJOR_MINOR = java.util.regex.Pattern.compile("^(\\d+)\\.(\\d+)");

    /**
     * Names a database server too old for the upgrade, such as "MySQL 5.7.44", or returns null.
     *
     * <p>Returns null when the server is supported or the version string cannot be parsed.
     */
    static String unsupportedServer(String version) {
        if (version == null) return null;
        boolean mariaDb = version.toLowerCase(java.util.Locale.ROOT).contains("mariadb");
        String clean = version;
        if (mariaDb && clean.startsWith("5.5.5-")) clean = clean.substring("5.5.5-".length());
        java.util.regex.Matcher matcher = MAJOR_MINOR.matcher(clean);
        if (!matcher.find()) return null;
        int major;
        int minor;
        try {
            major = Integer.parseInt(matcher.group(1));
            minor = Integer.parseInt(matcher.group(2));
        } catch (NumberFormatException e) {
            return null;
        }
        boolean tooOld = mariaDb ? major < 10 || (major == 10 && minor < 2) : major < 8;
        if (!tooOld) return null;
        int dash = clean.indexOf('-');
        return (mariaDb ? "MariaDB " : "MySQL ") + (dash < 0 ? clean : clean.substring(0, dash));
    }

    /**
     * Whether the stored version read by {@link #prepare()} is below the target, so a migration will run.
     */
    boolean willMigrate() {
        return storedVersion > 0 && storedVersion < target;
    }

    boolean isMigrating() {
        return isMigrating;
    }

    /**
     * Takes a backup of the SQLite file and claims the migration lock, before the migration
     * transaction is opened.
     *
     * <p>Only MySQL takes a lock: it gets a second connection with auto-commit, because a lock row
     * written inside the migration transaction would be invisible to another server and would
     * vanish on rollback. SQLite already allows a single writer.
     */
    void prepare() throws SQLException {
        storedVersion = readStoredVersion(connection);
        if (storedVersion <= 0 || storedVersion >= target) {
            backups.pruneBackups();
            return;
        }
        if (sql.isMySQL()) {
            String version = sql.query(connection, "SELECT VERSION()", rs -> rs.next() ? rs.getString(1) : null);
            String unsupported = unsupportedServer(version);
            if (unsupported != null) {
                throw new StartRefusedException("This database server (" + unsupported + ") is too old to upgrade AuxProtect's data. "
                        + "MySQL 8.0 or MariaDB 10.2 or newer is needed. Nothing was changed.");
            }
        }
        if (!sql.isMySQL() && storedVersion < 20 && sql.getSqliteFile() != null
                && (plugin.getAPConfig() == null || plugin.getAPConfig().isMigrationFreeSpaceCheck())) {
            java.io.File dbFile = sql.getSqliteFile().getAbsoluteFile();
            java.io.File folder = dbFile.getParentFile();
            long databaseBytes = databaseBytes(connection);
            long freeBytes = freeSpaceOverride != null ? freeSpaceOverride.applyAsLong(folder) : folder.getUsableSpace();
            boolean backupSkipped = plugin.getAPConfig() != null && plugin.getAPConfig().isSkipMigrationBackup();
            String refusal = MigrationDiskCheck.refusal(freeBytes, databaseBytes, backupSkipped, folder.getPath());
            if (refusal != null) {
                throw new StartRefusedException(refusal);
            }
        }
        backups.backup(storedVersion);
        if (sql.isMySQL()) {
            lockConnection = sql.openMigrationConnection();
            sql.execute(lockConnection, lockTableDdl());
            acquireLock(lockConnection);
        }
        backups.pruneBackups();
    }

    /**
     * The size of an SQLite database, without the pages its write-ahead log holds more than once.
     */
    static long databaseBytes(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            long pages;
            try (ResultSet rs = statement.executeQuery("PRAGMA page_count")) {
                pages = rs.next() ? rs.getLong(1) : 0;
            }
            try (ResultSet rs = statement.executeQuery("PRAGMA page_size")) {
                return rs.next() ? pages * rs.getLong(1) : 0;
            }
        }
    }

    private int readStoredVersion(Connection connection) throws SQLException {
        if (!sql.tableExists(connection, Table.AUXPROTECT_VERSION.toString())) {
            return 0;
        }
        return sql.query(connection, "SELECT version FROM " + Table.AUXPROTECT_VERSION + " ORDER BY time DESC LIMIT 1",
                rs -> rs.next() ? rs.getInt(1) : 0);
    }

    private void acquireLock(Connection connection) throws SQLException {
        try {
            sql.execute(connection, "INSERT INTO " + lockTable() + " (name, acquired) VALUES ('" + LOCK_ROW + "', ?)",
                    System.currentTimeMillis());
            lockHeld = true;
        } catch (SQLException e) {
            if (sql.isConstraintViolation(e)) {
                throw new StartRefusedException("Another server is migrating this database. If no other server is running, "
                        + "the lock is stale and can be cleared with: " + clearLockStatement(), e);
            }
            throw e;
        }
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

        if (currentVersion < OLDEST_SUPPORTED) {
            plugin.warning("This database version is no longer supported. Please download AuxProtect 1.2.7 and run it first to upgrade your database, wait for migration to complete, then run this version again. https://www.spigotmc.org/resources/auxprotect.99147/download?version=509785");
            throw new SQLException();
        }

        if (currentVersion < target) {
            plugin.info("Outdated DB Version: " + currentVersion + ". Migrating to version: " + target + "...");
            plugin.info("This may take a while. Please do not interrupt.");
            context.setStartVersion(currentVersion);
            boolean marked = migrationTaskSet.contains(connection, SHOP_ROWS_PENDING);
            if (currentVersion < 15 && !marked) {
                migrationTaskSet.add(connection, SHOP_ROWS_PENDING);
            }
            context.setShopRowsPending(currentVersion < 15 || marked);
            isMigrating = true;
            stepsPending = true;
            List<Integer> steps = stepsToRun(currentVersion, target);
            plannedSteps = steps;
            for (int i : steps) {
                MigrationAction action = migrationActions.get(i);
                if (!action.necessary()) continue;
                if (action.preTableAction() != null) {
                    plugin.info("Migrating to v" + i + ", performing pre-table migration... DO NOT INTERRUPT");
                    migratingToVersion = i;
                    context.setProgress(0, 0);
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
            for (int i : plannedSteps) {
                MigrationAction action = migrationActions.get(i);
                if (action.necessary() && action.postTableAction() != null) {
                    migratingToVersion = i;
                    plugin.info("Migrating to v" + i + ", performing post-table migration... DO NOT INTERRUPT");
                    context.setProgress(0, 0);
                    action.postTableAction().run();
                    plugin.info("Migrating to v" + i + " post-table migration complete.");
                    migratingToVersion = -1;
                }
                setVersion(i);
            }
            migrationTaskSet.remove(connection, SHOP_ROWS_PENDING);
            stepsPending = false;
        }

        if (plugin.getAPConfig().isMigrateDataNormalization()) {
            new DataNormalization(sql, migrationTaskSet).run(context);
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
        new Step20().preTable(context);
    }

    @FunctionalInterface
    public interface MigrateRunnable {
        void run() throws SQLException;
    }

    record MigrationAction(boolean necessary, @Nullable MigrateRunnable preTableAction,
                           @Nullable MigrateRunnable postTableAction) {
    }
}
