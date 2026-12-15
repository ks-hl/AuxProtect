package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.database.transfer.TableCopier;
import dev.heliosares.auxprotect.utils.TestPlugin;
import dev.kshl.kshlib.function.ConnectionConsumer;
import dev.kshl.kshlib.function.ConnectionFunction;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * The hooks a transfer needs: a slot only one transfer may hold, logging paused while it is held,
 * cache invalidation and a schema recreated from the plugin's own DDL.
 */
public class TestSqlManagerTransferHooks {

    private static File databaseFile(String name) throws java.io.IOException {
        return new File(MigrationFixtures.newDirectory(), name);
    }

    @Test
    public void beginTransfer_secondCall_falseUntilEndTransfer() throws Exception {
        File file = databaseFile("transfer-flag.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            SQLManager sql = plugin.getSqlManager();
            assertFalse(sql.isTransferring());
            assertTrue(sql.beginTransfer());
            assertTrue(sql.isTransferring());
            assertFalse("only one transfer may run at a time", sql.beginTransfer());
            sql.endTransfer();
            assertFalse(sql.isTransferring());
            assertTrue("the slot has to be reusable", sql.beginTransfer());
            sql.endTransfer();
        }
    }

    @Test
    public void transferring_addedEntry_isNotWrittenUntilEndTransfer() throws Exception {
        File file = databaseFile("transfer-queue.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            SQLManager sql = plugin.getSqlManager();
            assertTrue(sql.beginTransfer());
            try {
                plugin.add(new DbEntry("user", EntryAction.SESSION, false, "target", "during transfer"));
                plugin.drain();
                assertEquals("logging is paused while a transfer runs", 0, countMainRows(file));
            } finally {
                sql.endTransfer();
            }
            plugin.drain();
            assertEquals("a retained entry has to be flushed after the transfer", 1, countMainRows(file));
        }
    }

    @Test
    public void buildEmptySqliteDatabase_matchesLiveSchemaAndRestoresInstance() throws Exception {
        File liveFile = databaseFile("hooks-live.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, liveFile, null, null)) {
            SQLManager live = plugin.getSqlManager();
            File target = databaseFile("hooks-empty.db");

            SQLManager.buildEmptySqliteDatabase(plugin, target, live);

            assertSame("the singleton must point at the live manager again", live, SQLManager.getInstance());
            try (Connection expected = TestMigration.openConnection(liveFile);
                 Connection actual = TestMigration.openConnection(target)) {
                List<String> liveTables = TableCopier.listTables(expected, "");
                assertFalse(liveTables.isEmpty());
                assertEquals("the empty file has to have the same tables as a live install",
                        liveTables, TableCopier.listTables(actual, ""));
            }
            assertEquals("a fresh file has to carry the current schema version",
                    MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(target));
            try (Connection actual = TestMigration.openConnection(target)) {
                try (Statement statement = actual.createStatement();
                     ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM auxprotect_main")) {
                    assertTrue(rs.next());
                    assertEquals("a fresh file has no log entries", 0, rs.getInt(1));
                }
            }
        }
    }

    @Test
    public void buildEmptySqliteDatabase_otherThreadsKeepTheLiveManager() throws Exception {
        File liveFile = databaseFile("hooks-thread-live.db");
        BlockingPlugin plugin = new BlockingPlugin(null, null, "srv_", liveFile, null, null);
        try (plugin) {
            SQLManager live = plugin.getSqlManager();
            File target = databaseFile("hooks-thread-empty.db");
            plugin.arm();

            ExecutorService worker = Executors.newSingleThreadExecutor();
            try {
                Future<?> build = worker.submit(() -> {
                    SQLManager.buildEmptySqliteDatabase(plugin, target, live);
                    return null;
                });
                assertTrue("the build has to reach the temporary manager's init",
                        plugin.awaitReached(30, TimeUnit.SECONDS));

                assertEquals("while the build runs, another thread must still see the live prefix",
                        "srv_auxprotect_main", Table.AUXPROTECT_MAIN.toString());
                assertSame("while the build runs, the global manager must stay the live one",
                        live, SQLManager.getInstance());

                plugin.release();
                build.get(30, TimeUnit.SECONDS);
            } finally {
                worker.shutdownNow();
            }

            assertEquals("after the build the live prefix must still resolve",
                    "srv_auxprotect_main", Table.AUXPROTECT_MAIN.toString());
            assertSame(live, SQLManager.getInstance());

            try (Connection empty = TestMigration.openConnection(target)) {
                assertTrue("the empty file must have the unprefixed schema",
                        hasTable(empty, "auxprotect_main"));
                assertFalse("the empty file must not carry the live prefix",
                        hasTable(empty, "srv_auxprotect_main"));
            }
        }
    }

    /**
     * A live manager on a prefixed SQLite database whose first extra info line blocks.
     */
    private static class BlockingPlugin extends TestPlugin {
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private volatile boolean armed;

        BlockingPlugin(String hostAndPort, String database, String prefix, File sqliteFile, String user, String pass)
                throws Exception {
            super(hostAndPort, database, prefix, sqliteFile, user, pass);
        }

        void arm() {
            armed = true;
        }

