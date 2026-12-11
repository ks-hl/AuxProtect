package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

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
    public void updateUsernameAndIP_ipActionDisabled_storesNoIpButKeepsTheUsername() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "users-ip-disabled.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            boolean previous = EntryAction.IP.isEnabled();
            EntryAction.IP.setEnabled(false);
            try {
                runDisabledIpCheck(plugin, file);
            } finally {
                EntryAction.IP.setEnabled(previous);
            }
        }
    }

    private static void runDisabledIpCheck(TestPlugin plugin, File file) throws Exception {
        plugin.getSqlManager().getUserManager().updateUsernameAndIP(UUID.randomUUID(), "Heliosares", "203.0.113.7");
        plugin.drain();
        try (Connection connection = TestMigration.openConnection(file)) {
            assertEquals("a disabled ip action must not store the address", 0,
                    TestMigration.count(connection, "SELECT COUNT(*) FROM " + Table.AUXPROTECT_UIDS
                            + " WHERE value='203.0.113.7'"));
            assertEquals(0, rows(connection, EntryAction.IP.id));
            assertEquals(1, rows(connection, EntryAction.USERNAME.id));
        }
    }

    @Test
    public void takePendingInventory_returnsTheBlobOnceThenNull() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "pending.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            UUID uuid = UUID.randomUUID();
            users.updateUsernameAndIP(uuid, "Heliosares", IP);
            plugin.drain();
            int uid = users.getUID("$" + uuid, false);
            users.setPendingInventory(uid, new byte[]{1, 2, 3});
            assertArrayEquals(new byte[]{1, 2, 3}, users.takePendingInventory(uid));
            assertNull("a second claim must find nothing", users.takePendingInventory(uid));
            assertNull("the blob must be deleted, not just read", users.getPendingInventory(uid));
            assertNull(users.takePendingInventory(0));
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

    @Test
    public void getUIDFromUsername_knownName_returnsPlayerUid() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "users-lookup.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            UUID uuid = UUID.randomUUID();
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            users.updateUsernameAndIP(uuid, "Alice", IP);
            plugin.drain();
            int playerUid = users.getUID("$" + uuid, false);
            assertEquals(playerUid, users.getUIDFromUsername("Alice"));
            assertTrue("a player uid is always positive", playerUid > 0);
            assertNotEquals("the name-string id must not be returned",
                    users.getUID("Alice", false), users.getUIDFromUsername("Alice"));
        }
    }

    @Test
    public void getUIDFromUsername_uuidForms_returnSamePlayerUid() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "users-uuid.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            UUID uuid = UUID.randomUUID();
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            users.updateUsernameAndIP(uuid, "Alice", IP);
            plugin.drain();
            int playerUid = users.getUID("$" + uuid, false);
            assertEquals(playerUid, users.getUIDFromUsername("$" + uuid));
            assertEquals(playerUid, users.getUIDFromUsername(uuid.toString()));
        }
    }

    @Test
    public void getUIDFromUsername_unknownOrBlank_returnsMinusOne() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "users-unknown.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            assertEquals(-1, users.getUIDFromUsername("Nobody"));
            assertEquals(-1, users.getUIDFromUsername(""));
            assertEquals(-1, users.getUIDFromUsername("   "));
            assertEquals(-1, users.getUIDFromUsername(null));
        }
    }

    @Test
    public void getJoinTimes_knownUidsInOneQueryAndUnknownAbsent() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "users-joins.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            UUID alice = UUID.randomUUID();
            UUID bob = UUID.randomUUID();
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            users.updateUsernameAndIP(alice, "Alice", IP);
            users.updateUsernameAndIP(bob, "Bob", IP);
            plugin.drain();

            int aliceUid = users.getUID("$" + alice, false);
            int bobUid = users.getUID("$" + bob, false);
            Map<Integer, Long> joinTimes = users.getJoinTimes(List.of(aliceUid, bobUid, 999999));

            assertEquals(2, joinTimes.size());
            assertEquals(users.getJoinTime(aliceUid), (long) joinTimes.get(aliceUid));
            assertEquals(users.getJoinTime(bobUid), (long) joinTimes.get(bobUid));
            assertFalse("a uid with no rows must be absent", joinTimes.containsKey(999999));
        }
    }

    @Test
    public void getJoinTimes_emptyInput_returnsEmptyMap() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "users-nojoins.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            assertTrue(plugin.getSqlManager().getUserManager().getJoinTimes(List.of()).isEmpty());
        }
    }

    @Test
    public void nameInOtherCapitals_resolvesToTheStoredPlayer() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "users-case.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            UUID a = UUID.randomUUID();
            users.updateUsernameAndIP(a, "Tester", IP);
            plugin.drain();
            int expected = users.getUID("$" + a, false);
            assertTrue(expected > 0);
            assertEquals(expected, users.getUIDFromUsername("Tester"));
            assertEquals(expected, users.getUIDFromUsername("tester"));
            assertEquals(expected, users.getUIDFromUsername("TESTER"));
            assertEquals(-1, users.getUIDFromUsername("Nobody"));
        }
    }

    @Test
    public void exactSpellingWinsOverOtherCapitals() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "users-exact.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            UUID a = UUID.randomUUID();
            UUID b = UUID.randomUUID();
            users.updateUsernameAndIP(a, "Tester", IP);
            users.updateUsernameAndIP(b, "tester", IP);
            plugin.drain();
            assertEquals(users.getUID("$" + a, false), users.getUIDFromUsername("Tester"));
            assertEquals(users.getUID("$" + b, false), users.getUIDFromUsername("tester"));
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
