package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.core.PlatformType;
import dev.heliosares.auxprotect.database.migrations.Step22InvDiffKey;
import dev.heliosares.auxprotect.exceptions.AlreadyExistsException;
import dev.heliosares.auxprotect.exceptions.LookupException;
import dev.heliosares.auxprotect.utils.TimeUtil;
import dev.kshl.kshlib.exceptions.BusyException;
import dev.kshl.kshlib.function.ConnectionConsumer;
import dev.kshl.kshlib.function.ConnectionFunction;
import dev.kshl.kshlib.function.ThrowingRunnable;
import dev.kshl.kshlib.sql.ConnectionManager;
import dev.kshl.kshlib.sql.DAOField;
import dev.kshl.kshlib.sql.SQLIDManager;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import lombok.Getter;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.sql.Blob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Collectors;

public class SQLManager extends ConnectionManager {
    public static final int MAX_LOOKUP_SIZE = 500000;
    /**
     * Column label of the inline position payload, identical in SQLite and MySQL.
     */
    static final String INLINE_BLOB_LABEL = "ablob";
    /**
     * Column width of the uid table, matching the uid manager's own construction.
     */
    public static final int UID_VARCHAR_LENGTH = 200;
    /**
     * The id a lookup uses for a loaded world without rows. world_id is SMALLINT, so no row can hold it.
     */
    public static final int UNLOGGED_WORLD_ID = 32768;
    private static SQLManager instance;
    /**
     * The manager {@link #getInstance()} answers with on this thread only. It is set while an empty
     * schema is being built, so the build sees its temporary unprefixed manager while every other
     * thread keeps the live one. Null everywhere else.
     */
    private static final ThreadLocal<SQLManager> instanceOverride = new ThreadLocal<>();
    private final IAuxProtect plugin;
    private final Map<String, Integer> worlds = new ConcurrentHashMap<>();
    @Getter
    private final File sqliteFile;
    private final String host;
    private final String database;
    private final String user;
    private final String pass;
    @Getter
    private final LookupManager lookupManager;
    private final BlobManager invBlobManager;
    private final BlobManager transactionBlobManager;
    /**
     * Every blob manager built on this manager, so a reload can drop all of their caches.
     */
    private final List<BlobManager> blobManagers = new CopyOnWriteArrayList<>();
    private final SQLUserManager usermanager;
    @Getter
    private final String tablePrefix;
    long rowcount;
    private volatile String serverVersion;
    private MigrationManager migrationmanager;
    private boolean isConnected;
    private boolean isConnectedAndInitDone;
    /**
     * Logging is deliberately paused while a transfer runs: {@link #tick()} and the database pump
     * do nothing, so no insert races the copy. Queued entries are kept and flushed afterwards,
     * except after an import, which calls {@link #discardPendingEntries()}.
     */
    private final AtomicBoolean transferring = new AtomicBoolean();
    private int nextWid;
    private int nextActionId = 1;
    @Getter
    private long timeConnected;
    @Getter
    @DAOField
    private final SQLIDManager.Str uidManager;
    @Getter
    @DAOField
    private final SQLIDManager.Str enumIDManager;

    private final boolean publish;

    public SQLManager(IAuxProtect plugin, String host, String database, String prefix, File sqliteFile, String user, String pass) throws ClassNotFoundException, SQLException, IOException {
        this(plugin, host, database, prefix, sqliteFile, user, pass, true);
    }

    /**
     * @param publish whether this manager becomes the one {@link #getInstance()} answers with for
     *                every thread. A temporary manager built for an empty schema passes false and
     *                is reached through {@link #instanceOverride} instead.
     */
    private SQLManager(IAuxProtect plugin, String host, String database, String prefix, File sqliteFile, String user,
                       String pass, boolean publish) throws ClassNotFoundException, SQLException, IOException {
        super(sqliteFile, host, database, user, pass, 10);
        // The prefix is assigned first so that any Table.toString() called during construction is
        // already prefixed.
        if (prefix == null || prefix.isEmpty()) {
            tablePrefix = "";
        } else {
            prefix = prefix.replaceAll(" ", "_");
            if (!prefix.endsWith("_")) {
                prefix += "_";
            }
            tablePrefix = prefix;
        }
        this.publish = publish;
        if (publish) {
            instance = this;
        }
        this.plugin = plugin;
        this.host = host;
        this.database = database;
        this.user = user;
        this.pass = pass;
        this.usermanager = new SQLUserManager(plugin, this);
        this.lookupManager = new LookupManager(this, plugin);
        this.invBlobManager = plugin.getPlatform() == PlatformType.SPIGOT ? new BlobManager(Table.AUXPROTECT_INVBLOB, this, plugin) : null;
        this.transactionBlobManager = plugin.getPlatform() == PlatformType.SPIGOT ? new BlobManager(Table.AUXPROTECT_TRANSACTIONS_BLOB, this, plugin) : null;
        this.sqliteFile = sqliteFile;
        // Built here rather than in field initialisers: those run before tablePrefix is assigned,
        // and Table.toString() would resolve to an unprefixed name.
        uidManager = new SQLIDManager.Str(tablePrefix + Table.AUXPROTECT_UIDS.name().toLowerCase(Locale.ROOT), UID_VARCHAR_LENGTH);
        enumIDManager = new SQLIDManager.Str(tablePrefix + Table.AUXPROTECT_ENUM_IDS.name().toLowerCase(Locale.ROOT));
    }

    /**
     * The live manager, or the temporary one on a thread that is building an empty schema.
     */
    public static SQLManager getInstance() {
        SQLManager override = instanceOverride.get();
        return override != null ? override : instance;
    }

    public SQLUserManager getUserManager() {
        return usermanager;
    }

    /**
     * Returns the database server's version string as the JDBC driver reports it, or null if unreadable.
     */
    public String getServerVersion() {
        return serverVersion;
    }

