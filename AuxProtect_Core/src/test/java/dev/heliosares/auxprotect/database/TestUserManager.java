package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.Assert.assertEquals;

/**
 * A player's first sighting of an address is recorded once and only once, and the username lookup
 * must survive a player that has no username row yet.
 */
public class TestUserManager {

    private static final String IP = "1.2.3.4";

    @Test
    public void firstLoginWritesExactlyOneIpRow() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "users.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.getSqlManager().getUserManager().updateUsernameAndIP(UUID.randomUUID(), "Alice", IP);
            plugin.drain();
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals(1, rows(connection, EntryAction.IP.id));
                assertEquals(1, rows(connection, EntryAction.USERNAME.id));
            }
        }
    }

    @Test
    public void secondLoginWithTheSameIpWritesNothing() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "users-again.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            UUID uuid = UUID.randomUUID();
            plugin.getSqlManager().getUserManager().updateUsernameAndIP(uuid, "Alice", IP);
            plugin.drain();
            plugin.getSqlManager().getUserManager().updateUsernameAndIP(uuid, "Alice", IP);
            plugin.drain();
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals("a known address must not be logged twice", 1, rows(connection, EntryAction.IP.id));
                assertEquals("an unchanged name must not be logged twice", 1, rows(connection, EntryAction.USERNAME.id));
            }
        }
    }

    @Test
    public void playerWithoutAUsernameRowStillRecordsTheName() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "users-new.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            // No username row exists at all for this player: this used to throw.
            plugin.getSqlManager().getUserManager().updateUsernameAndIP(UUID.randomUUID(), "Bob", IP);
            plugin.drain();
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals(1, rows(connection, EntryAction.USERNAME.id));
            }
        }
    }

    @Test
    public void anotherPlayersIpRowDoesNotSuppressThisPlayers() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "users-shared-ip.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.getSqlManager().getUserManager().updateUsernameAndIP(UUID.randomUUID(), "Alice", IP);
            plugin.drain();
            plugin.getSqlManager().getUserManager().updateUsernameAndIP(UUID.randomUUID(), "Bob", IP);
            plugin.drain();
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals("each player needs their own row for the shared address", 2, rows(connection, EntryAction.IP.id));
            }
        }
    }

    private static int rows(Connection connection, int actionId) throws SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM auxprotect_longterm WHERE action_id=?")) {
            statement.setInt(1, actionId);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? rs.getInt(1) : -1;
            }
        }
    }
}
