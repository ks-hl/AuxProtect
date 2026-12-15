package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the overridden-command path: an /ap or /claiminv message is one command row, built here.
 */
class TestCommandListener {
    private static final UUID PLAYER_UUID = UUID.fromString("00000000-0000-0000-0000-00000000c0de");

    @Test
    void handler_staysHighestPriorityAndIgnoresCancelled() throws Exception {
        Method method = CommandListener.class.getMethod("onCommandPreProcess", PlayerCommandPreprocessEvent.class);
        EventHandler annotation = method.getAnnotation(EventHandler.class);
        assertNotNull(annotation, "onCommandPreProcess must be an event handler");
        assertEquals(org.bukkit.event.EventPriority.HIGHEST, annotation.priority());
        assertTrue(annotation.ignoreCancelled(), "an already cancelled command is not overridden again");
    }

    @Test
    void labelOf_extractsTheFirstWord() {
        assertEquals("ap", CommandListener.labelOf("/ap lookup u:Alice"));
        assertEquals("auxprotect", CommandListener.labelOf("/auxprotect time 2h"));
        assertEquals("claiminv", CommandListener.labelOf("/claiminv give"));
        assertEquals("ap", CommandListener.labelOf("/ap"));
    }

    @Test
    void isOverriddenLabel_auxprotectAndClaiminvAreHandled() {
        assertTrue(CommandListener.isOverriddenLabel("ap"));
        assertTrue(CommandListener.isOverriddenLabel("AP"));
        assertTrue(CommandListener.isOverriddenLabel("auxprotect"));
        assertTrue(CommandListener.isOverriddenLabel("ClaimInv"));
    }

    @Test
    void isOverriddenLabel_otherLabelsAreNotHandled() {
        assertFalse(CommandListener.isOverriddenLabel("lp"));
        assertFalse(CommandListener.isOverriddenLabel("apx"));
        assertFalse(CommandListener.isOverriddenLabel(""), "an empty label is not an AuxProtect command");
        assertFalse(CommandListener.isOverriddenLabel(null));
    }

    @Test
    void handleOverride_ap_lookupLogsOneEntryAndRunsAp() throws Exception {
        Recording recording = new Recording();

        assertTrue(recording.handle("/ap lookup u:Alice"), "an overridden command is cancelled");

        assertEquals(1, recording.entries.size(), "exactly one command row per overridden message");
        DbEntry entry = recording.entries.get(0);
        assertEquals(EntryAction.COMMAND, entry.getAction());
        assertEquals("/ap lookup u:Alice", entry.getTarget(), "the row target is the whole command as typed");
        assertFalse(entry.getState(), "a command is logged once, not as a pair");
        assertEquals("$" + PLAYER_UUID, entry.getUserUUID());
        assertEquals(1, recording.activity, "one activity tick per overridden message");
        assertEquals(List.of(new Call("ap", "lookup", "u:Alice")), recording.apCalls);
        assertTrue(recording.claiminvCalls.isEmpty(), "claiminv must not run for /ap");
    }

    @Test
    void handleOverride_auxprotect_aliasLogsOneEntryAndRunsAp() throws Exception {
        Recording recording = new Recording();

        assertTrue(recording.handle("/auxprotect time 2h"), "an overridden command is cancelled");

        assertEquals(1, recording.entries.size(), "exactly one command row per overridden message");
        assertEquals(EntryAction.COMMAND, recording.entries.get(0).getAction());
        assertEquals("/auxprotect time 2h", recording.entries.get(0).getTarget());
        assertEquals(1, recording.activity);
        assertEquals(List.of(new Call("auxprotect", "time", "2h")), recording.apCalls);
        assertTrue(recording.claiminvCalls.isEmpty());
    }

    @Test
    void handleOverride_claiminvLogsOneEntryAndRunsClaiminv() throws Exception {
        Recording recording = new Recording();

        assertTrue(recording.handle("/claiminv"), "an overridden command is cancelled");

        assertEquals(1, recording.entries.size(), "exactly one command row per overridden message");
        assertEquals(EntryAction.COMMAND, recording.entries.get(0).getAction());
        assertEquals("/claiminv", recording.entries.get(0).getTarget());
        assertEquals(1, recording.activity);
        assertEquals(List.of(new Call("claiminv")), recording.claiminvCalls);
        assertTrue(recording.apCalls.isEmpty(), "ap must not run for /claiminv");
    }

    @Test
    void handleOverride_otherCommands_areIgnored() {
        Recording recording = new Recording();

        assertFalse(recording.handle("/lp user Alice"), "a foreign command is not cancelled");
        assertFalse(recording.handle("/apx"), "a label that only starts with ap is not overridden");

        assertTrue(recording.entries.isEmpty(), "no row is written for a command this listener does not run");
        assertEquals(0, recording.activity, "no activity is recorded for a foreign command");
        assertTrue(recording.apCalls.isEmpty());
        assertTrue(recording.claiminvCalls.isEmpty());
    }

    /**
     * Records what the extracted override path logs, counts and runs.
     */
    private static final class Recording {
        private final List<DbEntry> entries = new ArrayList<>();
        private final List<Call> apCalls = new ArrayList<>();
        private final List<Call> claiminvCalls = new ArrayList<>();
        private int activity;

        private boolean handle(String message) {
            Player player = player();
            return CommandListener.handleOverride(player, message, java.util.List.of(), entries::add, () -> activity++,
                    (p, label, args) -> apCalls.add(new Call(label, args)),
                    (p, label, args) -> claiminvCalls.add(new Call(label, args)));
        }
    }

    /**
     * One recorded command run: the label and the arguments after it.
     */
    private static final class Call {
        private final String label;
        private final String[] args;

        private Call(String label, String... args) {
            this.label = label;
            this.args = args;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Call call)) return false;
            return label.equals(call.label) && java.util.Arrays.equals(args, call.args);
        }

        @Override
        public int hashCode() {
            return label.hashCode() * 31 + java.util.Arrays.hashCode(args);
        }

        @Override
        public String toString() {
            return label + java.util.Arrays.toString(args);
        }
    }

    private static Player player() {
        World world = (World) Proxy.newProxyInstance(World.class.getClassLoader(),
                new Class<?>[]{World.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> "minecraft:overworld";
                    case "toString" -> "minecraft:overworld";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
        Location location = new Location(world, 10, 64, -5);
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[]{Player.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> "Tester";
                    case "getUniqueId" -> PLAYER_UUID;
                    case "getLocation" -> location;
                    case "isOnline" -> true;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "Tester";
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }
}