    public long getCount() {
        return rowcount;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public boolean isConnected() {
        return isConnected;
    }

    /**
     * Whether {@link #init(Connection)} finished, so the tables the pump writes to exist.
     */
    public boolean isConnectedAndInitDone() {
        return isConnected && isConnectedAndInitDone;
    }

    /**
     * Runs the task off the main thread once the database is ready, immediately if it already is.
     * The task never runs if the database fails to start or the plugin is disabled by then.
     */
    public void runWhenReady(Runnable task) {
        runWhenReady(whenInitialized(), plugin::isEnabled, plugin::runAsync, task);
    }

    static void runWhenReady(CompletionStage<Void> ready, BooleanSupplier enabled, Consumer<Runnable> async, Runnable task) {
        ready.thenRun(() -> {
            if (enabled.getAsBoolean()) async.accept(task);
        });
    }

    /**
     * Whether a transfer is running; logging is paused for its duration.
     */
    public boolean isTransferring() {
        return transferring.get();
    }

    /**
     * Claims the single transfer slot.
     *
     * @return false when a transfer is already running
     */
    public boolean beginTransfer() {
        return transferring.compareAndSet(false, true);
    }

    /**
     * Releases the transfer slot and lets the queue flush again.
     */
    public void endTransfer() {
        transferring.set(false);
    }

    /**
     * Throws away every queued log entry. Only an import may do this: it replaces the tables, so
     * the uids and ids the queued entries carry belong to data that no longer exists.
     */
    public void discardPendingEntries() {
        // The pump has no queue of its own; DatabaseRunnable#add puts every entry on a Table queue.
        for (Table table : Table.values()) {
            table.queue.clear();
        }
    }

    private volatile boolean truncateWalAfterInit;

    public int getVersion() {
        return migrationmanager.getVersion();
    }

    public int getOriginalVersion() {
        return migrationmanager.getOriginalVersion();
    }

    @Override
    public void init(Connection connection) throws SQLException {
        timeConnected = System.currentTimeMillis();
        try {
            serverVersion = connection.getMetaData().getDatabaseProductVersion();
        } catch (SQLException | RuntimeException e) {
            serverVersion = null;
            plugin.debug("Unable to read the database server version: " + e.getMessage());
        }
        plugin.info("Connecting to database...");

        if (!isMySQL()) {
            applyTempStoreDirectory(connection, plugin.getDataFolder());
        }

        // Before the migration manager reads the version table, or the database would look new.
        renameTurkishTables(connection);

        this.migrationmanager = new MigrationManager(this, connection, plugin);
        try {
            migrationmanager.prepare();
        } catch (SQLException e) {
            migrationmanager.releaseLock();
            throw e;
        }

        final boolean migrated = migrationmanager.willMigrate();
        try {
            executeTransaction(connection, () -> {
                migrationmanager.preTables();

                createTables(connection);

                usermanager.init(connection);

                migrationmanager.postTables();

                postTables(connection);

                createMigratedIndexes(connection);

                plugin.debug("table init done.");
            });
        } catch (Throwable e) {
            if (migrationmanager != null && migrationmanager.isMigrating()) {
                plugin.warning("An error occurred while migrating database. Rolling back changes.");
            } else {
                plugin.warning("An error occurred during initialization. Rolling back changes.");
            }
            throw e;
        } finally {
            migrationmanager.releaseLock();
        }

        isConnected = true;
        plugin.info("Connected!");

        otherConnectTasks();

        truncateWalAfterInit = migrated && !isMySQL();

        plugin.info("Init done.");
        isConnectedAndInitDone = true;
    }

    /**
     * Renames tables that 1.3.x created on a Turkish-language Java, where "I" lower-cases to a dotless i.
     *
     * <p>Names are compared here rather than with {@link #tableExists}: a MySQL collation may treat
     * the two letters as equal.
     */
    private void renameTurkishTables(Connection connection) throws SQLException {
        Set<String> existing = new HashSet<>();
        try (ResultSet rs = connection.getMetaData().getTables(connection.getCatalog(), null, "%", new String[]{"TABLE"})) {
            while (rs.next()) existing.add(rs.getString("TABLE_NAME"));
        }
        Map<String, String> renames = new LinkedHashMap<>();
        for (Table table : Table.values()) {
            String right = tablePrefix + table.getName();
            String old = tablePrefix + dotless(table.getName());
            if (old.equals(right) || !existing.contains(old)) continue;
            if (existing.contains(right)) {
                throw new StartRefusedException("Found both " + old + " and " + right + " in the database. AuxProtect cannot tell which one"
                        + " holds your data. Rename or drop one of them, then restart.");
            }
            renames.put(old, right);
        }
        if (renames.isEmpty()) return;

        if (isMySQL()) {
            execute(connection, "RENAME TABLE " + renames.entrySet().stream()
                    .map(e -> quote(e.getKey()) + " TO " + quote(e.getValue())).collect(Collectors.joining(", ")));
            for (String table : renames.values()) dropTurkishIndexes(connection, table);
        } else {
            executeTransaction(connection, () -> {
                for (Entry<String, String> rename : renames.entrySet()) {
                    execute(connection, "ALTER TABLE " + quote(rename.getKey()) + " RENAME TO " + quote(rename.getValue()));
                    dropTurkishIndexes(connection, rename.getValue());
                }
            });
            // KshLib runs init in one transaction, and SQLite cannot back up a database with uncommitted changes.
            if (!connection.getAutoCommit()) connection.commit();
        }
        plugin.info("Renamed " + renames.size() + " tables that an older version created with Turkish letters.");
    }

    /**
     * Drops the indexes named after the old table name, which the schema creates again under the right name.
     */
    private void dropTurkishIndexes(Connection connection, String table) throws SQLException {
        List<String> indexes = query(connection, isMySQL()
                ? "SELECT DISTINCT index_name FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = ?"
                : "SELECT name FROM sqlite_master WHERE type='index' AND sql IS NOT NULL AND tbl_name = ?", rs -> {
            List<String> names = new ArrayList<>();
            while (rs.next()) names.add(rs.getString(1));
            return names;
        }, table);
        for (String index : indexes) {
            if (index.indexOf(DOTLESS_I) < 0) continue;
            execute(connection, "DROP INDEX " + quote(index) + (isMySQL() ? " ON " + quote(table) : ""));
        }
    }

    private static final char DOTLESS_I = '\u0131';

    /**
     * The name as a Turkish-language Java lower-cased it.
     */
    public static String dotless(String name) {
        return name.replace('i', DOTLESS_I);
    }

    private String quote(String identifier) {
        String mark = isMySQL() ? "`" : "\"";
        return mark + identifier.replace(mark, mark + mark) + mark;
    }

    @Override
    protected void postInit() throws SQLException {
        if (truncateWalAfterInit) {
            // Outside init: a checkpoint cannot truncate while the init connection still has statements open.
            // The rewritten database would otherwise stay in the write-ahead log at full size.
            try {
                truncateWal();
            } catch (SQLException | BusyException e) {
                plugin.warning("Could not truncate the write-ahead log: " + e.getMessage());
            }
        }
        runAutoPurge();
    }

    /**
     * Moves everything in SQLite's write-ahead log into the database file and empties the log.
     *
     * @return false when another connection kept part of the log from being moved
     */
    private boolean truncateWal() throws SQLException, BusyException {
        return execute((ConnectionFunction<Boolean>) connection -> {
            try (Statement statement = connection.createStatement();
                 ResultSet rs = statement.executeQuery("PRAGMA wal_checkpoint(TRUNCATE)")) {
                return !rs.next() || rs.getInt(1) == 0;
            }
        }, 30000L);
    }

    /**
     * Test-only hook: when it returns true for a table, that table's startup purge fails. Null in production.
     */
    static java.util.function.Predicate<Table> autoPurgeFailureHook;

    /**
     * Runs the startup auto-purge and vacuum outside the init transaction; never throws.
     */
    void runAutoPurge() {
        try {
            if (!publish) return;
            long periodicity = plugin.getAPConfig().getAutoPurgePeriodicity();
            if (periodicity <= 0) return;
            long timeSincePurge = System.currentTimeMillis() - getLast(LastKeys.AUTO_PURGE);
            if (timeSincePurge < periodicity) {
                plugin.info(Language.L.COMMAND__PURGE__SKIPAUTO.translate(TimeUtil.millisToString(timeSincePurge)));
                return;
            }
            boolean anypurge = false;
            boolean failed = false;
            int count = 0;
            for (Table table : Table.values()) {
                if (table.canPurge() && table.exists(plugin)
                        && table.getAutoPurgeInterval() >= Table.MIN_PURGE_INTERVAL) {
                    anypurge = true;
                    plugin.info(Language.L.COMMAND__PURGE__PURGING.translate(table.toString()));
                    try {
                        if (autoPurgeFailureHook != null && autoPurgeFailureHook.test(table)) {
                            throw new SQLException("forced by test");
                        }
                        count += purge(table, table.getAutoPurgeInterval());
                    } catch (Exception e) {
                        failed = true;
                        plugin.warning(Language.L.COMMAND__PURGE__ERROR.translate());
                        plugin.print(e);
                    }
                }
            }
            if (anypurge) {
                if (!isMySQL()) {
                    try {
                        execute(this::vacuum, 30000L);
                    } catch (SQLException | BusyException e) {
                        plugin.warning(Language.L.COMMAND__PURGE__ERROR.translate());
                        plugin.print(e);
                    }
                }
                plugin.info(Language.L.COMMAND__PURGE__COMPLETE_COUNT.translate(count));
                if (failed) {
                    plugin.warning("Auto-purge did not finish; it will be retried at the next start.");
                } else {
                    setLast(LastKeys.AUTO_PURGE, System.currentTimeMillis());
                }
            }
        } catch (Exception e) {
            plugin.warning(Language.L.COMMAND__PURGE__ERROR.translate());
            plugin.print(e);
        }
    }

    /**
     * Points SQLite's temporary directory at the plugin data folder.
     *
     * <p>The setting is process-wide ({@code sqlite3_temp_directory}), deprecated, and SQLite
     * requires it to be set before any connection creates a temporary file. It therefore runs once
     * during init rather than inside {@link #vacuum(Connection)}: the maintenance VACUUM must not
     * need a writable system temporary partition.
     *
     * <p>SQLite only: MySQL has no such pragma, so this returns without issuing a statement there.
     */
    void applyTempStoreDirectory(Connection connection, File dir) {
        if (isMySQL()) {
            return;
        }
        if (dir == null) {
            return;
        }
        if (!dir.mkdirs() && !dir.isDirectory()) {
            plugin.warning("Unable to create the data folder " + dir
                    + "; SQLite will keep using the system temporary directory.");
            return;
        }
        String escaped = dir.getAbsolutePath().replace("'", "''");
        try {
            execute(connection, "PRAGMA temp_store_directory = '" + escaped + "'");
        } catch (SQLException e) {
            plugin.warning("Unable to point the SQLite temporary directory at " + dir + ": " + e.getMessage());
        }
    }

    protected void otherConnectTasks() {
    }

    /**
     * A connection outside the pool, used for the migration lock. It has to carry its own
     * auto-commit so the lock row is visible to other servers before the migration transaction
     * commits.
     */
    public Connection openMigrationConnection() throws SQLException {
        if (isMySQL()) {
            return DriverManager.getConnection("jdbc:mysql://" + host + "/" + database, user, pass);
        }
        return DriverManager.getConnection("jdbc:sqlite:" + sqliteFile.getAbsolutePath());
    }

    public void close() {
        isConnected = false;
        // KshLib closes the writing connection before the read-only ones, so SQLite would leave the log behind.
        if (!isMySQL()) {
            boolean moved;
            try {
                moved = truncateWal();
            } catch (SQLException | BusyException e) {
                moved = false;
            } catch (IllegalStateException e) {
                // Never initialized, already closed, or closed from a thread KshLib refuses.
                moved = true;
            }
            if (!moved) {
                plugin.warning("Could not write everything into auxprotect.db; keep auxprotect.db-wal with it when you copy it.");
            }
        }
        super.close();
    }

    @Override
    protected void debug(String line) {
        plugin.debug(line, 5);
    }

    @Override
    protected boolean checkAsync() {
        return !plugin.isPrimaryThread();
    }

    @Override
    protected boolean isDebug() {
        return plugin.getAPConfig().getDebug() >= 5;
    }

    /**
     * Writes a consistent copy of the SQLite database, including commits still in the WAL.
     * Returns the file path, or null on MySQL or when the copy failed.
     */
    @Nullable
    public String backup(Connection connection) {
        if (isMySQL()) return null;

        File backupsDir = new File(sqliteFile.getParentFile(), "backups");
        if (!backupsDir.exists()) {
            boolean ignored = backupsDir.mkdirs();
        }
        File backup = dev.heliosares.auxprotect.utils.FileStamp.unique(backupsDir, "backup-v" + migrationmanager.getVersion() + "-",
                dev.heliosares.auxprotect.utils.FileStamp.format(System.currentTimeMillis(), java.time.ZoneId.systemDefault()), ".db");

        try {
            MigrationBackups.writeBackup(connection, backup);
        } catch (SQLException e) {
            plugin.warning("Failed to create backup: " + e.getMessage());
            plugin.print(e);
            return null;
        }
        return backup.getAbsolutePath();
    }

    protected void createTables(Connection connection) throws SQLException {

        if (invBlobManager != null) {
            invBlobManager.createTable(connection);
        }

        if (transactionBlobManager != null) {
            transactionBlobManager.createTable(connection);
        }

        if (plugin.getPlatform() == PlatformType.SPIGOT) {
            // Its manager lives in the Spigot module, but an exported file needs the table too.
            BlobManager.createTable(this, connection, Table.AUXPROTECT_INVDIFFBLOB);
        }

        boolean doIndex = plugin.getAPConfig().isIndexing();
        if (doIndex) {
            plugin.info("Initializing and indexing tables... (this may take a while if you have a big database and it's the first time indexing)");
        }
        for (Table table : Table.values()) {
            if (table.hasAPEntries() && table.exists(plugin)) {
                execute(connection, table.getSQLCreateString(plugin.getPlatform(), isMySQL()));
                createIndexes(connection, table, doIndex);
            }
        }
        String stmt;
        if (plugin.getPlatform() == PlatformType.SPIGOT) {
            execute(connection, Step22InvDiffKey.createStatement(Table.AUXPROTECT_INVDIFF.toString()));
            createIndexIfAbsent(connection, Table.AUXPROTECT_INVDIFF.toString(),
                    Step22InvDiffKey.indexName(Table.AUXPROTECT_INVDIFF.toString()), false, "time, uid");

            stmt = "CREATE TABLE IF NOT EXISTS " + Table.AUXPROTECT_WORLDS;
            stmt += " (name varchar(255), wid SMALLINT);";
            execute(connection, stmt);

            loadWorlds(connection);
        }

        execute(connection, "CREATE TABLE IF NOT EXISTS " + Table.AUXPROTECT_LASTS + " (name SMALLINT PRIMARY KEY, value BIGINT)");
        for (LastKeys key : LastKeys.values()) {
            try {
                execute(connection, "INSERT INTO " + Table.AUXPROTECT_LASTS + " (name) VALUES (?)", key.id);
            } catch (SQLException ignored) {
                // Ensures each LastKeys has a value, so we can just UPDATE later
            }
        }

        execute(connection, "CREATE TABLE IF NOT EXISTS " + Table.AUXPROTECT_API_ACTIONS + " (name varchar(255), nid SMALLINT, pid SMALLINT, ntext varchar(255), ptext varchar(255), owner varchar(255), created BIGINT)");
        // Databases from 1.2.x have the table without these two.
        for (String column : List.of("owner varchar(255)", "created BIGINT")) {
            if (!columnExists(connection, Table.AUXPROTECT_API_ACTIONS.toString(), column.substring(0, column.indexOf(' ')))) {
                execute(connection, "ALTER TABLE " + Table.AUXPROTECT_API_ACTIONS + " ADD COLUMN " + column);
            }
        }

        try (Statement statement = connection.createStatement()) {
            try (ResultSet results = statement.executeQuery("SELECT * FROM " + Table.AUXPROTECT_API_ACTIONS)) {
                while (results.next()) {
                    String key = results.getString("name");
                    int nid = results.getInt("nid");
                    int pid = results.getInt("pid");
                    String ntext = results.getString("ntext");
                    String ptext = results.getString("ptext");
                    nextActionId = Math.max(nextActionId, Math.max(nid, pid) + 1);
                    try {
                        if (pid <= 0) {
                            new EntryAction(key, nid, ntext, Table.AUXPROTECT_API);
                        } else {
                            new EntryAction(key, nid, pid, ntext, ptext, Table.AUXPROTECT_API);
                        }
                    } catch (IllegalArgumentException e) {
                        plugin.warning("Skipped the custom action '" + key + "': " + e.getMessage());
                    }
                }
            }
        }
    }

    /**
     * Creates every index that applies to one table. Idempotent, so it runs again after migrations.
     */
    private void createIndexes(Connection connection, Table table, boolean doIndex) throws SQLException {
        for (Table.Index index : Table.Index.values()) {
            if (!index.exists(table, plugin.getPlatform())) continue;
            // Uniqueness is correctness, not a performance option, so it is created even when indexing is off.
            if (!doIndex && !index.isUnique()) continue;
            // A database migrated from before target_id existed only gains that column in a
            // migration step; the post-migration pass creates this index then.
            if (index == Table.Index.TARGET && !columnExists(connection, table.toString(), "target_id")) continue;
            // A table keyed by time already enforces uniqueness, so the unique index on time would
            // duplicate the primary key.
            if (index == Table.Index.TIME && timeIsPrimaryKey(connection, table.toString())) continue;
            createIndexIfAbsent(connection, table, index);
        }
    }

    /**
     * Second index pass after migrations: drops the indexes this schema no longer creates and
     * creates the ones whose columns a migration added.
     */
    private void createMigratedIndexes(Connection connection) throws SQLException {
        dropObsoleteIndexes(connection);
        boolean doIndex = plugin.getAPConfig().isIndexing();
        for (Table table : Table.values()) {
            if (table.hasAPEntries() && table.exists(plugin)) {
                createIndexes(connection, table, doIndex);
            }
        }
    }

    /**
     * Drops indexes an existing table may carry from an older version but this schema no longer
     * creates, such as the target index on the position table or the unique index on time
     * beside a time primary key. It runs whatever the indexing option says, because such an index
     * is wrong rather than optional.
     *
     * <p>The decision asks {@link Table.Index#exists} with {@link PlatformType#SPIGOT} rather than
     * the running platform: a proxy shares a database whose schema a server created, and its view
     * of the tables has no location columns, so asking with the proxy platform would drop every
     * location index.
     */
    private void dropObsoleteIndexes(Connection connection) throws SQLException {
        for (Table table : Table.values()) {
            if (!table.hasAPEntries() || !table.exists(plugin)) continue;
            String name = table.toString();
            if (!tableExists(connection, name)) continue;
            for (Table.Index index : Table.Index.values()) {
                boolean obsolete = !index.exists(table, PlatformType.SPIGOT);
                if (!obsolete && index == Table.Index.TIME && timeIsPrimaryKey(connection, name)) {
                    obsolete = true;
                }
                if (!obsolete) continue;
                String indexName = index.getName(table);
                if (!indexExists(connection, name, indexName)) continue;
                dropIndexIfPresent(connection, name, indexName);
                plugin.info("Dropped obsolete index " + indexName + " on " + name);
            }
        }
    }

    protected void postTables(Connection connection) throws SQLException {
        if (getLast(connection, LastKeys.LEGACY_POSITIONS) == 0)
            setLast(connection, LastKeys.LEGACY_POSITIONS, System.currentTimeMillis());
        widenMoneyColumns(connection);
    }

    /**
     * Widens the money columns of a MySQL table made before they held 18 digits.
     *
     * <p>Not a schema step: SQLite ignores the declared size, and any pending step would make every
     * SQLite server take a full backup.
     */
    private void widenMoneyColumns(Connection connection) throws SQLException {
        if (!isMySQL() || plugin.getPlatform() != PlatformType.SPIGOT) return;
        String table = Table.AUXPROTECT_TRANSACTIONS.toString();
        boolean narrow = query(connection, """
                SELECT 1 FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME IN ('cost', 'balance')
                AND NUMERIC_PRECISION < 18 LIMIT 1""", ResultSet::next, table);
        if (!narrow) return;
        plugin.info("Widening the money columns of " + table + ". This may take a while on a large table.");
        Map<String, String> columns = Table.AUXPROTECT_TRANSACTIONS.getColumns(plugin.getPlatform());
        execute(connection, "ALTER TABLE " + table + " MODIFY cost " + columns.get("cost")
                + ", MODIFY balance " + columns.get("balance"));
    }

    /**
     * Test-only hook that runs immediately before the VACUUM statement; production leaves it null.
     */
    static ThrowingRunnable<SQLException> vacuumStatementHook;

    public void vacuum(Connection connection) throws SQLException {
        if (plugin.getAPConfig().doDisableVacuum()) {
            plugin.info("Vacuum is disabled. To force this run `ap sqli vacuum` from the console.");
            return;
        }
        long sinceLastVac = System.currentTimeMillis() - getLast(connection, LastKeys.VACUUM);
        if (sinceLastVac < 24L * 3600000L * 6L) {
            plugin.info(Language.L.COMMAND__PURGE__NOTVACUUM.translate(TimeUtil.millisToString(sinceLastVac)));
            return;
        }
        plugin.info(Language.L.COMMAND__PURGE__VACUUM.translate());
        try {
            if (vacuumStatementHook != null) {
                vacuumStatementHook.run();
            }
            execute(connection, "VACUUM");
        } catch (SQLException e) {
            // Maintenance must never block startup, and a skipped vacuum must not be stamped as
            // done: the next start has to retry it. The early return keeps setLast out of reach.
            if (e.getErrorCode() == 13) {
                plugin.warning("Skipped the database vacuum: there is not enough room in the temporary partition ("
                        + plugin.getDataFolder() + "). The plugin keeps running; free space and restart, or set disablevacuum: true.");
            } else {
                plugin.warning("Skipped the database vacuum: " + e.getMessage());
                plugin.print(e);
            }
            return;
        }
        setLast(connection, LastKeys.VACUUM, System.currentTimeMillis());
    }

    protected boolean putPosEntry(PreparedStatement preparedStatement, DbEntry dbEntry, AtomicInteger i) throws SQLException {
        return false;
    }

    protected void putXrayEntry(PreparedStatement preparedStatement, DbEntry dbEntry, AtomicInteger i) throws SQLException {
    }

    protected boolean putSingleItemEntry(PreparedStatement preparedStatement, DbEntry dbEntry, AtomicInteger i) throws SQLException, BusyException {
        return false;
    }

    protected void putTransaction(PreparedStatement preparedStatement, DbEntry dbEntry, AtomicInteger i) throws SQLException, BusyException {
    }


    /**
     * Returns the text unchanged, or with non-ASCII characters replaced when SanitizeUnicode is on.
     */
    protected String sanitizeText(@Nullable String text) {
        if (text == null) {
            return null;
        }
        if (!plugin.getAPConfig().isSanitizeUnicode()) {
            return text;
        }
        return ConnectionManager.sanitize(text);
    }

    /**
     * Writes one batch of a table's queue; entries that could not be stored go back to its front.
     */
    QueueWriter.Result put(Connection connection, Table table) {
        return new QueueWriter<>(table.queue, this) {
            @Override
            void write(Connection connection, List<DbEntry> entries) throws SQLException, BusyException {
                insert(connection, table, entries, this::executing);
            }

            @Override
            State state(DbEntry entry) {
                return entry.writeState();
            }

            @Override
            String describe(DbEntry entry) {
                return entry.getAction() + " entry to " + table;
            }
        }.writeBatch(connection);
    }

    private void insert(Connection connection, Table table, List<DbEntry> entries, Runnable executing) throws SQLException, BusyException {
        long start = System.nanoTime();
        StringBuilder stmt = new StringBuilder("INSERT INTO " + table + " ");
        int numColumns = table.getNumColumns(plugin.getPlatform());
        String inc = Table.getValuesTemplate(numColumns);
        final boolean hasLocation = table.hasLocation(plugin.getPlatform());
        final boolean hasData = table.hasData();
        final boolean hasAction = table.hasActionId();
        final boolean hasLook = table.hasLook();
        stmt.append(table.getValuesHeader(plugin.getPlatform()));
        stmt.append(" VALUES");
        for (int i = 0; i < entries.size(); i++) {
            stmt.append("\n").append(inc);
            if (i + 1 == entries.size()) {
                stmt.append(";");
            } else {
                stmt.append(",");
            }
        }
        try (PreparedStatement statement = connection.prepareStatement(stmt.toString())) {

            AtomicInteger i = new AtomicInteger(1);
            for (DbEntry dbEntry : entries) {
                final int prior = i.get();
                statement.setLong(i.getAndIncrement(), dbEntry.getSnowflake());
                statement.setInt(i.getAndIncrement(), dbEntry.getUid());
                int action = dbEntry.getState() ? dbEntry.getAction().idPos : dbEntry.getAction().id;

                if (hasAction) {
                    statement.setInt(i.getAndIncrement(), action);
                }
                if (hasLocation) {
                    statement.setInt(i.getAndIncrement(), getOrCreateWID(connection, dbEntry.getWorld()));
                    statement.setInt(i.getAndIncrement(), dbEntry.getX());
                    statement.setInt(i.getAndIncrement(), Math.max(Math.min(dbEntry.getY(), Short.MAX_VALUE), Short.MIN_VALUE));
                    statement.setInt(i.getAndIncrement(), dbEntry.getZ());

                    if (!putPosEntry(statement, dbEntry, i) && table == Table.AUXPROTECT_POSITION) {
                        statement.setByte(i.getAndIncrement(), (byte) 0);
                    }
                }
                if (hasLook) {
                    statement.setInt(i.getAndIncrement(), dbEntry.getPitch());
                    statement.setInt(i.getAndIncrement(), dbEntry.getYaw());
                }
                if (table.hasStringTarget()) {
                    String target = sanitizeText(dbEntry.getTargetUUID());
                    statement.setString(i.getAndIncrement(), target);
                    if (table == Table.AUXPROTECT_LONGTERM) {
                        statement.setInt(i.getAndIncrement(), target.toLowerCase(Locale.ROOT).hashCode());
                    }
                } else {
                    statement.setInt(i.getAndIncrement(), dbEntry.getTargetId());
                }

                putXrayEntry(statement, dbEntry, i);

                if (hasData) {
                    statement.setString(i.getAndIncrement(), sanitizeText(dbEntry.getData()));
                }
                if (table.hasBlob()) {
                    if (dbEntry.hasBlob() && dbEntry.getBlob() != null) {
                        statement.setBytes(i.getAndIncrement(), dbEntry.getBlob());
                    } else statement.setNull(i.getAndIncrement(), Types.NULL);
                } else if (table.hasBlobID()) {
                    if (dbEntry.hasBlob() && dbEntry.getBlob() != null) {
                        long blobid = getBlobManager(table).getBlobId(connection, dbEntry.getBlob(), dbEntry.getSnowflake());
                        statement.setLong(i.getAndIncrement(), blobid);
                    } else statement.setNull(i.getAndIncrement(), Types.NULL);
                    if (table.hasItemMeta()) {
                        if (!putSingleItemEntry(statement, dbEntry, i)) {
                            statement.setNull(i.getAndIncrement(), Types.NULL);
                            statement.setNull(i.getAndIncrement(), Types.NULL);
                        }
                    }
                }

                putTransaction(statement, dbEntry, i);

                if (i.get() - prior != numColumns) {
                    plugin.warning("Incorrect number of columns provided inserting action "
                            + dbEntry.getAction().toString() + " into " + table);
                    plugin.warning(i.get() - prior + " =/= " + numColumns);
                    plugin.warning("Statement: " + stmt);
                    throw new IllegalArgumentException();
                }
            }

            executing.run();
            statement.executeUpdate();
        }

        int count = entries.size();
        rowcount += count;
        double elapsed = (System.nanoTime() - start) / 1000000.0;
        plugin.debug(table + ": Logged " + count + " entrie(s) in " + (Math.round(elapsed * 10.0) / 10.0) + "ms. ("
                + (Math.round(elapsed / count * 10.0) / 10.0) + "ms each)", 3);
    }

    public int purge(Table table, long time) throws SQLException, BusyException {
        return execute(connection -> {
            return purge(connection, table, time);
        }, 3000L);
    }

    public int purge(Connection connection, Table table, long time) throws SQLException {
        if (!isConnected)
            return 0;
        if (time < Table.MIN_PURGE_INTERVAL) {
            return 0;
        }
        int count = 0;
        if (table == null) {
            for (Table table1 : Table.values()) {
                if (!table1.hasAPEntries()) {
                    continue;
                }
                if (!table1.exists(plugin)) {
                    continue;
                }
                if (!table1.canPurge()) {
                    continue;
                }
                count += purge(connection, table1, time);
            }
            return count;
        }
        // A time longer than the clock would overflow below and delete every row.
        long snowflake = Math.max(0, System.currentTimeMillis() - time) * Snowflake.COUNTER_FACTOR;

        count += executeReturnRows(connection, "DELETE FROM " + table + " WHERE (time < ?);", snowflake);
        if (table == Table.AUXPROTECT_INVENTORY) {
            count += executeReturnRows(connection, "DELETE FROM " + Table.AUXPROTECT_INVDIFF + " WHERE (time < ?)", snowflake);
            count += executeReturnRows(connection, "DELETE FROM " + Table.AUXPROTECT_INVDIFFBLOB + " WHERE "
                    + Table.AUXPROTECT_INVDIFFBLOB + ".blobid NOT IN (SELECT DISTINCT blobid FROM "
                    + Table.AUXPROTECT_INVDIFF + " WHERE blobid" + (isMySQL() ? " IS" : "") + " NOT NULL)");
            count += executeReturnRows(connection, "DELETE FROM " + Table.AUXPROTECT_INVBLOB + " WHERE "
                    + Table.AUXPROTECT_INVBLOB + ".blobid NOT IN (SELECT DISTINCT blobid FROM "
                    + Table.AUXPROTECT_INVENTORY + " WHERE blobid" + (isMySQL() ? " IS" : "") + " NOT NULL)");
        }
        return count;
    }

    /**
     * The stored id of a world, or -1 when it has none. Never waits on the database.
     */
    public int getWID(String world) {
        return world == null ? -1 : worlds.getOrDefault(world, -1);
    }

    /**
     * The world id a lookup searches for: the stored id, {@link #UNLOGGED_WORLD_ID} for a loaded
     * world without rows, or -1 for an unknown world. Never waits on the database.
     */
    public int getLookupWID(String world) {
        int wid = getWID(world);
        if (wid >= 0) return wid;
        return world != null && plugin.doesWorldExist(world) ? UNLOGGED_WORLD_ID : -1;
    }

    /**
     * The id of a world, storing a new one for a loaded world. For the writer only.
     *
     * @param connection the writer's own connection
     * @return the id, or -1 when no such world is loaded
     */
    private int getOrCreateWID(Connection connection, String world) throws SQLException {
        int known = getWID(world);
        if (known >= 0 || world == null || !plugin.doesWorldExist(world)) {
            return known;
        }
        execute(connection, "INSERT INTO " + Table.AUXPROTECT_WORLDS + " (name, wid) VALUES (?,?)", world, nextWid);
        worlds.put(world, nextWid);
        rowcount++;
        return nextWid++;
    }

    public String getWorld(int wid) {
        for (Entry<String, Integer> entry : worlds.entrySet()) {
            if (entry.getValue() == wid) {
                return entry.getKey();
            }
        }
        return null;
    }

    public ArrayList<DbEntry> getAllUnratedXrayRecords(long since) {

        String stmt = "SELECT * FROM " + Table.AUXPROTECT_XRAY + " WHERE rating=-1";
        if (since > 0) {
            stmt += " AND time>" + since * Snowflake.COUNTER_FACTOR;
        }
        try {
            return lookupManager.lookup(Table.AUXPROTECT_XRAY, stmt, null);
        } catch (LookupException e) {
            plugin.print(e);
        }
        return null;
    }

    /**
     * @see dev.heliosares.auxprotect.api.AuxProtectAPI#createAction(String, String, String, String)
     */
    @SuppressWarnings("unused")
    public synchronized EntryAction createAction(@Nonnull String plugin, @Nonnull String key, @Nonnull String ntext, @Nullable String ptext) throws AlreadyExistsException, SQLException, BusyException {
        if (!isConnectedAndInitDone() || !isReady()) {
            throw new BusyException("AuxProtect's database is not ready yet. Create the action again once it is, for example from SQLManager.runWhenReady.");
        }
        if (plugin == null || key == null || ntext == null) {
            throw new IllegalArgumentException("plugin, key and ntext must not be null");
        }
        if (plugin.isEmpty()) throw new IllegalArgumentException("plugin cannot be empty.");
        if (key.isEmpty()) throw new IllegalArgumentException("key cannot be empty.");
        if (ntext.isEmpty()) throw new IllegalArgumentException("ntext cannot be empty.");

        EntryAction preexisting = EntryAction.getAction(key);
        if (preexisting != null) throw new AlreadyExistsException(preexisting);

        final int nid = nextActionId;
        final int pid = ptext == null ? -1 : nid + 1;

        execute("INSERT INTO " + Table.AUXPROTECT_API_ACTIONS + " (name, nid, pid, ntext, ptext, owner, created) VALUES (?, ?, ?, ?, ?, ?, ?)", 30000L, key, nid, pid, ntext, ptext, plugin, System.currentTimeMillis());

        // Registered only once it is stored, so a failed save leaves nothing behind.
        nextActionId = Math.max(nid, pid) + 1;
        if (ptext == null) return new EntryAction(key, nid, ntext, Table.AUXPROTECT_API);
        return new EntryAction(key, nid, pid, ntext, ptext, Table.AUXPROTECT_API);
    }

    /**
     * Called by every {@link BlobManager} built on this manager so reloads can clear its cache.
     */
    void registerBlobManager(BlobManager manager) {
        if (manager == null) return;
        synchronized (blobManagers) {
            if (!blobManagers.contains(manager)) {
                blobManagers.add(manager);
            }
        }
    }

    private BlobManager getBlobManager(Table table) {
        return switch (table) {
            case AUXPROTECT_INVENTORY -> invBlobManager;
            case AUXPROTECT_TRANSACTIONS -> transactionBlobManager;
            default ->
                    throw new IllegalArgumentException("Table " + table + " does not have an associated blob manager.");
        };
    }

    public void count() {
        long total = 0;
        plugin.info("Counting rows..");
        for (Table table : Table.values()) {
            if (!table.exists(plugin) || !table.hasAPEntries()) {
                continue;
            }
            try {
                total += count(table);
            } catch (BusyException e) {
                plugin.warning("Database busy, unable to count rows of " + table);
            } catch (SQLException e) {
                plugin.warning("An error occurred counting rows of " + table);
                plugin.print(e);
            }
        }
        plugin.info("Count complete. There are " + total + " rows.");
        rowcount = total;
    }

    public int count(Table table) throws SQLException, BusyException {
        return execute((ConnectionFunction<Integer>) connection -> count(connection, table.toString()), 5000L);
    }

    /**
     * Times {@code SELECT 1} round trips, one after another on one connection; never throws.
     * Returns the samples in nanoseconds taken before {@code limitMillis} ran out, or an empty array when no connection was obtained.
     */
    public long[] measureLatency(int samples, long limitMillis) {
        try {
            return execute((ConnectionFunction<long[]>) connection -> {
                long[] taken = new long[Math.max(0, samples)];
                int n = 0;
                long first = 0;
                try (Statement statement = connection.createStatement()) {
                    statement.setQueryTimeout(3);
                    for (; n < taken.length; n++) {
                        long start = System.nanoTime();
                        if (n == 0) {
                            first = start;
                        } else if (start - first >= limitMillis * 1_000_000L) {
                            break;
                        }
                        try (ResultSet rs = statement.executeQuery("SELECT 1")) {
                            rs.next();
                        }
                        taken[n] = System.nanoTime() - start;
                    }
                } catch (SQLException ignored) {
                }
                return java.util.Arrays.copyOf(taken, n);
            }, 3000L);
        } catch (Exception e) {
            return new long[0];
        }
    }

    /**
     * A dump row count; {@code estimated} marks MySQL's information_schema estimate.
     */
    public record DumpCount(long value, boolean estimated) {
    }

    /**
     * Counts a table for /ap dump without letting a stalled writer disable the dump: waits at most
     * 3 s for the connection and 3 s for the statement.
     */
    public DumpCount countForDump(Table table) throws SQLException, BusyException {
        return execute((ConnectionFunction<DumpCount>) connection -> {
            if (isMySQL()) {
                String stmt = "SELECT TABLE_ROWS FROM information_schema.TABLES"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?";
                try (PreparedStatement statement = connection.prepareStatement(stmt)) {
                    statement.setQueryTimeout(3);
                    statement.setString(1, table.toString());
                    try (ResultSet rs = statement.executeQuery()) {
                        return new DumpCount(rs.next() ? rs.getLong(1) : 0, true);
                    }
                }
            }
            try (Statement statement = connection.createStatement()) {
                statement.setQueryTimeout(3);
                try (ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
                    return new DumpCount(rs.next() ? rs.getLong(1) : 0, false);
                }
            }
        }, 3000L);
    }

    /**
     * The SQLite file this manager owns, or null on MySQL.
     */
    public File getSqliteFile() {
        return sqliteFile;
    }

    public byte[] getBlob(DbEntry entry) throws SQLException, BusyException {
        if (entry.getAction().getTable().hasBlob()) {
            return query("SELECT ablob FROM " + entry.getAction().getTable() + " WHERE time=? LIMIT 1", rs -> {
                if (!rs.next()) return null;
                return readInlineBlob(rs, isMySQL());
            }, 10000L, entry.getSnowflake());
        } else {
            return getBlobManager(entry.getAction().getTable()).getBlob(entry);
        }
    }

    public void getMultipleBlobs(DbEntry... entries) throws SQLException, BusyException {
        execute(connection -> {
            Table table = null;
            StringBuilder stmt = new StringBuilder("SELECT time,ablob FROM %s WHERE time IN (");
            HashMap<Long, DbEntry> entryHash = new HashMap<>();
            for (DbEntry entry : entries) {
                if (table == null) table = entry.getAction().getTable();
                else if (table != entry.getAction().getTable())
                    throw new IllegalArgumentException("Incompatible actions");
                stmt.append(entry.getSnowflake()).append(",");
                entryHash.put(entry.getSnowflake(), entry);
            }
            if (table == null) return;
            stmt = new StringBuilder(String.format(stmt.substring(0, stmt.length() - 1), table) + ")");
            query(connection, stmt.toString(), rs -> {
                while (rs.next()) {
                    entryHash.get(rs.getLong("time")).setBlob(readInlineBlob(rs, isMySQL()));
                }
            });
        }, 30000L);
    }

    /**
     * Reads the inline {@code ablob} column of the current row. SQLite returns null for SQL NULL through
     * {@code getBytes}. MySQL returns a null {@link Blob} for SQL NULL, which must not be dereferenced; an
     * empty blob is returned as {@code byte[0]}, so only SQL NULL maps to null.
     */
    static byte[] readInlineBlob(ResultSet rs, boolean mysql) throws SQLException {
        if (!mysql) {
            return rs.getBytes(INLINE_BLOB_LABEL);
        }
        Blob blob = rs.getBlob(INLINE_BLOB_LABEL);
        if (blob == null) {
            return null;
        }
        try (InputStream stream = blob.getBinaryStream()) {
            return stream.readAllBytes();
        } catch (IOException e) {
            throw new SQLException("Failed to read " + INLINE_BLOB_LABEL, e);
        }
    }

    protected void incrementRows() {
        rowcount++;
    }

    public void cleanup() {
        if (usermanager != null) {
            usermanager.cleanup();
        }
        if (invBlobManager != null) {
            invBlobManager.cleanup();
        }
        if (transactionBlobManager != null) {
            transactionBlobManager.cleanup();
        }
    }

    private int tickStart;

    public void tick(boolean force) {
        if (!isReady() || !isConnected() || !isConnectedAndInitDone) return;
        if (transferring.get()) return;
        try {
            execute((ConnectionConsumer) connection -> tickPuts(connection, force), 0L);
        } catch (BusyException e) {
            // On SQLite another thread holds the connection; on MySQL no connection could be made.
            if (isMySQL() && !isClosed() && pendingEntries() > 0) reportConnectionLost();
        } catch (SQLException e) {
            plugin.print(e);
        }
        cleanup();
    }

    /**
     * Writes the queued entries of every table.
     *
     * @return false when the connection was lost, so nothing more can be written this tick
     */
    protected boolean tickPuts(Connection connection, boolean force) {
        final long deadline = System.nanoTime() + (force ? 30_000L : 1_000L) * 1_000_000L;
        final Table[] tables = Table.values();
        final boolean[] failed = new boolean[tables.length];
        final int start = tickStart % tables.length;
        tickStart = (start + 1) % tables.length;
        while (true) {
            int written = 0;
            for (int n = 0; n < tables.length; n++) {
                int idx = (start + n) % tables.length;
                if (failed[idx]) continue;
                QueueWriter.Result result = put(connection, tables[idx]);
                written += result.taken();
                if (result.stop() == QueueWriter.Failure.CONNECTION) return false;
                if (result.stop() != null) failed[idx] = true;
                if (System.nanoTime() - deadline > 0) return true;
            }
            if (written == 0) return true;
        }
    }

    /**
     * How many entries wait to be written, counted for the connection warning.
     */
    protected int pendingEntries() {
        int pending = 0;
        for (Table table : Table.values()) pending += table.queue.size();
        return pending;
    }

    private volatile boolean connectionLost;
    private long lastWriteFailureWarning;

    /**
     * Warns once per outage; call it after the unwritten entries are back in their queue.
     */
    void reportConnectionLost() {
        if (connectionLost) return;
        connectionLost = true;
        plugin.warning("Lost the database connection. " + pendingEntries()
                + " entries are waiting and will be written when it is back.");
    }

    void reportWritten() {
        if (!connectionLost) return;
        connectionLost = false;
        plugin.warning("The database connection is back.");
    }

    /**
     * Warns at most once a minute about a write that failed for another reason and is tried again.
     */
    void reportWriteFailure(String entry, Exception e) {
        long now = System.currentTimeMillis();
        if (now - lastWriteFailureWarning < 60_000L) return;
        lastWriteFailureWarning = now;
        plugin.warning("Could not log one " + entry + "; " + pendingEntries()
                + " entries are waiting and will be tried again: " + e);
    }

    void reportSkipped(String entry, Exception e) {
        plugin.warning("Could not log one " + entry + "; it was skipped: " + e);
    }

    public void setLast(LastKeys key, long value) throws SQLException, BusyException {
        key.value = value;
        execute((ConnectionConsumer) connection -> setLast(connection, key, value), 30000L);
    }

    public void setLast(Connection connection, LastKeys key, long value) throws SQLException {
        key.value = value;
        execute(connection, "UPDATE " + Table.AUXPROTECT_LASTS + " SET value=? WHERE name=?", value, key.id);
    }

    public long getLast(LastKeys key) throws SQLException, BusyException {
        if (key.value != null) return key.value;
        return execute((ConnectionFunction<Long>) connection -> getLast(connection, key), 30000L);
    }

    public long getLast(Connection connection, LastKeys key) throws SQLException {
        if (key.value != null) return key.value;
        try (PreparedStatement stmt = connection.prepareStatement("SELECT value FROM " + Table.AUXPROTECT_LASTS + " WHERE name=?")) {
            stmt.setShort(1, key.id);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) return rs.getLong(1);
            }
            return -1;
        }
    }

    @Nullable
    public String getMigrationStatus() {
        if (migrationmanager == null) return null;
        return migrationmanager.getProgressString();
    }

    protected IAuxProtect getPlugin() {
        return plugin;
    }

    /**
     * Test-only: drops the static LastKeys cache so a new TestPlugin reads the database again.
     */
    static void clearLastCacheForTests() {
        for (LastKeys key : LastKeys.values()) {
            key.value = null;
        }
    }

    public enum LastKeys {
        AUTO_PURGE(1), VACUUM(2), TELEMETRY(3), LEGACY_POSITIONS(4);

        public final short id;
        private Long value;

        LastKeys(int id) {
            this.id = (short) id;
        }
    }

    public DbEntry convertToTransactionEntryForMigration(DbEntry entry, EntryAction action, short quantity, double cost, double balance, int target_id2) throws SQLException, BusyException {
        return null;
    }

    public String indexedBy(String index) {
        return String.format(isMySQL() ? "USE INDEX (%s)" : "INDEXED BY %s", index);
    }

    /**
     * MySQL 8 accepts no conditional form of index creation or dropping, so existence is queried
     * first and a plain statement is issued.
     */
    public boolean indexExists(Connection connection, String table, String index) throws SQLException {
        final String resolved = resolveTableName(table);
        if (isMySQL()) {
            return query(connection, """
                    SELECT 1 FROM information_schema.statistics
                    WHERE table_schema = DATABASE() AND table_name = ? AND index_name = ?
                    LIMIT 1""", ResultSet::next, resolved, index);
        }
        return query(connection, "SELECT 1 FROM sqlite_master WHERE type='index' AND tbl_name=? AND name=?",
                ResultSet::next, resolved, index);
    }

    // KshLib passes a null catalog to DatabaseMetaData, which searches every database on MySQL/MariaDB.
    // The overrides below use the connected catalog (null on SQLite, as before).
    @Override
    public boolean tableExists(Connection connection, String table) throws SQLException {
        try (ResultSet rs = connection.getMetaData().getTables(connection.getCatalog(), null, table, new String[]{"TABLE"})) {
            return rs.next();
        }
    }

    @Override
    public boolean columnExists(Connection connection, String table, String column) throws SQLException {
        try (ResultSet rs = connection.getMetaData().getColumns(connection.getCatalog(), null, table, column)) {
            return rs.next();
        }
    }

    @Override
    public boolean primaryKeyExists(Connection connection, String table) throws SQLException {
        try (ResultSet rs = connection.getMetaData().getPrimaryKeys(connection.getCatalog(), null, table)) {
            return rs.next();
        }
    }

    @Override
    public boolean uniqueConstraintExists(Connection connection, String table, String... columns) throws SQLException {
        java.util.Set<String> wanted = new java.util.HashSet<>();
        for (String column : columns) wanted.add(column.toLowerCase(Locale.ROOT));
        Map<String, java.util.Set<String>> indexes = new HashMap<>();
        try (ResultSet rs = connection.getMetaData().getIndexInfo(connection.getCatalog(), null, table, true, false)) {
            while (rs.next()) {
                if (rs.getBoolean("NON_UNIQUE")) continue;
                String name = rs.getString("INDEX_NAME");
                String column = rs.getString("COLUMN_NAME");
                if (name == null || column == null) continue;
                indexes.computeIfAbsent(name, k -> new java.util.HashSet<>()).add(column.toLowerCase(Locale.ROOT));
            }
        }
        for (java.util.Set<String> set : indexes.values()) {
            if (set.equals(wanted)) return true;
        }
        return false;
    }

    /**
     * Whether time is the primary key of the table, which enforces uniqueness just as well.
     */
    public boolean timeIsPrimaryKey(Connection connection, String table) throws SQLException {
        // The catalog must be the connected one: a null catalog may answer from a same-named
        // table in another database on MySQL/MariaDB.
        try (ResultSet rs = connection.getMetaData().getPrimaryKeys(connection.getCatalog(), null, resolveTableName(table))) {
            while (rs.next()) {
                if ("time".equalsIgnoreCase(rs.getString("COLUMN_NAME"))) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nonnull
    private String resolveTableName(@Nonnull String table) {
        if (tablePrefix == null || tablePrefix.isEmpty() || table.startsWith(tablePrefix)) {
            return table;
        }
        return tablePrefix + table;
    }

    public String getCreateIndexStatement(String table, String index, boolean unique, String columns) {
        return "CREATE " + (unique ? "UNIQUE " : "") + "INDEX " + index + " ON " + resolveTableName(table) + " (" + columns + ")";
    }

    public void createIndexIfAbsent(Connection connection, String table, String index, boolean unique, String columns) throws SQLException {
        if (indexExists(connection, table, index)) return;
        execute(connection, getCreateIndexStatement(table, index, unique, columns));
    }

    public void createIndexIfAbsent(Connection connection, Table table, Table.Index index) throws SQLException {
        if (indexExists(connection, table.toString(), index.getName(table))) return;
        execute(connection, index.getCreate(table));
    }

    public void dropIndexIfPresent(Connection connection, String table, String index) throws SQLException {
        if (!indexExists(connection, table, index)) return;
        execute(connection, getDropIndexStatement(index, resolveTableName(table), false));
    }

    /**
     * Drops indexes left behind by pre-v20 migrations: the unique (time, action_id) index, and the two
     * non-unique time indexes the old action created and dropped again, which survive when a run dies
     * in between. uidx_table_time is this version's own index and is never touched here.
     */
    public void dropLegacyTimeActionIndexes(Connection connection) throws SQLException {
        for (Table table : Table.values()) {
            if (!table.hasAPEntries()) continue;
            String name = table.toString();
            if (!tableExists(connection, name)) continue;
            dropIndexIfPresent(connection, name, "uidx_" + table + "_time_action");
            dropIndexIfPresent(connection, name, "idx_" + table + "_time");
            dropIndexIfPresent(connection, name, "idx_" + table + "_action_time");
        }
    }

    /**
     * Drops every cached uid, enum value, username, blob, world and last-key value and reads them
     * from the database again. Required after an import replaced the tables the caches came from.
     */
    public void reloadCaches() throws SQLException {
        try {
            execute((ConnectionConsumer) this::reloadCaches, 60000L);
        } catch (BusyException e) {
            throw new SQLException("The database was busy while reloading cached values.", e);
        }
    }

    private void reloadCaches(Connection connection) throws SQLException {
        uidManager.clearCache();
        enumIDManager.clearCache();
        usermanager.clearCache();
        for (BlobManager manager : blobManagers) manager.clearCache();
        // World ids belong to the replaced world table. nextWid is left alone so an id handed out
        // before the import is never reused.
        worlds.clear();
        if (plugin.getPlatform() == PlatformType.SPIGOT) {
            loadWorlds(connection);
        }
        loadLastKeys(connection);
    }

    /**
     * Re-reads one key at a time so a row that vanished (or reappeared) is reflected exactly.
     */
    private void loadLastKeys(Connection connection) throws SQLException {
        for (LastKeys key : LastKeys.values()) {
            key.value = null;
            key.value = getLast(connection, key);
        }
    }

    /**
     * Recreates an empty current-version schema on a live connection, after every AuxProtect table
     * was dropped. The DDL is the plugin's own ({@link #createTables(Connection)} and
     * {@link SQLUserManager#init(Connection)}); no backup is taken and no data migration runs
     * because there is no data left to migrate.
     *
     * <p>Callers must hold the transfer slot and call {@link #reloadCaches()} afterwards.
     */
    public void recreateSchema(Connection connection) throws SQLException {
        worlds.clear();
        MigrationManager fresh = new MigrationManager(this, connection, plugin);
        fresh.createVersionTables();
        createTables(connection);
        recreateIdTables(connection);
        usermanager.init(connection);
        postTables(connection);
        createMigratedIndexes(connection);
        fresh.stampVersion();
        migrationmanager = fresh;
    }

    /**
     * Recreates the two id tables {@link SQLIDManager} owns: uids and enum ids.
     */
    private void recreateIdTables(Connection connection) throws SQLException {
        initIdManagerAgain(uidManager, connection);
        initIdManagerAgain(enumIDManager, connection);
    }

    /**
     * Runs {@link SQLIDManager#init(Connection)} again on one of this manager's id managers so
     * that its table is recreated after an import dropped it.
     *
     * <p>SQLIDManager refuses to initialise twice and keeps its DDL private, and the plugin has no
     * other way to reach that DDL (repeating it here would let a recreated database drift from a
     * fresh install). Its guard field is therefore cleared for the duration of the call; the DDL
     * itself still comes from the library. If KshLib ever renames the field this fails loudly
     * rather than silently leaving the table out, and a test compares the recreated columns with a
     * fresh install's.
     */
    private static void initIdManagerAgain(SQLIDManager<?> manager, Connection connection) throws SQLException {
        try {
            Field initDone = SQLIDManager.class.getDeclaredField("initDone");
            initDone.setAccessible(true);
            initDone.setBoolean(manager, false);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new SQLException("Unable to recreate the " + manager.getTableName()
                    + " table: " + e.getMessage(), e);
        }
        manager.init(connection);
    }

    /**
     * Writes an empty, current-version AuxProtect schema into a SQLite file.
     *
     * <p>The DDL comes from the plugin itself: a temporary SQLite manager over the file is
     * initialised normally, so the file gets exactly the tables and indexes a fresh SQLite install
     * has (no table list is duplicated here). {@link Table#toString()} resolves through
     * {@link #getInstance()}, which answers with the temporary manager on this thread only, so
     * every other thread keeps resolving table names against the live manager while the file is
     * built. The override is cleared in a finally block; the global manager is never touched.
     *
     * @param restoreInstanceTo the live manager, kept for callers; the build no longer swaps it
     */
    public static void buildEmptySqliteDatabase(IAuxProtect plugin, File file, SQLManager restoreInstanceTo) throws SQLException {
        SQLManager previousOverride = instanceOverride.get();
        try {
            SQLManager temporary = new SQLManager(plugin, null, null, null, file, null, null, false);
            instanceOverride.set(temporary);
            try {
                temporary.init();
            } finally {
                temporary.close();
            }
        } catch (ClassNotFoundException | IOException e) {
            throw new SQLException("Unable to create " + file.getName() + ": " + e.getMessage(), e);
        } finally {
            if (previousOverride == null) {
                instanceOverride.remove();
            } else {
                instanceOverride.set(previousOverride);
            }
        }
    }

    /**
     * Loads the world name to id map, as both init and {@link #reloadCaches()} need.
     */
    private void loadWorlds(Connection connection) throws SQLException {
        String stmt = "SELECT * FROM " + Table.AUXPROTECT_WORLDS + ";";
        debugSQLStatement(stmt);
        try (Statement statement = connection.createStatement()) {
            try (ResultSet results = statement.executeQuery(stmt)) {
                while (results.next()) {
                    String world = results.getString("name");
                    int wid = results.getInt("wid");
                    worlds.put(world, wid);
                    if (wid >= nextWid) {
                        nextWid = wid + 1;
                    }
                }
            }
        }
    }
}
