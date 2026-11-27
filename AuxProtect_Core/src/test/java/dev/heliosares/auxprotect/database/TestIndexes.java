package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.PlatformType;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
            assertTrue("the unique time index this version creates must stay",
                    indexExists(after, "auxprotect_main", "uidx_auxprotect_main_time"));
        }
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

    private static TestPlugin freshPlugin() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "indexes.db");
        return new TestPlugin(null, null, null, file, null, null);
    }
}