        boolean awaitReached(long timeout, TimeUnit unit) throws InterruptedException {
            return reached.await(timeout, unit);
        }

        void release() {
            release.countDown();
        }

        @Override
        public void info(String msg) {
            if (armed) {
                armed = false;
                reached.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            super.info(msg);
        }
    }

    @Test
    public void buildEmptySqliteDatabase_failure_restoresInstance() throws Exception {
        File liveFile = databaseFile("hooks-live-bad.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, liveFile, null, null)) {
            SQLManager live = plugin.getSqlManager();
            File unwritable = new File("/dev/null/auxprotect/empty.db");
            assertThrows(SQLException.class, () -> SQLManager.buildEmptySqliteDatabase(plugin, unwritable, live));
            assertSame("a failure must not leave the singleton on the temporary manager",
                    live, SQLManager.getInstance());
            assertFalse(unwritable.exists());
        }
    }

    @Test
    public void reloadCaches_rowReplacedBehindTheManager_isVisible() throws Exception {
        File file = databaseFile("hooks-cache.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            SQLManager sql = plugin.getSqlManager();
            int uid = sql.getUserManager().getUID("$cached-user", true);
            assertTrue(uid > 0);
            assertEquals("$cached-user", sql.getUserManager().getUUIDFromUID(uid));

            try (Connection raw = TestMigration.openConnection(file); Statement statement = raw.createStatement()) {
                statement.execute("DELETE FROM auxprotect_uids WHERE id=" + uid);
                statement.execute("INSERT INTO auxprotect_uids (value, id) VALUES ('$imported-user', " + uid + ")");
            }

            assertEquals("the stale cached value is what the reload has to fix",
                    "$cached-user", sql.getUserManager().getUUIDFromUID(uid));

            sql.reloadCaches();

            assertEquals("$imported-user", sql.getUserManager().getUUIDFromUID(uid));
            assertEquals(uid, sql.getUserManager().getUID("$imported-user", false));
        }
    }

    @Test
    public void reloadCaches_clearsBlobCachesOfEveryManager() throws Exception {
        File file = databaseFile("hooks-blob-cache.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            SQLManager sql = plugin.getSqlManager();
            BlobManager manager = new BlobManager(Table.AUXPROTECT_INVBLOB, sql, plugin);
            sql.execute((ConnectionConsumer) manager::createTable, 5000L);

            byte[] blob = {1, 2, 3, 4, 5};
            assertEquals("the first call caches the blob under its snowflake",
                    1001L, (long) sql.execute((ConnectionFunction<Long>) c -> manager.getBlobId(c, blob, 1001L), 5000L));

            try (Connection raw = TestMigration.openConnection(file); Statement statement = raw.createStatement()) {
                statement.execute("DELETE FROM auxprotect_invblob WHERE blobid=1001");
            }

            sql.reloadCaches();

            assertEquals("a blob cached before the reload must not be handed out afterwards",
                    2002L, (long) sql.execute((ConnectionFunction<Long>) c -> manager.getBlobId(c, blob, 2002L), 5000L));
        }
    }

    @Test
    public void recreateSchema_afterDropAll_rebuildsEmptyCurrentVersionSchema() throws Exception {
        File file = databaseFile("hooks-recreate.db");
        File empty = databaseFile("hooks-recreate-empty.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            SQLManager live = plugin.getSqlManager();
            SQLManager.buildEmptySqliteDatabase(plugin, empty, live);
            List<String> expected;
            try (Connection connection = TestMigration.openConnection(empty)) {
                expected = TableCopier.listTables(connection, "");
            }

            try (Connection connection = TestMigration.openConnection(file)) {
                TableCopier.dropAll(connection, "");
                assertEquals("dropAll removed every AuxProtect table", 0, TableCopier.listTables(connection, "").size());
            }

            live.execute(connection -> {
                live.recreateSchema(connection);
                return null;
            }, 60000L);

            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals("recreated tables must match a fresh install", expected,
                        TableCopier.listTables(connection, ""));
                for (String table : List.of("auxprotect_uids", "auxprotect_enum_ids")) {
                    try (Connection fresh = TestMigration.openConnection(empty)) {
                        assertEquals("the DDL " + table + " was recreated with has to match a fresh install",
                                columns(fresh, table), columns(connection, table));
                    }
                }
                assertTrue(hasTable(connection, "auxprotect_migration_tasks"));
            }
            assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
            assertEquals(MigrationManager.TARGET_DB_VERSION, live.getVersion());
        }
    }

    private static int countMainRows(File file) throws SQLException {
        try (Connection connection = TestMigration.openConnection(file); Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM auxprotect_main")) {
            return rs.next() ? rs.getInt(1) : -1;
        }
    }

    /**
     * Column names and declared types, to prove the recreated DDL does not drift.
     */
    private static List<String> columns(Connection connection, String table) throws SQLException {
        List<String> out = new java.util.ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT * FROM " + table + " WHERE 1=0")) {
            var meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                out.add(meta.getColumnLabel(i).toLowerCase() + ":" + meta.getColumnTypeName(i).toLowerCase());
            }
        }
        return out;
    }

    private static boolean hasTable(Connection connection, String name) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='" + name + "'")) {
            return rs.next() && rs.getInt(1) > 0;
        }
    }
}
