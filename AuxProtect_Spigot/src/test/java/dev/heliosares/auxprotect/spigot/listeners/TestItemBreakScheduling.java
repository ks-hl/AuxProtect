package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.spigot.scheduler.ScheduledHandle;
import dev.heliosares.auxprotect.spigot.scheduler.TaskScheduler;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that the delayed dropped-item check runs on the region owning the item's location.
 */
class TestItemBreakScheduling {

    @Test
    void scheduleItemBreakCheck_recordsOneRunAtLaterAtItemLocationWithDelayOne() {
        RecordingScheduler scheduler = new RecordingScheduler();
        AtomicInteger locationReads = new AtomicInteger();
        Item item = itemAt(new Location(null, 1, 2, 3), locationReads);

        EntityListener.scheduleItemBreakCheck(scheduler, item, () -> {
        });

        assertEquals(1, scheduler.runAtLaterCalls, "expected exactly one runAtLater call");
        assertTrue(scheduler.runAtCalls == 0, "the check must not use runAt");
        assertEquals(1, scheduler.atLocation.getX());
        assertEquals(2, scheduler.atLocation.getY());
        assertEquals(3, scheduler.atLocation.getZ());
        assertNull(scheduler.atLocation.getWorld(), "the recorded location must be the item's location");
        assertEquals(1L, scheduler.atDelay, "the check must keep the one tick delay");
        assertTrue(scheduler.calls.equals(List.of("runAtLater")),
                "no other scheduler method may be used, got " + scheduler.calls);
    }

    @Test
    void scheduleItemBreakCheck_doesNotUseTheEntityScheduler() {
        RecordingScheduler scheduler = new RecordingScheduler();
        Item item = itemAt(new Location(null, 0, 64, 0), new AtomicInteger());

        EntityListener.scheduleItemBreakCheck(scheduler, item, () -> {
        });

        assertTrue(scheduler.forCalls.isEmpty(),
                "the item's own entity scheduler drops the task when it is removed, got " + scheduler.forCalls);
        assertTrue(scheduler.runForLaterCalls == 0);
        assertTrue(scheduler.runForCalls == 0);
        assertTrue(scheduler.runForTimerCalls == 0);
    }

    @Test
    void scheduleItemBreakCheck_readsTheItemLocationOnceAndForwardsTheCheck() {
        RecordingScheduler scheduler = new RecordingScheduler();
        AtomicInteger locationReads = new AtomicInteger();
        Item item = itemAt(new Location(null, -5, 30, 7), locationReads);
        Runnable check = () -> {
        };

        EntityListener.scheduleItemBreakCheck(scheduler, item, check);

        assertEquals(1, locationReads.get(), "getLocation must be read once");
        assertSame(check, scheduler.atRun, "the check runnable must be forwarded unchanged");
    }

    @Test
    void scheduleItemBreakCheck_returnsTheSchedulerHandle() {
        RecordingScheduler scheduler = new RecordingScheduler();
        ScheduledHandle handle = new ScheduledHandle() {
            private boolean cancelled;

            @Override
            public void cancel() {
                cancelled = true;
            }

            @Override
            public boolean isCancelled() {
                return cancelled;
            }
        };
        scheduler.atHandle = handle;

        ScheduledHandle result = EntityListener.scheduleItemBreakCheck(scheduler, itemAt(new Location(null, 4, 5, 6),
                new AtomicInteger()), () -> {
        });

        assertSame(handle, result, "the handle returned by runAtLater must be returned unchanged");
    }

    @Test
    void scheduleItemBreakCheckOnce_severalHitsInOneTick_checksOncePerItem() {
        RecordingScheduler scheduler = new RecordingScheduler();
        Set<UUID> pending = new HashSet<>();
        Item item = itemAt(new Location(null, 1, 2, 3), new AtomicInteger());
        List<String> checked = new ArrayList<>();

        EntityListener.scheduleItemBreakCheckOnce(pending, scheduler, item, () -> checked.add("first"));
        Runnable firstCheck = scheduler.atRun;
        EntityListener.scheduleItemBreakCheckOnce(pending, scheduler, item, () -> checked.add("second"));
        assertEquals(1, scheduler.runAtLaterCalls, "one check per item");

        Item other = itemAt(new Location(null, 4, 5, 6), new AtomicInteger());
        EntityListener.scheduleItemBreakCheckOnce(pending, scheduler, other, () -> checked.add("other"));
        assertEquals(2, scheduler.runAtLaterCalls, "another item has its own check");

        firstCheck.run();
        assertEquals(List.of("first"), checked);

        EntityListener.scheduleItemBreakCheckOnce(pending, scheduler, item, () -> checked.add("third"));
        assertEquals(3, scheduler.runAtLaterCalls, "an item that survived is checked again on its next damage");
        scheduler.atRun.run();
        assertEquals(List.of("first", "third"), checked);
    }

