package dev.heliosares.auxprotect.spigot.scheduler;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the Folia detection that selects the scheduler implementation.
 */
class TestTaskSchedulers {

    @Test
    void isFoliaServer_onSpigotTestJvm_returnsFalse() {
        assertFalse(TaskSchedulers.isFoliaServer());
    }

    @Test
    void create_withoutFoliaServer_returnsBukkitScheduler() {
        TaskScheduler scheduler = TaskSchedulers.create(null);

        assertInstanceOf(BukkitTaskScheduler.class, scheduler);
        assertFalse(scheduler.isFolia());
    }

    @Test
    void isSchedulable_onlinePlayerWithInvalidEntity_isTrue() {
        assertTrue(BukkitTaskScheduler.isSchedulable(player(true, false)));
    }

    @Test
    void isSchedulable_offlinePlayerWithValidEntity_isFalse() {
        assertFalse(BukkitTaskScheduler.isSchedulable(player(false, true)));
    }

    @Test
    void isSchedulable_validNonPlayerEntity_isTrue() {
        assertTrue(BukkitTaskScheduler.isSchedulable(item(true)));
    }

    @Test
    void isSchedulable_invalidNonPlayerEntity_isFalse() {
        assertFalse(BukkitTaskScheduler.isSchedulable(item(false)));
    }

    @Test
    void isSchedulable_nullEntity_isFalse() {
        assertFalse(BukkitTaskScheduler.isSchedulable(null));
    }

    @Test
    void guard_onlinePlayer_runsTaskNotRetired() {
        AtomicInteger run = new AtomicInteger();
        AtomicInteger retired = new AtomicInteger();

        BukkitTaskScheduler.guard(player(true, false), run::incrementAndGet, retired::incrementAndGet).run();

        assertEquals(1, run.get(), "task must run for an online player");
        assertEquals(0, retired.get(), "retired callback must not run for an online player");
    }

    @Test
    void guard_offlinePlayer_runsRetiredNotTask() {
        AtomicInteger run = new AtomicInteger();
        AtomicInteger retired = new AtomicInteger();

        BukkitTaskScheduler.guard(player(false, true), run::incrementAndGet, retired::incrementAndGet).run();

        assertEquals(0, run.get(), "task must not run for an offline player");
        assertEquals(1, retired.get(), "retired callback must run for an offline player");
    }

    @Test
    void guard_offlinePlayerWithoutRetired_runsNothing() {
        AtomicInteger run = new AtomicInteger();

        BukkitTaskScheduler.guard(player(false, true), run::incrementAndGet, null).run();

        assertEquals(0, run.get(), "task must not run for an offline player");
    }

    private static Player player(boolean online, boolean valid) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "isOnline":
                            return online;
                        case "isValid":
                            return valid;
                        case "toString":
                            return "Tester";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
    }

    private static Entity item(boolean valid) {
        return (Item) Proxy.newProxyInstance(Item.class.getClassLoader(), new Class<?>[]{Item.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "isValid":
                            return valid;
                        case "toString":
                            return "item";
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
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        if (type == char.class) return (char) 0;
        return null;
    }
}
