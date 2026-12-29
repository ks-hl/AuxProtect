package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

/**
 * The per-player settings table: one value per (uid, name), null meaning not set.
 */
public class TestUserSettings {
    private static final String NAME = SQLUserManager.SETTING_UPDATE_DISMISSED;

    private static int newUid(SQLUserManager users) throws Exception {
        return users.getUID("$" + UUID.randomUUID(), true);
    }

    @Test
    public void getSetting_neverSet_returnsNull() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            assertNull(users.getSetting(newUid(users), NAME));
        }
    }

    @Test
    public void setSetting_thenGet_returnsValue() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            int uid = newUid(users);
            users.setSetting(uid, NAME, "2.1");
            assertEquals("2.1", users.getSetting(uid, NAME));
        }
    }

    @Test
    public void setSetting_twice_overwrites() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            int uid = newUid(users);
            users.setSetting(uid, NAME, "2.1");
            users.setSetting(uid, NAME, "2.2");
            assertEquals("2.2", users.getSetting(uid, NAME));
            users.setSetting(uid, NAME, "2.2");
            assertEquals("setting the same value again keeps it", "2.2", users.getSetting(uid, NAME));
        }
    }

    @Test
    public void setSetting_null_deletesAndCanBeSetAgain() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            int uid = newUid(users);
            users.setSetting(uid, NAME, "2.1");
            users.setSetting(uid, NAME, null);
            assertNull(users.getSetting(uid, NAME));
            users.setSetting(uid, NAME, null);
            assertNull("deleting a missing setting is harmless", users.getSetting(uid, NAME));
            users.setSetting(uid, NAME, "2.3");
            assertEquals("2.3", users.getSetting(uid, NAME));
        }
    }

    @Test
    public void setSetting_twoPlayersAndTwoNames_areIndependent() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            int first = newUid(users);
            int second = newUid(users);
            users.setSetting(first, NAME, "2.1");
            users.setSetting(second, NAME, "2.2");
            users.setSetting(first, "other", "x");

            assertEquals("2.1", users.getSetting(first, NAME));
            assertEquals("2.2", users.getSetting(second, NAME));
            assertEquals("x", users.getSetting(first, "other"));
            assertNull(users.getSetting(second, "other"));

            users.setSetting(first, NAME, null);
            assertNull(users.getSetting(first, NAME));
            assertEquals("2.2", users.getSetting(second, NAME));
            assertEquals("x", users.getSetting(first, "other"));
        }
    }

    @Test
    public void setSetting_boundaryLengths_areAccepted() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            int uid = newUid(users);
            String name = "n".repeat(64);
            String value = "v".repeat(255);
            users.setSetting(uid, name, value);
            assertEquals(value, users.getSetting(uid, name));
            users.setSetting(uid, NAME, "");
            assertEquals("an empty value is stored, not deleted", "", users.getSetting(uid, NAME));
        }
    }

    @Test
    public void settings_invalidArguments_throw() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            int uid = newUid(users);
            String longName = "n".repeat(65);
            String longValue = "v".repeat(256);

            assertThrows(IllegalArgumentException.class, () -> users.getSetting(0, NAME));
            assertThrows(IllegalArgumentException.class, () -> users.getSetting(-1, NAME));
            assertThrows(IllegalArgumentException.class, () -> users.getSetting(uid, null));
            assertThrows(IllegalArgumentException.class, () -> users.getSetting(uid, " "));
            assertThrows(IllegalArgumentException.class, () -> users.getSetting(uid, longName));
            assertThrows(IllegalArgumentException.class, () -> users.setSetting(0, NAME, "2.1"));
            assertThrows(IllegalArgumentException.class, () -> users.setSetting(uid, null, "2.1"));
            assertThrows(IllegalArgumentException.class, () -> users.setSetting(uid, "", "2.1"));
            assertThrows(IllegalArgumentException.class, () -> users.setSetting(uid, longName, "2.1"));
            assertThrows(IllegalArgumentException.class, () -> users.setSetting(uid, NAME, longValue));
            assertNull("a refused write stores nothing", users.getSetting(uid, NAME));
        }
    }
}