    private static Item itemAt(Location location, AtomicInteger locationReads) {
        return (Item) Proxy.newProxyInstance(TestItemBreakScheduling.class.getClassLoader(),
                new Class<?>[]{Item.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getLocation")) {
                        locationReads.incrementAndGet();
                        return location;
                    }
                    switch (method.getName()) {
                        case "getUniqueId":
                            return new UUID(0, System.identityHashCode(proxy));
                        case "toString":
                            return "fake-item";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        default:
                            break;
                    }
                    Class<?> type = method.getReturnType();
                    if (!type.isPrimitive() || type == void.class) {
                        return null;
                    }
                    if (type == boolean.class) {
                        return false;
                    }
                    if (type == char.class) {
                        return (char) 0;
                    }
                    if (type == long.class) {
                        return 0L;
                    }
                    if (type == float.class) {
                        return 0F;
                    }
                    if (type == double.class) {
                        return 0D;
                    }
                    if (type == byte.class) {
                        return (byte) 0;
                    }
                    if (type == short.class) {
                        return (short) 0;
                    }
                    return 0;
                });
    }

    /**
     * Records every scheduling call so a test can tell which one the code chose.
     */
    private static final class RecordingScheduler implements TaskScheduler {
        final List<String> calls = new ArrayList<>();
        final List<String> forCalls = new ArrayList<>();
        int runAtLaterCalls;
        int runAtCalls;
        int runForCalls;
        int runForLaterCalls;
        int runForTimerCalls;
        Location atLocation;
        long atDelay;
        Runnable atRun;
        ScheduledHandle atHandle;

        @Override
        public boolean isFolia() {
            calls.add("isFolia");
            return false;
        }

        @Override
        public ScheduledHandle runAsync(Runnable run) {
            calls.add("runAsync");
            return null;
        }

        @Override
        public ScheduledHandle runAsyncLater(Runnable run, long delay) {
            calls.add("runAsyncLater");
            return null;
        }

        @Override
        public ScheduledHandle runAsyncTimer(Runnable run, long delay, long period) {
            calls.add("runAsyncTimer");
            return null;
        }

        @Override
        public ScheduledHandle runAsyncTimer(Consumer<ScheduledHandle> run, long delay, long period) {
            calls.add("runAsyncTimer");
            return null;
        }

        @Override
        public ScheduledHandle runGlobal(Runnable run) {
            calls.add("runGlobal");
            return null;
        }

        @Override
        public ScheduledHandle runGlobalLater(Runnable run, long delay) {
            calls.add("runGlobalLater");
            return null;
        }

        @Override
        public ScheduledHandle runGlobalTimer(Runnable run, long delay, long period) {
            calls.add("runGlobalTimer");
            return null;
        }

        @Override
        public ScheduledHandle runGlobalTimer(Consumer<ScheduledHandle> run, long delay, long period) {
            calls.add("runGlobalTimer");
            return null;
        }

        @Override
        public ScheduledHandle runAt(Location location, Runnable run) {
            calls.add("runAt");
            runAtCalls++;
            return null;
        }

        @Override
        public ScheduledHandle runAtLater(Location location, Runnable run, long delay) {
            calls.add("runAtLater");
            runAtLaterCalls++;
            atLocation = location;
            atDelay = delay;
            atRun = run;
            return atHandle;
        }

        @Override
        public ScheduledHandle runFor(Entity entity, Runnable run) {
            calls.add("runFor");
            forCalls.add("runFor");
            runForCalls++;
            return null;
        }

        @Override
        public ScheduledHandle runFor(Entity entity, Runnable run, Runnable retired) {
            calls.add("runForRetired");
            forCalls.add("runForRetired");
            runForCalls++;
            return null;
        }

        @Override
        public ScheduledHandle runForLater(Entity entity, Runnable run, long delay) {
            calls.add("runForLater");
            forCalls.add("runForLater");
            runForLaterCalls++;
            return null;
        }

        @Override
        public ScheduledHandle runForTimer(Entity entity, Runnable run, long delay, long period) {
            calls.add("runForTimer");
            forCalls.add("runForTimer");
            runForTimerCalls++;
            return null;
        }

        @Override
        public ScheduledHandle runForTimer(Entity entity, Consumer<ScheduledHandle> run, long delay, long period) {
            calls.add("runForTimer");
            forCalls.add("runForTimer");
            runForTimerCalls++;
            return null;
        }

        @Override
        public CompletableFuture<Boolean> teleport(Entity entity, Location location) {
            calls.add("teleport");
            return CompletableFuture.completedFuture(false);
        }

        @Override
        public void cancelAll() {
            calls.add("cancelAll");
        }
    }
}
