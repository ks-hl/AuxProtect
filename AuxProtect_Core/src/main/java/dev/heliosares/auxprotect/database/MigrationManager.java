package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.database.migrations.BlobColumns;
import dev.heliosares.auxprotect.database.migrations.DataNormalization;
import dev.heliosares.auxprotect.database.migrations.MigrationContext;
import dev.heliosares.auxprotect.database.migrations.MigrationStep;
import dev.heliosares.auxprotect.database.migrations.Step20;
import dev.heliosares.auxprotect.database.migrations.Step21WidenBlobs;
import dev.heliosares.auxprotect.database.migrations.Step22InvDiffKey;
import dev.kshl.kshlib.sql.SQLSet;
import jakarta.annotation.Nullable;
import lombok.Getter;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    public static final int TARGET_DB_VERSION = 22;
    /**
     * Versions 16-19 never shipped; every database at 15-19 starts at step 20, which folds them. A
     * future step N is added as another map entry and TARGET_DB_VERSION is raised to N.
     */
    static final int FIRST_STEP = 20;

    static final String LOCK_TABLE = "auxprotect_migration_lock";
    /** The lock row's name; one row per database, whatever the table prefix is. */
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
    private int firstStep;
    private boolean stepsPending;
    /** Test-only hook that runs after the uid merge; production leaves it null. */
    @Nullable
    static MigrateRunnable failureHook;

    /** The installed test failure hook, or null in production. */
    @Nullable
    public static MigrateRunnable getFailureHook() {
        return failureHook;
    }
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

    /** Turns a step into the action the manager runs and plans backups with. */
    private MigrationAction action(MigrationStep step) {
        return new MigrationAction(step.necessary(),
                step.hasPreTable() ? () -> step.preTable(context) : null,
                step.hasPostTable() ? () -> step.postTable(context) : null,
                step.warrantsBackup());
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
        int progressPercentage = (int) Math.floor((double) context.getComplete() / context.getTotal() * 100);
        return String.format("Migration to v%d %d%% complete. (%d/%d). DO NOT INTERRUPT", migratingToVersion, progressPercentage, context.getComplete(), context.getTotal());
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
            backups.pruneBackups();
            return;
        }
        if (plannedStepWarrantsBackup(storedVersion)) {
            backups.backup(storedVersion);
        }
        if (sql.isMySQL()) {
            lockConnection = sql.openMigrationConnection();
            sql.execute(lockConnection, lockTableDdl());
            acquireLock(lockConnection);
        }
        backups.pruneBackups();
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
            for (int i = firstStep; i <= target; i++) {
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
            stepsPending = false;
            releaseTransactionLock();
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

}
