package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.util.UUID;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * An unclaimed recovered inventory must never be replaced by a second recovery.
 */
public class TestPendingInventory {

    private static final byte[] FIRST = {1, 2, 3};
    private static final byte[] SECOND = {4, 5};

    @Test
    public void addPendingInventory_secondWhileUnclaimed_isRefusedAndFirstKept() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            int uid = users.getUID("$" + UUID.randomUUID(), true);

            assertTrue(users.addPendingInventory(uid, FIRST));
            assertFalse(users.addPendingInventory(uid, SECOND));
            assertArrayEquals(FIRST, users.getPendingInventory(uid));
            assertArrayEquals(FIRST, users.takePendingInventory(uid));
            assertTrue("a claimed inventory frees the slot", users.addPendingInventory(uid, SECOND));
            assertArrayEquals(SECOND, users.getPendingInventory(uid));
        }
    }

    @Test
    public void addPendingInventory_invalidUidOrNullBlob_throws() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            SQLUserManager users = plugin.getSqlManager().getUserManager();
            int uid = users.getUID("$" + UUID.randomUUID(), true);

            assertThrows(IllegalArgumentException.class, () -> users.addPendingInventory(0, FIRST));
            assertThrows(IllegalArgumentException.class, () -> users.addPendingInventory(uid, null));
        }
    }
}
