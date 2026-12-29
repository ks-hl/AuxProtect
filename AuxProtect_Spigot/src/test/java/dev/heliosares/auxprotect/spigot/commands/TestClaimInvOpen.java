package dev.heliosares.auxprotect.spigot.commands;

import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.spigot.scheduler.ScheduledHandle;
import dev.heliosares.auxprotect.spigot.scheduler.TaskScheduler;
import dev.heliosares.auxprotect.utils.Pane;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The claim menu gives the items back exactly when it provably never opened.
 */
class TestClaimInvOpen {
    private final List<Pane> panes = new ArrayList<>();
    private final AtomicInteger restores = new AtomicInteger();
    private final AtomicInteger opens = new AtomicInteger();
    private static final Function<HumanEntity, Inventory> TOP = player -> player.getOpenInventory().getTopInventory();
    private final List<String> messages = new ArrayList<>();
    private Runnable capturedRun;
    private Runnable capturedRetired;
    private Inventory opened;

    @AfterEach
    void cancelPanes() throws Exception {
        for (Pane pane : panes) {
            pane.cancel();
        }
        assertEquals(0, openPaneCount(), "every pane a test creates must be cancelled");
    }

    private static int openPaneCount() throws Exception {
        Method count = Pane.class.getDeclaredMethod("openPaneCount");
        count.setAccessible(true);
        return (int) count.invoke(null);
    }

    private Pane pane(Player player) {
        Pane pane = new Pane(Pane.Type.CLAIM, player);
        panes.add(pane);
        return pane;
    }

