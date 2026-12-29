package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.adapters.message.GenericBuilder;
import dev.heliosares.auxprotect.adapters.message.GenericTextColor;
import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.Table;
import dev.heliosares.auxprotect.exceptions.ParseException;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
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
    public void appendTarget_hiddenSessionIp_startsWithTheColourCodeNotASpace() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            DbEntry entry = new DbEntry("#console", EntryAction.SESSION, false, "1.2.3.4", "note");
            GenericBuilder message = new GenericBuilder(plugin);
            entry.appendTarget(message, plugin, sender(Set.of(ACTION_NODE)));

            String text = firstComponentText(message);
            assertTrue("the result line already supplies the space: " + text,
                    text.startsWith(String.valueOf(GenericTextColor.COLOR_CHAR)));
            assertFalse("a redacted target must not start with a space: " + text, text.startsWith(" "));
        }
    }

    @Test
    public void appendData_hiddenSessionIp_keepsTheLeadingSpace() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            DbEntry entry = new DbEntry("#console", EntryAction.SESSION, false, "1.2.3.4", "note");
            GenericBuilder message = new GenericBuilder(plugin);
            entry.appendData(message, plugin, sender(Set.of(ACTION_NODE)));

            String text = firstComponentText(message);
            assertTrue("data has nothing before it, so the marker supplies the space: " + text,
                    text.startsWith(" " + GenericTextColor.COLOR_CHAR));
        }
    }

    /**
     * The text of the first component appended to {@code builder}.
     */
    private static String firstComponentText(GenericBuilder builder) throws Exception {
        Field lines = GenericBuilder.class.getDeclaredField("lines");
        lines.setAccessible(true);
        List<?> line = (List<?>) ((List<?>) lines.get(builder)).get(0);
        Object component = line.get(0);
        Field text = component.getClass().getDeclaredField("text");
        text.setAccessible(true);
        return (String) text.get(component);
    }

    @Test
    public void lookupActionPermission_requiresAdminNotJustTheActionNode() {
        SenderAdapter<?, ?> actionOnly = sender(Set.of("auxprotect.lookup.action.*"));
        assertFalse("the lookup log is readable only with auxprotect.admin",
                EntryAction.LOOKUP.hasPermission(actionOnly));
        assertTrue(EntryAction.LOOKUP.hasPermission(sender(Set.of("auxprotect.admin"))));
    }

    @Test
    public void otherActionPermission_stillUsesTheActionNode() {
        SenderAdapter<?, ?> sender = sender(Set.of("auxprotect.lookup.action.session"));
        assertTrue(EntryAction.SESSION.hasPermission(sender));
        assertFalse(EntryAction.SESSION.hasPermission(sender(Set.of("auxprotect.admin"))));
    }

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

    @Test
    public void parse_ipLookingTargetsWithoutNode_throwNamingSessionIpNode() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "1.2.3.4");
            registerValue(plugin, "1.2.5.6");
            registerValue(plugin, "10.0.0.1");
            registerValue(plugin, "2001:db8::1");
            registerValue(plugin, "*");
            SenderAdapter<?, ?> sender = sender(mainActionNodes());
            for (String target : List.of("1.2.3.4", "1.2.*", "!10.0.0.1", "2001:db8::1", "*")) {
                ParseException e = assertThrows(ParseException.class,
                        () -> Parameters.parse(sender, new String[]{"ap", "target:" + target}));
                assertTrue("must name the missing node: " + e.getMessage(),
                        e.getMessage().contains(IP_NODE));
            }
        }
    }

    @Test
    public void parse_userTargetWithoutNode_filtersSessionRows() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "Heliosares");
            SenderAdapter<?, ?> sender = sender(withAdmin(mainActionNodes()));
            Parameters parameters = Parameters.parse(sender, new String[]{"ap", "db:AUXPROTECT_MAIN", "target:Heliosares"});
            assertFalse(parameters.getTargets().isEmpty());
            String sql = parameters.toSQL(plugin)[0];
            assertTrue("session rows must be excluded: " + sql,
                    sql.contains("action_id NOT IN (" + EntryAction.SESSION.id + "," + EntryAction.SESSION.idPos + ")"));
        }
    }

    @Test
    public void parse_ipTargetWithNode_doesNotFilterSessionRows() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "1.2.3.4");
            SenderAdapter<?, ?> sender = sender(withAdmin(mainActionNodesWithIp()));
            Parameters parameters = Parameters.parse(sender, new String[]{"ap", "db:AUXPROTECT_MAIN", "target:1.2.3.4"});
            assertFalse(parameters.toSQL(plugin)[0].contains("NOT IN"));
        }
    }

    @Test
    public void parse_combineSessionUserWithoutIpNode_throwsActionNone() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "Heliosares");
            ParseException e = assertThrows(ParseException.class, () -> Parameters.parse(sender(mainActionNodes()),
                    new String[]{"ap", "a:session", "user:Heliosares", "#combine-user-target"}));
            assertEquals(Language.L.COMMAND__LOOKUP__ACTION_NONE, e.getLang());
            Parameters withNode = Parameters.parse(sender(mainActionNodesWithIp()),
                    new String[]{"ap", "a:session", "user:Heliosares", "#combine-user-target"});
            assertFalse(withNode.isExcludeSessionRows());
            assertFalse(withNode.toSQL(plugin)[0].contains("NOT IN"));
        }
    }

    @Test
    public void parse_combineIpUserWithoutIpNode_throwsNamingSessionIpNode() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "1.2.3.4");
            for (String[] args : List.of(
                    new String[]{"ap", "user:1.2.3.4", "#combine-user-target"},
                    new String[]{"ap", "user:1.2.3.4", "a:session", "#combine-user-target"})) {
                ParseException e = assertThrows(ParseException.class,
                        () -> Parameters.parse(sender(mainActionNodes()), args));
                assertTrue("must name the missing node: " + e.getMessage(),
                        e.getMessage().contains(IP_NODE));
            }
        }
    }

    @Test
    public void parse_combineUserWithoutIpNode_filtersSessionRows() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "Heliosares");
            Parameters parameters = Parameters.parse(sender(mainActionNodes()),
                    new String[]{"ap", "user:Heliosares", "#combine-user-target"});
            assertTrue(parameters.isExcludeSessionRows());
            String sql = parameters.toSQL(plugin)[0];
            assertTrue("session rows must be excluded: " + sql,
                    sql.contains("action_id NOT IN (" + EntryAction.SESSION.id + "," + EntryAction.SESSION.idPos + ")"));
        }
    }

    @Test
    public void parse_combineIpUserWithIpNode_parses() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            String uid = registerValue(plugin, "1.2.3.4");
            Parameters parameters = Parameters.parse(sender(mainActionNodesWithIp()),
                    new String[]{"ap", "user:1.2.3.4", "#combine-user-target"});
            assertTrue(parameters.getTargets().contains(uid));
            assertFalse(parameters.isExcludeSessionRows());
        }
    }

    @Test
    public void parse_dataWithoutIpNode_filtersSessionRows() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            Parameters parameters = Parameters.parse(sender(mainActionNodes()),
                    new String[]{"ap", "data:hello"});
            assertTrue(parameters.isExcludeSessionRows());
            assertTrue(parameters.toSQL(plugin)[0].contains(
                    "action_id NOT IN (" + EntryAction.SESSION.id + "," + EntryAction.SESSION.idPos + ")"));

            Parameters admin = Parameters.parse(sender(withAdmin(mainActionNodes())),
                    new String[]{"ap", "db:AUXPROTECT_MAIN", "data:hello"});
            assertTrue(admin.isExcludeSessionRows());
            assertTrue(admin.toSQL(plugin)[0].contains(
                    "action_id NOT IN (" + EntryAction.SESSION.id + "," + EntryAction.SESSION.idPos + ")"));
        }
    }

    @Test
    public void parse_dataWithIpNode_doesNotFilterSessionRows() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            Parameters parameters = Parameters.parse(sender(mainActionNodesWithIp()),
                    new String[]{"ap", "data:hello"});
            assertFalse(parameters.isExcludeSessionRows());
            assertFalse(parameters.toSQL(plugin)[0].contains("NOT IN"));

            Parameters admin = Parameters.parse(sender(withAdmin(mainActionNodesWithIp())),
                    new String[]{"ap", "db:AUXPROTECT_MAIN", "data:hello"});
            assertFalse(admin.isExcludeSessionRows());
            assertFalse(admin.toSQL(plugin)[0].contains("NOT IN"));
        }
    }

    @Test
    public void parse_sessionWithUserTargetWithoutNode_stillThrows() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "Heliosares");
            SenderAdapter<?, ?> sender = sender(Set.of(ACTION_NODE));
            assertThrows(ParseException.class,
                    () -> Parameters.parse(sender, new String[]{"ap", "a:session", "target:Heliosares"}));
        }
    }

    @Test
    public void parse_targetWithoutActionOrDb_defaultsToMainTable() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "Heliosares");
            Parameters parameters = Parameters.parse(sender(mainActionNodes()),
                    new String[]{"ap", "target:Heliosares"});
            assertEquals(Table.AUXPROTECT_MAIN, parameters.getTable());
            assertFalse(parameters.getTargets().isEmpty());
        }
    }

    @Test
    public void parse_dataWithoutActionOrDb_defaultsToMainTable() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            Parameters parameters = Parameters.parse(sender(mainActionNodes()),
                    new String[]{"ap", "data:hello"});
            assertEquals(Table.AUXPROTECT_MAIN, parameters.getTable());
            assertFalse(parameters.getDatas().isEmpty());
        }
    }

    @Test
    public void parse_noActionMissingOneNode_filtersThatActionsIds() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "Heliosares");
            EntryAction affected = null;
            for (EntryAction candidate : EntryAction.values()) {
                if (candidate.getTable() == Table.AUXPROTECT_MAIN && candidate.id != candidate.idPos) {
                    affected = candidate;
                    break;
                }
            }
            assertNotNull(affected);
            Set<String> permissions = mainActionNodes();
            permissions.remove("auxprotect.lookup.action." + affected.toString().toLowerCase());
            Parameters parameters = Parameters.parse(sender(permissions),
                    new String[]{"ap", "user:Heliosares"});
            String sql = parameters.toSQL(plugin)[0];
            assertTrue("the missing node's action ids must be excluded: " + sql,
                    sql.contains("action_id NOT IN (" + affected.id + "," + affected.idPos + ")"));
        }
    }

    @Test
    public void parse_playtimeFlagWithoutSessionNode_clearsActionExclusions() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "Heliosares");
            Set<String> permissions = mainActionNodes();
            permissions.remove("auxprotect.lookup.action." + EntryAction.SESSION.toString().toLowerCase());
            permissions.add(APPermission.LOOKUP_PLAYTIME.node);
            SenderAdapter<?, ?> sender = sender(permissions);
            Parameters parameters = Parameters.parse(sender, new String[]{"ap", "user:Heliosares", "#playtime"});
            String sql = parameters.toSQL(plugin)[0];
            assertFalse("#playtime replaces the actions, so the exclusions must go: " + sql, sql.contains("NOT IN"));
            String plain = Parameters.parse(sender, new String[]{"ap", "user:Heliosares"}).toSQL(plugin)[0];
            assertTrue("without the flag the session exclusion still applies: " + plain, plain.contains("NOT IN"));
        }
    }

    @Test
    public void parse_noActionWithEveryNode_filtersNothing() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "Heliosares");
            Parameters parameters = Parameters.parse(sender(mainActionNodes()),
                    new String[]{"ap", "user:Heliosares"});
            assertFalse(parameters.toSQL(plugin)[0].contains("NOT IN"));
        }
    }

    @Test
    public void parse_noActionWithoutAnyNode_throwsActionNone() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "Heliosares");
            SenderAdapter<?, ?> sender = sender(Set.of("auxprotect.lookup"));
            ParseException e = assertThrows(ParseException.class,
                    () -> Parameters.parse(sender, new String[]{"ap", "user:Heliosares"}));
            assertEquals(Language.L.COMMAND__LOOKUP__ACTION_NONE, e.getLang());
        }
    }

    @Test
    public void looksLikeIp_recognisesAddressesAndPatterns() {
        assertFalse(Parameters.looksLikeIp("diamond_ore"));
        assertTrue(Parameters.looksLikeIp("1.2"));
        assertFalse(Parameters.looksLikeIp("12"));
        assertFalse(Parameters.looksLikeIp("abc:def"));
        assertTrue(Parameters.looksLikeIp("fe80::1"));
        assertTrue(Parameters.looksLikeIp("!10.0.0.1"));
        assertTrue(Parameters.looksLikeIp("*"));
    }

    private static Set<String> withAdmin(Set<String> permissions) {
        Set<String> out = new HashSet<>(permissions);
        out.add("auxprotect.admin");
        return out;
    }

    private static Set<String> mainActionNodes() {
        return mainActionNodes(false);
    }

    private static Set<String> mainActionNodesWithIp() {
        return mainActionNodes(true);
    }

    private static Set<String> mainActionNodes(boolean ip) {
        Set<String> permissions = new HashSet<>();
        for (EntryAction action : EntryAction.values()) {
            if (action.getTable() == Table.AUXPROTECT_MAIN) {
                permissions.add("auxprotect.lookup.action." + action.toString().toLowerCase());
            }
        }
        if (ip) {
            permissions.add(IP_NODE);
        }
        return permissions;
    }

    /**
     * Registers a value in the uid table, as logging a session IP does, and returns its uid.
     */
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
            if (permissions.contains(node)) return true;
            for (String permission : permissions) {
                if (permission.endsWith("*")
                        && node.startsWith(permission.substring(0, permission.length() - 1))) {
                    return true;
                }
            }
            return false;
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

    @Test
    public void parse_ipv6TargetOrCombinedUserWithoutIpNode_throwsNamingSessionIpNode() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "2001:db8::1");
            for (String[] args : List.of(
                    new String[]{"ap", "target:2001:db8::1"},
                    new String[]{"ap", "u:2001:db8::1", "#combine-user-target"},
                    new String[]{"ap", "target:Heliosares,2001:db8::1"})) {
                ParseException e = assertThrows(ParseException.class,
                        () -> Parameters.parse(sender(mainActionNodes()), args));
                assertTrue(e.getMessage(), e.getMessage().contains(IP_NODE));
            }
        }
    }

    @Test
    public void parse_valuesWithColonsWithoutIpNode_filterSessionRows() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            registerValue(plugin, "minecraft:give");
            assertTrue(Parameters.parse(sender(mainActionNodes()), new String[]{"ap", "target:minecraft:give"}).isExcludeSessionRows());
            assertTrue(Parameters.parse(sender(mainActionNodes()), new String[]{"ap", "data:2001:db8::1"}).isExcludeSessionRows());
        }
    }
}
