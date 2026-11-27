package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.exceptions.ParseException;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Covers the session IP permissions: the target column holds the client IP, so it must be
 * hidden and unusable as a lookup target without auxprotect.lookup.action.session.ip.
 */
public class TestSessionIpRedaction {
    private static final String IP_NODE = "auxprotect.lookup.action.session.ip";
    private static final String ACTION_NODE = "auxprotect.lookup.action.session";

    @Test
    public void hidesSessionIp_sessionWithoutIpNode_returnsTrue() {
        assertTrue(DbEntry.hidesSessionIp(EntryAction.SESSION, sender(Set.of(ACTION_NODE))));
    }

    @Test
    public void hidesSessionIp_sessionWithIpNode_returnsFalse() {
        assertFalse(DbEntry.hidesSessionIp(EntryAction.SESSION, sender(Set.of(ACTION_NODE, IP_NODE))));
    }

    @Test
    public void hidesSessionIp_otherAction_returnsFalse() {
        assertFalse(DbEntry.hidesSessionIp(EntryAction.KILL, sender(Set.of(ACTION_NODE))));
    }

    @Test
    public void hidesSessionIp_nullSender_returnsFalse() {
        assertFalse(DbEntry.hidesSessionIp(EntryAction.SESSION, null));
    }

    @Test
    public void parse_sessionIpTargetWithoutNode_throws() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "1.2.3.4");
            SenderAdapter<?, ?> sender = sender(Set.of(ACTION_NODE));
            assertThrows(ParseException.class, () -> Parameters.parse(sender, new String[]{"ap", "a:session", "target:1.2.3.4"}));
        }
    }

    @Test
    public void parse_sessionIpTargetWithNode_keepsTarget() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            String uid = registerValue(plugin, "1.2.3.4");
            SenderAdapter<?, ?> sender = sender(Set.of(ACTION_NODE, IP_NODE));
            Parameters parameters = Parameters.parse(sender, new String[]{"ap", "a:session", "target:1.2.3.4"});
            assertTrue(parameters.getTargets().contains(uid));
        }
    }

    @Test
    public void parse_sessionUserWithoutTargetOrData_parsesWithoutNode() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "Alice");
            SenderAdapter<?, ?> sender = sender(Set.of(ACTION_NODE));
            Parameters parameters = Parameters.parse(sender, new String[]{"ap", "a:session", "user:Alice"});
            assertTrue(parameters.getUsers().contains("Alice"));
            assertTrue(parameters.getTargets().isEmpty());
            assertTrue(parameters.getDatas().isEmpty());
        }
    }

    /** Registers a value in the uid table, as logging a session IP does, and returns its uid. */
    private static String registerValue(TestPlugin plugin, String value) throws Exception {
        int uid = plugin.getSqlManager().getUserManager().getUID(value, true);
        assertTrue("value must be registered with a positive uid", uid > 0);
        return Integer.toString(uid);
    }

    private static SenderAdapter<?, ?> sender(Set<String> permissions) {
        return new PermissionSender(permissions);
    }

    private static final class PermissionSender extends SenderAdapter<Object, IAuxProtect> {
        private final Set<String> permissions;

        private PermissionSender(Set<String> permissions) {
            super(null, null);
            this.permissions = permissions;
        }

        @Override
        public String getName() {
            return "Tester";
        }

        @Override
        public UUID getUniqueId() {
            return UUID.fromString("00000000-0000-0000-0000-000000000001");
        }

        @Override
        public boolean hasPermission(String node) {
            return permissions.contains(node);
        }

        @Override
        public void executeCommand(String command) {
        }

        @Override
        public boolean isConsole() {
            return false;
        }

        @Override
        protected void sendMessageRaw_(String message) {
        }
    }
}
