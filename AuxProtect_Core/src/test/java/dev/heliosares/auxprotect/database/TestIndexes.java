package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.PlatformType;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Index creation must work on engines without a conditional form, and the unique index must be on
 * time alone.
 */
public class TestIndexes {

    @Test
    public void indexExistsReportsFalseThenTrueAroundCreateIndexIfAbsent() throws Exception {
        try (TestPlugin plugin = freshPlugin()) {
            SQLManager sql = plugin.getSqlManager();
            sql.execute(connection -> {
                sql.execute(connection, "CREATE TABLE idx_probe (time BIGINT, uid INT)");
                assertFalse(sql.indexExists(connection, "idx_probe", "idx_idx_probe_time"));

                sql.createIndexIfAbsent(connection, "idx_probe", "idx_idx_probe_time", false, "time");
                assertTrue(sql.indexExists(connection, "idx_probe", "idx_idx_probe_time"));

                // A second call must not throw a duplicate-index error.
                sql.createIndexIfAbsent(connection, "idx_probe", "idx_idx_probe_time", false, "time");
                assertTrue(sql.indexExists(connection, "idx_probe", "idx_idx_probe_time"));

                sql.dropIndexIfPresent(connection, "idx_probe", "idx_idx_probe_time");
                assertFalse(sql.indexExists(connection, "idx_probe", "idx_idx_probe_time"));

                // Dropping an absent index must not throw either.
                sql.dropIndexIfPresent(connection, "idx_probe", "idx_idx_probe_time");
                return null;
            }, 30000L);
        }
    }

    @Test
    public void generatedIndexStatementsAreUnconditional() {
        for (Table table : new Table[]{Table.AUXPROTECT_MAIN, Table.AUXPROTECT_LONGTERM, Table.AUXPROTECT_CHAT}) {
            for (Table.Index index : Table.Index.values()) {
                String create = index.getCreate(table);
                assertFalse(create, create.contains("IF NOT EXISTS"));
                assertFalse(create, create.contains("IF EXISTS"));
            }
        }
    }

    @Test
    public void uniqueIndexCoversTimeOnly() {
        String create = Table.Index.TIME.getCreate(Table.AUXPROTECT_MAIN);
        assertEquals("CREATE UNIQUE INDEX uidx_auxprotect_main_time ON auxprotect_main (time)", create);
        assertFalse("a (time, action_id) index does not enforce a unique time",
                create.contains("action_id"));
    }

    @Test
    public void legacyTimeActionIndexIsDropped() throws Exception {
        try (TestPlugin plugin = freshPlugin()) {
            SQLManager sql = plugin.getSqlManager();
            sql.execute(connection -> {
                sql.execute(connection, "CREATE UNIQUE INDEX uidx_auxprotect_main_time_action "
                        + "ON auxprotect_main (time, action_id)");
                assertTrue(sql.indexExists(connection, "auxprotect_main", "uidx_auxprotect_main_time_action"));

                sql.dropLegacyTimeActionIndexes(connection);
                assertFalse(sql.indexExists(connection, "auxprotect_main", "uidx_auxprotect_main_time_action"));
                return null;
            }, 30000L);
        }
    }

    @Test
    public void staleTimeIndexesFromAFailedMigrationAreDropped() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v19PartialUidsWithStaleTimeIndexes();
        try (Connection before = TestMigration.openConnection(file)) {
            assertTrue("the fixture must carry the index the old migration left behind",
                    indexExists(before, "auxprotect_main", "idx_auxprotect_main_time"));
            assertTrue("the fixture must carry the index the old migration left behind",
                    indexExists(before, "auxprotect_main", "idx_auxprotect_main_action_time"));
        }

        try (TestPlugin ignored = TestMigration.open(file)) {
        }

