package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.spigot.APPlayerSpigot;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TestPlayerAppearanceActions {

    private static final UUID PLAYER_UUID = UUID.fromString("00000000-0000-0000-0000-00000000abcd");

    @Test
    void swingData_mainAndOffHand_mapToTheirHands() {
        assertEquals("main", APPlayerSpigot.swingData(PlayerAnimationType.ARM_SWING));
        assertEquals("off", APPlayerSpigot.swingData(PlayerAnimationType.OFF_ARM_SWING));
    }

    @Test
    void swingEntry_player_reportsUuidLabelLocationAndEmptyTarget() throws Exception {
        DbEntry main = PlayerListener.swingEntry(player(), PlayerAnimationType.ARM_SWING);

        assertNotNull(main);
        assertEquals(EntryAction.SWING, main.getAction());
        assertEquals("$" + PLAYER_UUID, main.getUserUUID());
        assertFalse(main.getState(), "swings are single state");
        assertEquals("", main.getTargetUUID());
        assertEquals("main", main.getData());
        assertEquals("minecraft:overworld", main.getWorld());
        assertEquals(10, main.getX());
        assertEquals(64, main.getY());
        assertEquals(-5, main.getZ());

        DbEntry off = PlayerListener.swingEntry(player(), PlayerAnimationType.OFF_ARM_SWING);
        assertNotNull(off);
        assertEquals("off", off.getData());
    }

    @Test
    void hotbarSeedData_everyValidSlot_isOneAsciiDigit() {
        for (int slot = 0; slot <= 8; slot++) {
            String data = APPlayerSpigot.hotbarSlotData(slot);
            assertEquals(1, data.length(), "slot data is exactly one character");
            assertEquals('0' + slot, data.charAt(0), "the stored slot is zero-based");
        }
    }

    @Test
    void hotbarSeedData_invalidSlots_areNull() {
        assertNull(APPlayerSpigot.hotbarSlotData(-1));
        assertNull(APPlayerSpigot.hotbarSlotData(9));
        assertNull(APPlayerSpigot.hotbarSlotData(Integer.MIN_VALUE));
    }

    @Test
    void hotbarSwitchData_changedValidSlot_returnsNewSlot() {
        assertEquals("0", APPlayerSpigot.hotbarSwitchData(5, 0));
        assertEquals("8", APPlayerSpigot.hotbarSwitchData(0, 8));
    }

    @Test
    void hotbarSwitchData_unchangedOrInvalidSlot_isNull() {
        assertNull(APPlayerSpigot.hotbarSwitchData(3, 3));
        assertNull(APPlayerSpigot.hotbarSwitchData(8, 9));
        assertNull(APPlayerSpigot.hotbarSwitchData(0, -1));
    }

    @Test
    void hotbarEntry_player_reportsUuidLabelLocationAndSelectedSlot() throws Exception {
        DbEntry entry = APPlayerSpigot.hotbarEntry(player(), APPlayerSpigot.hotbarSlotData(4));

        assertEquals(EntryAction.HOTBAR, entry.getAction());
        assertEquals("$" + PLAYER_UUID, entry.getUserUUID());
        assertFalse(entry.getState(), "hotbar selections are single state");
        assertEquals("", entry.getTargetUUID());
        assertEquals("4", entry.getData());
        assertEquals("minecraft:overworld", entry.getWorld());
    }

    @Test
    void handlers_monitorCancelledEventsAndIgnoreCancelled() throws Exception {
        assertMonitorIgnoreCancelled("onPlayerAnimation", PlayerAnimationEvent.class);
        assertMonitorIgnoreCancelled("onPlayerItemHeld", PlayerItemHeldEvent.class);
    }

    private static void assertMonitorIgnoreCancelled(String name, Class<?> event) throws Exception {
        Method method = PlayerListener.class.getMethod(name, event);
        EventHandler annotation = method.getAnnotation(EventHandler.class);
        assertNotNull(annotation, name + " must be an event handler");
        assertEquals(EventPriority.MONITOR, annotation.priority());
        assertTrue(annotation.ignoreCancelled(), name + " must not record cancelled events");
    }

    private static Player player() {
        World world = (World) Proxy.newProxyInstance(World.class.getClassLoader(),
                new Class<?>[]{World.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getName":
                            return "minecraft:overworld";
                        case "toString":
                            return "minecraft:overworld";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
        Location location = new Location(world, 10.5, 64.0, -4.5);
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[]{Player.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getUniqueId":
                            return PLAYER_UUID;
                        case "getName":
                            return "Alice";
                        case "getLocation":
                            return location.clone();
                        case "toString":
                            return "Alice";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        default:
                            return defaultValue(method.getReturnType());
                    }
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
