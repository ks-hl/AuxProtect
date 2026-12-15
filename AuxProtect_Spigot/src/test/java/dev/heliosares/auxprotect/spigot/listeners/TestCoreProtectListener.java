package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the rollback rows emitted for CoreProtect commands from a player and the console.
 */
public class TestCoreProtectListener {
    private static final UUID PLAYER_UUID = UUID.fromString("00000000-0000-0000-0000-00000000c0de");
    private static final UUID HELIOSARES_UUID = UUID.fromString("00000000-0000-0000-0000-00000000a11c");
    private static final Set<String> BOTH_PERMISSIONS = Set.of("coreprotect.rollback", "coreprotect.restore");
    private static final String PLAYER_KEY = "$" + PLAYER_UUID;

    private final List<DbEntry> entries = new ArrayList<>();
    private CoreProtectCommandParser.Memory memory;

    @BeforeEach
    public void setUp() {
        memory = new CoreProtectCommandParser.Memory();
        entries.clear();
    }

    private void run(String command, String userLabel, String senderKey, Location location, Set<String> permissions) {
        CoreProtectListener.handle(command, userLabel, senderKey, location, permissions::contains, memory,
                entries::add, resolver());
    }

    private static CoreProtectListener.NameResolver resolver() {
        Map<String, String> labels = Map.of("Heliosares", "$" + HELIOSARES_UUID);
        return (name, callback) -> callback.accept(labels.get(name));
    }

    @Test
    public void handlers_monitorBothCommandEventsAndIgnoreCancelled() throws Exception {
        Method player = CoreProtectListener.class.getMethod("onPlayerCommand", PlayerCommandPreprocessEvent.class);
        Method server = CoreProtectListener.class.getMethod("onServerCommand", ServerCommandEvent.class);
        for (Method method : List.of(player, server)) {
            EventHandler annotation = method.getAnnotation(EventHandler.class);
            assertNotNull(annotation, method.getName() + " must be an event handler");
            assertEquals(EventPriority.MONITOR, annotation.priority());
            assertTrue(annotation.ignoreCancelled());
        }
    }

    @Test
    public void quitHandler_monitorsQuits() throws Exception {
        Method quit = CoreProtectListener.class.getMethod("onQuit", PlayerQuitEvent.class);
        EventHandler annotation = quit.getAnnotation(EventHandler.class);
        assertNotNull(annotation, "onQuit must be an event handler");
        assertEquals(EventPriority.MONITOR, annotation.priority());
    }

    @Test
    public void handle_playerRollbackWithTwoUsers_logsOneRowPerUser() throws Exception {
        run("/co rollback u:Heliosares,Omlio t:1h r:10", PLAYER_KEY, PLAYER_KEY, location(), BOTH_PERMISSIONS);

        assertEquals(2, entries.size(), "one row per named user");
        DbEntry resolved = entries.get(0);
        assertEquals(EntryAction.ROLLBACK, resolved.getAction());
        assertEquals(PLAYER_KEY, resolved.getUserUUID());
        assertEquals("$" + HELIOSARES_UUID, resolved.getTargetUUID());
        assertEquals("u:Heliosares,Omlio t:1h r:10", resolved.getData());
        assertNotNull(resolved.getWorld());

        DbEntry unresolved = entries.get(1);
        assertEquals("Omlio", unresolved.getTargetUUID(), "an unknown name is logged as typed");
        assertEquals(PLAYER_KEY, unresolved.getUserUUID());
    }

    @Test
    public void handle_playerWithoutCoreProtectPermission_logsNothing() {
        run("/co rollback u:Heliosares t:1h r:10", PLAYER_KEY, PLAYER_KEY, location(), Set.of());

        assertTrue(entries.isEmpty());
    }

    @Test
    public void handle_consoleRestore_logsOneRowTargetingEveryone() throws Exception {
        run("co restore t:2h r:5", "#console", "#console", null, BOTH_PERMISSIONS);

        assertEquals(1, entries.size());
        DbEntry entry = entries.get(0);
        assertEquals(EntryAction.RESTORE, entry.getAction());
        assertEquals("#console", entry.getUserUUID());
        assertEquals("#everyone", entry.getTargetUUID());
        assertEquals("t:2h r:5", entry.getData());
        assertNull(entry.getWorld(), "the console has no location");
    }

    @Test
    public void handle_previewThenApplyThenUndo_logsOnlyTheAppliedRollbackAndTheUndo() throws Exception {
        run("/co rollback u:Heliosares t:1h #preview", PLAYER_KEY, PLAYER_KEY, location(), BOTH_PERMISSIONS);
        assertTrue(entries.isEmpty(), "a preview is not logged");

        run("/co apply", PLAYER_KEY, PLAYER_KEY, location(), BOTH_PERMISSIONS);
        assertEquals(1, entries.size());
        assertEquals(EntryAction.ROLLBACK, entries.get(0).getAction());
        assertTrue(entries.get(0).getData().endsWith(" (applied preview)"));
        assertEquals("$" + HELIOSARES_UUID, entries.get(0).getTargetUUID());

        run("/co undo", PLAYER_KEY, PLAYER_KEY, location(), BOTH_PERMISSIONS);
        assertEquals(2, entries.size());
        assertEquals(EntryAction.RESTORE, entries.get(1).getAction());
        assertEquals("undo", entries.get(1).getData());
        assertEquals("$" + HELIOSARES_UUID, entries.get(1).getTargetUUID());
    }

    @Test
    public void handle_playerAndConsoleMemory_areSeparatePerSender() {
        run("/co rollback u:Heliosares t:1h #preview", PLAYER_KEY, PLAYER_KEY, location(), BOTH_PERMISSIONS);
        run("/co apply", "#console", "#console", null, BOTH_PERMISSIONS);

        assertEquals(1, entries.size(), "the console has no preview of its own");
        assertEquals("apply (preview unknown)", entries.get(0).getData());
    }

    private static Location location() {
        World world = (World) Proxy.newProxyInstance(World.class.getClassLoader(),
                new Class<?>[]{World.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> "minecraft:overworld";
                    case "toString" -> "minecraft:overworld";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
        return new Location(world, 10, 64, -5);
    }
}
