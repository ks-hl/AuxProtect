package dev.heliosares.auxprotect.utils;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The open-menu registry is written from every Folia region thread, so opening and cancelling
 * panes concurrently must neither throw nor leave stale entries behind.
 */
class TestPane {

    @Test
    void concurrentOpenAndCancel_leavesRegistryEmptyWithoutException() throws Exception {
        int threads = 8;
        int panesPerThread = 1000;
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<Thread> workers = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            Thread worker = new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < panesPerThread; i++) {
                        Pane pane = new Pane(Pane.Type.SHOW, null);
                        pane.cancel();
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                }
            }, "pane-worker-" + t);
            workers.add(worker);
            worker.start();
        }
        start.countDown();
        for (Thread worker : workers) {
            worker.join(TimeUnit.SECONDS.toMillis(30));
        }
        assertNull(failure.get(), () -> "pane worker threw: " + failure.get());
        for (Thread worker : workers) {
            assertTrue(!worker.isAlive(), "pane worker did not finish");
        }
        assertEquals(0, Pane.openPaneCount());
    }

    @Test
    void shutdown_claimPaneWithHandler_savesContentsClearsAndCloses() {
        CountingPlayer player = new CountingPlayer();
        FakeInventory inventory = new FakeInventory();
        AtomicReference<ItemStack[]> saved = new AtomicReference<>();
        Pane pane = new Pane(Pane.Type.CLAIM, player.proxy());
        pane.setInventory(inventory.proxy());
        pane.onShutdown(saved::set);

        Pane.shutdown();

        assertSame(inventory.contents, saved.get(), "handler must receive the inventory contents array");
        assertTrue(inventory.cleared.get(), "inventory must be cleared after the handler ran");
        assertEquals(1, player.closed.get(), "player inventory must be closed once");
        assertTrue(pane.isCancelled(), "pane must be cancelled");
        assertEquals(0, Pane.openPaneCount());
    }

    @Test
    void shutdown_handlerThrows_doesNotClearAndStillClosesOthers() {
        CountingPlayer failingPlayer = new CountingPlayer();
        CountingPlayer otherPlayer = new CountingPlayer();
        FakeInventory failingInventory = new FakeInventory();
        FakeInventory otherInventory = new FakeInventory();
        AtomicReference<ItemStack[]> saved = new AtomicReference<>();
        Pane failing = new Pane(Pane.Type.CLAIM, failingPlayer.proxy());
        failing.setInventory(failingInventory.proxy());
        failing.onShutdown(contents -> {
            throw new RuntimeException("expected by this test");
        });
        Pane other = new Pane(Pane.Type.CLAIM, otherPlayer.proxy());
        other.setInventory(otherInventory.proxy());
        other.onShutdown(saved::set);

        Pane.shutdown();

        assertFalse(failingInventory.cleared.get(), "items that were not saved must not be cleared");
        assertSame(otherInventory.contents, saved.get(), "the other pane must still be saved");
        assertTrue(otherInventory.cleared.get(), "the saved inventory must be cleared");
        assertEquals(1, failingPlayer.closed.get());
        assertEquals(1, otherPlayer.closed.get());
        assertEquals(0, Pane.openPaneCount());
    }

    @Test
    void reopen_afterClose_isLiveAndRegistered() {
        CountingPlayer player = new CountingPlayer();
        FakeInventory inventory = new FakeInventory();
        Pane pane = new Pane(Pane.Type.SHOW, player.proxy());
        pane.setInventory(inventory.proxy());
        try {
            pane.close();
            assertTrue(pane.isCancelled());
            assertEquals(0, Pane.openPaneCount());

            pane.reopen();
            assertFalse(pane.isCancelled());
            assertEquals(1, Pane.openPaneCount());
        } finally {
            pane.cancel();
        }
        assertEquals(0, Pane.openPaneCount());
    }

    @Test
    void shutdown_paneWithoutHandler_onlyCloses() {
        CountingPlayer player = new CountingPlayer();
        FakeInventory inventory = new FakeInventory();
        Pane pane = new Pane(Pane.Type.SHOW, player.proxy());
        pane.setInventory(inventory.proxy());

        Pane.shutdown();

        assertEquals(1, player.closed.get(), "player inventory must be closed once");
        assertFalse(inventory.cleared.get(), "inventory without a handler must not be cleared");
        assertTrue(pane.isCancelled(), "pane must be cancelled");
        assertEquals(0, Pane.openPaneCount());
    }

    @Test
    void shutdown_cancelledPane_skipsHandler() {
        CountingPlayer player = new CountingPlayer();
        FakeInventory inventory = new FakeInventory();
        AtomicInteger handlerCalls = new AtomicInteger();
        Pane pane = new Pane(Pane.Type.CLAIM, player.proxy());
        pane.setInventory(inventory.proxy());
        pane.onShutdown(contents -> handlerCalls.incrementAndGet());
        pane.cancel();

        Pane.shutdown();

        assertEquals(0, handlerCalls.get(), "a cancelled pane's handler must not run");
        assertEquals(0, player.closed.get(), "a cancelled pane is not in the registry, so it is not closed");
        assertEquals(0, Pane.openPaneCount());
    }

    @Test
    void isOpen_claimPane_true() {
        Pane pane = new Pane(Pane.Type.CLAIM, new CountingPlayer().proxy());
        try {
            assertTrue(Pane.isOpen(pane, Pane.Type.CLAIM));
        } finally {
            pane.cancel();
        }
    }

    @Test
    void isOpen_showPaneAskedForClaim_false() {
        Pane pane = new Pane(Pane.Type.SHOW, new CountingPlayer().proxy());
        try {
            assertFalse(Pane.isOpen(pane, Pane.Type.CLAIM));
        } finally {
            pane.cancel();
        }
    }

    @Test
    void isOpen_cancelledClaimPane_false() {
        Pane pane = new Pane(Pane.Type.CLAIM, new CountingPlayer().proxy());
        pane.cancel();
        assertFalse(Pane.isOpen(pane, Pane.Type.CLAIM));
    }

    @Test
    void isOpen_nullHolder_false() {
        assertFalse(Pane.isOpen(null, Pane.Type.CLAIM));
    }

    /**
     * A fake player proxy that counts closeInventory() calls.
     */
    private static final class CountingPlayer {
        final AtomicInteger closed = new AtomicInteger();

        Player proxy() {
            return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "closeInventory":
                                closed.incrementAndGet();
                                return null;
                            case "getName":
                                return "Tester";
                            case "isOnline":
                                return true;
                            case "isValid":
                                return true;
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
    }

    /**
     * A fake inventory proxy returning one fixed contents array and recording clear().
     */
    private static final class FakeInventory {
        final ItemStack[] contents = new ItemStack[3];
        final AtomicBoolean cleared = new AtomicBoolean();

        Inventory proxy() {
            return (Inventory) Proxy.newProxyInstance(Inventory.class.getClassLoader(),
                    new Class<?>[]{Inventory.class}, (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "getContents":
                                return contents;
                            case "clear":
                                cleared.set(true);
                                return null;
                            case "getSize":
                                return contents.length;
                            case "toString":
                                return "inventory";
                            case "hashCode":
                                return System.identityHashCode(proxy);
                            case "equals":
                                return proxy == args[0];
                            default:
                                return defaultValue(method.getReturnType());
                        }
                    });
        }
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
