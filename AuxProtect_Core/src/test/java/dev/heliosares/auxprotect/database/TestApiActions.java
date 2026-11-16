package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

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
}
