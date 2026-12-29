package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import dev.kshl.kshlib.exceptions.BusyException;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

/**
 * Actions created through the API live in auxprotect_api_actions but are logged in auxprotect_api;
 * registering them against the registry table used to abort startup.
 */
public class TestApiActions {

    @Test
    public void seededApiActionStartsUpAndResolvesByName() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "api-actions.db");
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
            // Creates the schema.
        }

        try (Connection connection = TestMigration.openConnection(file);
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO auxprotect_api_actions (name, nid, pid, ntext, ptext, owner, created) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            statement.setString(1, "seeded_action");
            statement.setInt(2, 4000);
            statement.setInt(3, -1);
            statement.setString(4, "Seeded");
            statement.setString(5, null);
            statement.setString(6, "test");
            statement.setLong(7, System.currentTimeMillis());
            statement.executeUpdate();
        }

        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
            EntryAction action = EntryAction.getAction("seeded_action");
            assertNotNull("the seeded action must be registered", action);
            assertEquals(Table.AUXPROTECT_API, action.getTable());
            assertEquals(4000, action.getId(false));
        }
    }

    private static File newDatabase(String name) throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), name);
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
            // Creates the schema.
        }
        return file;
    }

    private static void sql(File file, String... statements) throws Exception {
        try (Connection connection = TestMigration.openConnection(file); Statement statement = connection.createStatement()) {
            for (String sql : statements) statement.execute(sql);
        }
    }

    @Test
    public void createAction_databaseNotReady_throwsBusyAndRegistersNothing() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            var field = SQLManager.class.getDeclaredField("instance");
            field.setAccessible(true);
            Object live = field.get(null);
            SQLManager notReady = new SQLManager(plugin, null, null, null, new File(plugin.getDataFolder(), "later.db"), null, null);
            try {
                assertThrows(BusyException.class, () -> notReady.createAction("test", "early_action", "early", null));
                assertNull(EntryAction.getAction("early_action"));
            } finally {
                notReady.close();
                field.set(null, live);
            }
        }
    }

    @Test
    public void createAction_insertFails_registersNothingAndTheNextActionGetsTheSameId() throws Exception {
        File file = newDatabase("api-insert-fails.db");
        sql(file, "INSERT INTO auxprotect_api_actions (name, nid, pid, ntext) VALUES ('insert_base', 4100, -1, 'base')");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            sql(file, "ALTER TABLE auxprotect_api_actions RENAME TO away");
            assertThrows(SQLException.class, () -> plugin.getSqlManager().createAction("test", "insert_fails", "n", "p"));
            assertNull(EntryAction.getAction("insert_fails"));
            sql(file, "ALTER TABLE away RENAME TO auxprotect_api_actions");
            EntryAction next = plugin.getSqlManager().createAction("test", "insert_works", "n", "p");
            assertEquals(4101, next.id);
            assertEquals(4102, next.idPos);
        }
    }

    @Test
    public void storedOneStateAction_isLoadedWithOneState() throws Exception {
        File file = newDatabase("api-one-state.db");
        sql(file, "INSERT INTO auxprotect_api_actions (name, nid, pid, ntext) VALUES ('one_state', 4200, -1, 'did')");
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
            EntryAction action = EntryAction.getAction("one_state");
            assertFalse(action.hasDual);
            assertEquals("a true entry is stored with the same id", 4200, action.getId(true));
            assertEquals("did", action.getText(true));
        }
    }

    @Test
    public void storedActionWithATakenId_isSkippedAndTheRestLoaded() throws Exception {
        File file = newDatabase("api-clash.db");
        sql(file, "INSERT INTO auxprotect_api_actions (name, nid, pid, ntext, ptext) VALUES ('clash_first', 4300, 4301, 'n', 'p')",
                "INSERT INTO auxprotect_api_actions (name, nid, pid, ntext, ptext) VALUES ('clash_second', 4301, -1, 'n', null)",
                "INSERT INTO auxprotect_api_actions (name, nid, pid, ntext, ptext) VALUES ('clash_third', 4302, -1, 'n', null)");
        List<String> warnings = WARNINGS;
        warnings.clear();
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null) {
            @Override
            public void warning(String msg) {
                WARNINGS.add(msg);
            }
        }) {
            assertNotNull(EntryAction.getAction("clash_first"));
            assertNull(EntryAction.getAction("clash_second"));
            assertNotNull(EntryAction.getAction("clash_third"));
        }
        assertEquals(warnings.toString(), 1, warnings.stream().filter(w -> w.contains("clash_second")).count());
    }

    /**
     * Static because the plugin's constructor already logs, before an instance field exists.
     */
    private static final List<String> WARNINGS = new CopyOnWriteArrayList<>();

    @Test
    public void tableWithoutOwnerAndCreated_acceptsANewAction() throws Exception {
        File file = newDatabase("api-old-table.db");
        sql(file, "DROP TABLE auxprotect_api_actions",
                "CREATE TABLE auxprotect_api_actions (name varchar(255), nid SMALLINT, pid SMALLINT, ntext varchar(255), ptext varchar(255))");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.getSqlManager().createAction("owner_plugin", "old_table_action", "n", null);
        }
        try (Connection connection = TestMigration.openConnection(file)) {
            assertEquals(1, TestMigration.count(connection, "SELECT COUNT(*) FROM auxprotect_api_actions "
                    + "WHERE name='old_table_action' AND owner='owner_plugin' AND created > 0"));
        }
    }
}