        try (Connection after = TestMigration.openConnection(file)) {
            assertFalse("a legacy non-unique time index must not survive",
                    indexExists(after, "auxprotect_main", "idx_auxprotect_main_time"));
            assertFalse("a legacy non-unique action_time index must not survive",
                    indexExists(after, "auxprotect_main", "idx_auxprotect_main_action_time"));
            assertFalse("a unique index on time beside a time primary key must be dropped",
                    indexExists(after, "auxprotect_main", "uidx_auxprotect_main_time"));
        }
    }

    @Test
    public void freshDatabase_hasNoUniqueIndexOnTimeAndStillRejectsDuplicateTimes() throws Exception {
        try (TestPlugin plugin = freshPlugin()) {
            File file = plugin.getSqlManager().getSqliteFile();
            try (Connection connection = TestMigration.openConnection(file)) {
                for (Table table : Table.values()) {
                    if (!table.hasAPEntries() || !TestMigration.tableExists(connection, table.getName())) continue;
                    String name = table.getName();
                    assertFalse(name + " is keyed by time and must not carry a duplicate unique index",
                            countUniqueTimeConstraints(connection, name) > 1);
                    assertEquals(name + " must keep exactly one unique constraint on time",
                            1, countUniqueTimeConstraints(connection, name));
                }
                execute(connection, "INSERT INTO auxprotect_main (time, uid, action_id) VALUES (1700000000000000000, 1, 128)");
            }
            SQLException thrown = assertThrows(SQLException.class, () -> {
                try (Connection connection = TestMigration.openConnection(file)) {
                    execute(connection, "INSERT INTO auxprotect_main (time, uid, action_id) VALUES (1700000000000000000, 2, 128)");
                }
            });
            assertTrue("the primary key must still reject a duplicate time: " + thrown.getMessage(),
                    thrown.getMessage().toLowerCase().contains("unique") || thrown.getMessage().toLowerCase().contains("constraint"));
        }
    }

    @Test
    public void startup_dropsTheUniqueTimeIndexFromATableKeyedByTime() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "legacy-time-index.db");
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
        }
        try (Connection connection = TestMigration.openConnection(file)) {
            execute(connection, "CREATE UNIQUE INDEX uidx_auxprotect_main_time ON auxprotect_main (time)");
            assertTrue(indexExists(connection, "auxprotect_main", "uidx_auxprotect_main_time"));
        }

        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
        }

        try (Connection connection = TestMigration.openConnection(file)) {
            assertFalse("a unique index beside the time primary key must be dropped",
                    indexExists(connection, "auxprotect_main", "uidx_auxprotect_main_time"));
            assertEquals("the primary key must be the only unique constraint left on time",
                    1, countUniqueTimeConstraints(connection, "auxprotect_main"));
        }
    }

    @Test
    public void migratedFixtures_keepExactlyOneUniqueConstraintOnTime() throws Exception {
        Map<String, File> fixtures = new LinkedHashMap<>();
        fixtures.put("v15", new MigrationFixtures(MigrationFixtures.newDirectory()).v15());
        fixtures.put("v19 clean", new MigrationFixtures(MigrationFixtures.newDirectory()).v19Clean());
        for (Map.Entry<String, File> fixture : fixtures.entrySet()) {
            try (TestPlugin ignored = TestMigration.open(fixture.getValue())) {
                assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(fixture.getValue()));
            }
            try (Connection connection = TestMigration.openConnection(fixture.getValue())) {
                for (Table table : Table.values()) {
                    if (!table.hasAPEntries() || !TestMigration.tableExists(connection, table.getName())) continue;
                    assertEquals(fixture.getKey() + ": " + table.getName()
                                    + " must have exactly one unique constraint on time",
                            1, countUniqueTimeConstraints(connection, table.getName()));
                }
            }
        }
    }

    @Test
    public void migratedTableWithoutATimePrimaryKey_keepsItsUniqueTimeIndex() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        try (TestPlugin ignored = TestMigration.open(file)) {
        }
        try (Connection connection = TestMigration.openConnection(file)) {
            assertTrue("the v15 main table is not keyed by time, so the unique index is all it has",
                    indexExists(connection, "auxprotect_main", "uidx_auxprotect_main_time"));
            assertEquals(1, countUniqueTimeConstraints(connection, "auxprotect_main"));
        }
    }

    /**
     * Unique constraints whose only column is time: the primary key's own index and any
     * {@code uidx_<table>_time} index both count.
     */
    private static int countUniqueTimeConstraints(Connection connection, String table) throws SQLException {
        int count = 0;
        try (var statement = connection.prepareStatement("SELECT name, \"unique\" FROM pragma_index_list(?)")) {
            statement.setString(1, table);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    if (rs.getInt(2) != 1) continue;
                    String index = rs.getString(1);
                    List<String> columns = new ArrayList<>();
                    try (var info = connection.prepareStatement("SELECT name FROM pragma_index_info(?) ORDER BY seqno")) {
                        info.setString(1, index);
                        try (ResultSet indexes = info.executeQuery()) {
                            while (indexes.next()) {
                                columns.add(indexes.getString(1));
                            }
                        }
                    }
                    if (columns.equals(List.of("time"))) count++;
                }
            }
        }
        return count;
    }

    @Test
    public void targetIndexCoversActionAndTarget() {
        String create = Table.Index.TARGET.getCreate(Table.AUXPROTECT_LONGTERM);
        assertEquals("CREATE INDEX idx_auxprotect_longterm_action_target ON auxprotect_longterm (action_id, target_id)", create);
    }

    @Test
    public void targetIndexExistsOnlyOnTablesWithTargetId() {
        assertFalse("a string-target table has no target_id column",
                Table.Index.TARGET.exists(Table.AUXPROTECT_COMMANDS, PlatformType.SPIGOT));
        assertTrue("the longterm table stores numeric target_id",
                Table.Index.TARGET.exists(Table.AUXPROTECT_LONGTERM, PlatformType.SPIGOT));
        assertFalse("position rows never have a target",
                Table.Index.TARGET.exists(Table.AUXPROTECT_POSITION, PlatformType.SPIGOT));
        assertTrue("spam rows are looked up by target",
                Table.Index.TARGET.exists(Table.AUXPROTECT_SPAM, PlatformType.SPIGOT));
        assertTrue("main keeps its target index",
                Table.Index.TARGET.exists(Table.AUXPROTECT_MAIN, PlatformType.SPIGOT));
    }

    @Test
    public void freshDatabase_hasATargetIndexOnSpamButNotOnPosition() throws Exception {
        try (TestPlugin plugin = freshPlugin()) {
            File file = plugin.getSqlManager().getSqliteFile();
            try (Connection connection = TestMigration.openConnection(file)) {
                assertTrue("spam keeps a target index",
                        indexExists(connection, "auxprotect_spam", "idx_auxprotect_spam_action_target"));
                assertFalse("position must not carry a target index",
                        indexExists(connection, "auxprotect_position", "idx_auxprotect_position_action_target"));
                assertTrue(indexExists(connection, "auxprotect_main", "idx_auxprotect_main_action_target"));
                assertTrue(indexExists(connection, "auxprotect_longterm", "idx_auxprotect_longterm_action_target"));
            }
        }
    }

    @Test
    public void startup_dropsTheTargetIndexFromAnExistingPositionTableOnly() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "legacy-target-index.db");
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
        }
        try (Connection connection = TestMigration.openConnection(file)) {
            execute(connection, "CREATE INDEX idx_auxprotect_position_action_target ON auxprotect_position (action_id, target_id)");
            if (!indexExists(connection, "auxprotect_spam", "idx_auxprotect_spam_action_target")) {
                execute(connection, "CREATE INDEX idx_auxprotect_spam_action_target ON auxprotect_spam (action_id, target_id)");
            }
            assertTrue(indexExists(connection, "auxprotect_position", "idx_auxprotect_position_action_target"));
        }

        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
        }

        try (Connection connection = TestMigration.openConnection(file)) {
            assertFalse("position must lose the target index on startup",
                    indexExists(connection, "auxprotect_position", "idx_auxprotect_position_action_target"));
            assertTrue("spam keeps its target index",
                    indexExists(connection, "auxprotect_spam", "idx_auxprotect_spam_action_target"));
            assertTrue("longterm keeps its target index",
                    indexExists(connection, "auxprotect_longterm", "idx_auxprotect_longterm_action_target"));
            assertTrue("main keeps its target index",
                    indexExists(connection, "auxprotect_main", "idx_auxprotect_main_action_target"));
        }
    }

    @Test
    public void startupWithIndexingOff_stillDropsTheTargetIndexFromPosition() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "legacy-target-index-off.db");
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
        }
        try (Connection connection = TestMigration.openConnection(file)) {
            execute(connection, "CREATE INDEX idx_auxprotect_position_action_target ON auxprotect_position (action_id, target_id)");
        }

        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null, "Indexing: false\n")) {
        }

        try (Connection connection = TestMigration.openConnection(file)) {
            assertFalse("the indexing option must not keep a wrong index",
                    indexExists(connection, "auxprotect_position", "idx_auxprotect_position_action_target"));
        }
    }

    @Test
    public void startup_createsTheSpamTargetIndexOnAnExistingDatabaseWithoutOne() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "spam-index-missing.db");
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
        }
        try (Connection connection = TestMigration.openConnection(file)) {
            execute(connection, "DROP INDEX idx_auxprotect_spam_action_target");
            assertFalse(indexExists(connection, "auxprotect_spam", "idx_auxprotect_spam_action_target"));
        }
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
        }
        try (Connection connection = TestMigration.openConnection(file)) {
            assertTrue(indexExists(connection, "auxprotect_spam", "idx_auxprotect_spam_action_target"));
        }
    }

    @Test
    public void targetIndexIsCreatedOnInit() throws Exception {
        try (TestPlugin plugin = freshPlugin()) {
            SQLManager sql = plugin.getSqlManager();
            sql.execute(connection -> {
                assertTrue(indexExists(connection, "auxprotect_longterm", "idx_auxprotect_longterm_action_target"));
                assertFalse("the commands table must not get a target_id index",
                        indexExists(connection, "auxprotect_commands", "idx_auxprotect_commands_action_target"));
                return null;
            }, 30000L);
        }
    }

    @Test
    public void targetIndexIsCreatedOnMigration() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        try (TestPlugin ignored = TestMigration.open(file)) {
        }
        try (Connection connection = TestMigration.openConnection(file)) {
            assertTrue("longterm gains target_id in a migration step",
                    indexExists(connection, "auxprotect_longterm", "idx_auxprotect_longterm_action_target"));
            assertTrue(indexExists(connection, "auxprotect_main", "idx_auxprotect_main_action_target"));
            assertTrue("chat gains target_id and has no action_id, so the index is on target_id",
                    indexExists(connection, "auxprotect_chat", "idx_auxprotect_chat_action_target"));
        }
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static boolean indexExists(Connection connection, String table, String index) throws SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='index' AND tbl_name=? AND name=?")) {
            statement.setString(1, table);
            statement.setString(2, index);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        }
    }

    @Test
    public void timeIsPrimaryKey_asksTheConnectedCatalog() throws Exception {
        try (TestPlugin plugin = freshPlugin()) {
            SQLManager sql = plugin.getSqlManager();
            List<String> catalogs = new ArrayList<>();
            sql.execute(connection -> {
                assertTrue("the probe must see auxprotect_main as keyed by time",
                        sql.timeIsPrimaryKey(catalogRecordingConnection(connection, "aux_test", catalogs), "auxprotect_main"));
                return null;
            }, 30000L);
            assertEquals(List.of("aux_test"), catalogs);
        }
    }

    @Test
    public void timeIsPrimaryKey_tableWithoutATimePrimaryKey_returnsFalse() throws Exception {
        try (TestPlugin plugin = freshPlugin()) {
            SQLManager sql = plugin.getSqlManager();
            List<String> catalogs = new ArrayList<>();
            sql.execute(connection -> {
                execute(connection, "CREATE TABLE idx_no_time_pk (time BIGINT, uid INT, PRIMARY KEY (uid))");
                assertFalse(sql.timeIsPrimaryKey(catalogRecordingConnection(connection, "aux_test", catalogs), "idx_no_time_pk"));
                return null;
            }, 30000L);
            assertEquals(List.of("aux_test"), catalogs);
        }
    }

    /**
     * Wraps a connection so getCatalog reports {@code catalog} and getPrimaryKeys records the
     * catalog it is asked about, then answers from the real metadata.
     */
    private static Connection catalogRecordingConnection(Connection connection, String catalog, List<String> catalogs) throws SQLException {
        DatabaseMetaData delegate = connection.getMetaData();
        DatabaseMetaData metadata = (DatabaseMetaData) Proxy.newProxyInstance(DatabaseMetaData.class.getClassLoader(),
                new Class<?>[]{DatabaseMetaData.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getPrimaryKeys")) {
                        catalogs.add((String) args[0]);
                        return delegate.getPrimaryKeys(null, (String) args[1], (String) args[2]);
                    }
                    return invoke(delegate, method, args);
                });
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getCatalog")) return catalog;
                    if (method.getName().equals("getMetaData")) return metadata;
                    return invoke(connection, method, args);
                });
    }

    private static Object invoke(Object target, java.lang.reflect.Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static TestPlugin freshPlugin() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "indexes.db");
        return new TestPlugin(null, null, null, file, null, null);
    }
}
