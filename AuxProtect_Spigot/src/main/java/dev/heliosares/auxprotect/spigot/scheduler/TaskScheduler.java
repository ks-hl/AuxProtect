package dev.heliosares.auxprotect.spigot.scheduler;

import org.bukkit.Location;
import org.bukkit.entity.Entity;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Schedules work on the thread that owns the object the work touches.
 *
 * <p>All delays and periods are in server ticks. On a Folia server "global" work runs on the global
 * region thread, "at" work on the region owning a location and "for" work on the scheduler of one
 * entity. On a Bukkit server every non-async task runs on the main thread.
 */
public interface TaskScheduler {

    /**
     * Returns whether this scheduler runs on Folia.
     */
    boolean isFolia();

    /**
     * Runs a task off the server threads.
     */
    ScheduledHandle runAsync(Runnable run);

    /**
     * Runs a task off the server threads after the given delay.
     */
    ScheduledHandle runAsyncLater(Runnable run, long delay);

    /**
     * Runs a task off the server threads repeatedly.
     */
    ScheduledHandle runAsyncTimer(Runnable run, long delay, long period);

    /**
     * Runs a task off the server threads repeatedly, letting the body cancel itself.
     */
    ScheduledHandle runAsyncTimer(Consumer<ScheduledHandle> run, long delay, long period);

    /**
     * Runs a server-wide task.
     */
    ScheduledHandle runGlobal(Runnable run);

    /**
     * Runs a server-wide task after the given delay.
     */
    ScheduledHandle runGlobalLater(Runnable run, long delay);

    /**
     * Runs a server-wide task repeatedly.
     */
    ScheduledHandle runGlobalTimer(Runnable run, long delay, long period);

    /**
     * Runs a server-wide task repeatedly, letting the body cancel itself.
     */
    ScheduledHandle runGlobalTimer(Consumer<ScheduledHandle> run, long delay, long period);

    /**
     * Runs a task on the thread owning the location.
     */
    ScheduledHandle runAt(Location location, Runnable run);

    /**
     * Runs a task on the thread owning the location after the given delay.
     */
    ScheduledHandle runAtLater(Location location, Runnable run, long delay);

    /**
     * Runs a task for an entity, or returns null when the entity is no longer valid.
     */
    ScheduledHandle runFor(Entity entity, Runnable run);

    /**
     * Runs a task for an entity; if the entity is gone by the time the task would run, runs retired instead. Returns null, running neither, when the entity is already gone.
     */
    ScheduledHandle runFor(Entity entity, Runnable run, Runnable retired);

    /**
     * Runs a task for an entity after the given delay, or returns null when the entity is no longer valid.
     */
    ScheduledHandle runForLater(Entity entity, Runnable run, long delay);

    /**
     * Runs a task for an entity repeatedly, or returns null when the entity is no longer valid.
     */
    ScheduledHandle runForTimer(Entity entity, Runnable run, long delay, long period);

    /**
     * Runs a task for an entity repeatedly, letting the body cancel itself.
     */
    ScheduledHandle runForTimer(Entity entity, Consumer<ScheduledHandle> run, long delay, long period);

    /**
     * Teleports the entity, completing with whether the teleport succeeded.
     */
    CompletableFuture<Boolean> teleport(Entity entity, Location location);

    /**
     * Cancels every task this scheduler started for its plugin.
     */
    void cancelAll();
}