    /**
     * A scheduler that keeps the runFor callbacks and returns a handle, or null when returnNull is set.
     */
    private TaskScheduler scheduler(boolean returnNull) {
        return (TaskScheduler) Proxy.newProxyInstance(TaskScheduler.class.getClassLoader(),
                new Class<?>[]{TaskScheduler.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "runFor":
                            if (args.length != 3) throw new AssertionError("expected runFor(entity, run, retired)");
                            capturedRun = (Runnable) args[1];
                            capturedRetired = (Runnable) args[2];
                            return returnNull ? null : handle();
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "Scheduler";
                        default:
                            throw new AssertionError("unexpected scheduler call " + method.getName());
                    }
                });
    }

    private static ScheduledHandle handle() {
        return (ScheduledHandle) Proxy.newProxyInstance(ScheduledHandle.class.getClassLoader(),
                new Class<?>[]{ScheduledHandle.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "Handle";
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
    }

    private static InventoryView view(Object holder) {
        Inventory top = (Inventory) Proxy.newProxyInstance(Inventory.class.getClassLoader(),
                new Class<?>[]{Inventory.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getHolder":
                            return holder;
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "TopInventory";
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
        return (InventoryView) Proxy.newProxyInstance(InventoryView.class.getClassLoader(),
                new Class<?>[]{InventoryView.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getTopInventory":
                            return top;
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "View";
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
    }

    /**
     * A player whose openInventory returns the given view (null for a cancelled open) and keeps it as the open view.
     */
    private Player player(InventoryView[] view) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[]{Player.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "openInventory":
                            opened = (Inventory) args[0];
                            return view[0];
                        case "getOpenInventory":
                            return view[0] == null ? view(null) : view[0];
                        case "sendMessage":
                            messages.add(String.valueOf(args[0]));
                            return null;
                        case "getName":
                            return "Target";
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "Target";
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
    }

    private static Inventory inventory() {
        return (Inventory) Proxy.newProxyInstance(Inventory.class.getClassLoader(),
                new Class<?>[]{Inventory.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "ClaimInventory";
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
    }

    @Test
    void scheduleOpen_openCancelled_restoresOnceCancelsPaneAndSendsError() {
        InventoryView[] view = {null};
        Player target = player(view);
        Pane pane = pane(target);
        Inventory inv = inventory();

        ClaimInvCommand.scheduleOpen(scheduler(false), target, inv, pane, TOP, Runnable::run, restores::incrementAndGet, opens::incrementAndGet);
        assertEquals(0, restores.get(), "nothing happens before the task runs");
        assertNotNull(capturedRun);
        capturedRun.run();

        assertSame(inv, opened);
        assertEquals(1, restores.get());
        assertEquals(0, opens.get(), "nothing is handed out with a menu that did not open");
        assertTrue(pane.isCancelled());
        assertEquals(List.of(Language.translate(Language.L.ERROR)), messages);
    }

    @Test
    void scheduleOpen_otherMenuOnTop_restoresOnceCancelsPaneAndSendsError() {
        InventoryView[] view = new InventoryView[1];
        Player target = player(view);
        Pane pane = pane(target);
        view[0] = view(pane(target));

        ClaimInvCommand.scheduleOpen(scheduler(false), target, inventory(), pane, TOP, Runnable::run, restores::incrementAndGet, opens::incrementAndGet);
        capturedRun.run();

        assertEquals(1, restores.get());
        assertEquals(0, opens.get(), "nothing is handed out with a menu that did not open");
        assertTrue(pane.isCancelled());
        assertEquals(List.of(Language.translate(Language.L.ERROR)), messages);
    }

    @Test
    void scheduleOpen_openSucceeds_neverRestoresAndKeepsPane() {
        InventoryView[] view = new InventoryView[1];
        Player target = player(view);
        Pane pane = pane(target);
        view[0] = view(pane);
        Inventory inv = inventory();

        ClaimInvCommand.scheduleOpen(scheduler(false), target, inv, pane, TOP, Runnable::run, restores::incrementAndGet, opens::incrementAndGet);
        capturedRun.run();

        assertSame(inv, opened);
        assertEquals(0, restores.get());
        assertEquals(1, opens.get());
        assertFalse(pane.isCancelled());
        assertTrue(messages.isEmpty());
    }

    @Test
    void scheduleOpen_playerRetired_restoresOnceAndCancelsPane() {
        InventoryView[] view = {null};
        Player target = player(view);
        Pane pane = pane(target);

        ClaimInvCommand.scheduleOpen(scheduler(false), target, inventory(), pane, TOP, Runnable::run, restores::incrementAndGet, opens::incrementAndGet);
        assertNotNull(capturedRetired);
        capturedRetired.run();

        assertEquals(1, restores.get());
        assertEquals(0, opens.get(), "nothing is handed out with a menu that did not open");
        assertTrue(pane.isCancelled());
        assertEquals(null, opened, "a retired task never opens the menu");
        assertTrue(messages.isEmpty());
    }

    @Test
    void scheduleOpen_schedulerReturnsNull_restoresOnceSynchronouslyAndCancelsPane() {
        InventoryView[] view = {null};
        Player target = player(view);
        Pane pane = pane(target);
        List<Runnable> async = new ArrayList<>();

        ClaimInvCommand.scheduleOpen(scheduler(true), target, inventory(), pane, TOP, async::add, restores::incrementAndGet, opens::incrementAndGet);

        assertEquals(1, restores.get());
        assertEquals(0, opens.get(), "nothing is handed out with a menu that did not open");
        assertTrue(async.isEmpty(), "the restore runs on the calling thread");
        assertTrue(pane.isCancelled());
        assertEquals(null, opened);
    }

    @Test
    void scheduleOpen_openCancelled_restoreGoesThroughRunAsync() {
        InventoryView[] view = {null};
        Player target = player(view);
        Pane pane = pane(target);
        List<Runnable> async = new ArrayList<>();

        ClaimInvCommand.scheduleOpen(scheduler(false), target, inventory(), pane, TOP, async::add, restores::incrementAndGet, opens::incrementAndGet);
        capturedRun.run();

        assertEquals(0, restores.get(), "the restore is handed to runAsync, not run on the player's thread");
        assertEquals(1, async.size());
        async.get(0).run();
        assertEquals(1, restores.get());
        assertEquals(0, opens.get(), "nothing is handed out with a menu that did not open");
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
