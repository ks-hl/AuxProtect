package dev.heliosares.auxprotect.folia;

import dev.heliosares.auxprotect.spigot.scheduler.ScheduledHandle;
import dev.heliosares.auxprotect.spigot.scheduler.TaskScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Runs every task on the Folia scheduler that owns the thread the work needs.
 */
public class FoliaTaskScheduler implements TaskScheduler {
    private final Plugin plugin;

    public FoliaTaskScheduler(Plugin plugin) {
        this.plugin = plugin;
    }

    static long ticksToMillis(long ticks) {
        return ticks * 50L;
    }

    static long clampTicks(long ticks) {
        return Math.max(1L, ticks);
    }

    static boolean isImmediate(long delayTicks) {
        return delayTicks <= 0;
    }

    static long asyncTimerDelayMillis(long delayTicks) {
        return isImmediate(delayTicks) ? 1L : ticksToMillis(delayTicks);
    }

    @Override
    public boolean isFolia() {
        return true;
    }

    @Override
    public ScheduledHandle runAsync(Runnable run) {
        return wrap(Bukkit.getAsyncScheduler().runNow(plugin, task -> run.run()));
    }

    @Override
    public ScheduledHandle runAsyncLater(Runnable run, long delay) {
        if (isImmediate(delay)) return runAsync(run);
        return wrap(Bukkit.getAsyncScheduler().runDelayed(plugin, task -> run.run(),
                ticksToMillis(delay), TimeUnit.MILLISECONDS));
    }

    @Override
    public ScheduledHandle runAsyncTimer(Runnable run, long delay, long period) {
        return wrap(Bukkit.getAsyncScheduler().runAtFixedRate(plugin, task -> run.run(),
                asyncTimerDelayMillis(delay), ticksToMillis(clampTicks(period)), TimeUnit.MILLISECONDS));
    }

    @Override
    public ScheduledHandle runAsyncTimer(Consumer<ScheduledHandle> run, long delay, long period) {
        return wrap(Bukkit.getAsyncScheduler().runAtFixedRate(plugin, task -> run.accept(new FoliaHandle(task)),
                asyncTimerDelayMillis(delay), ticksToMillis(clampTicks(period)), TimeUnit.MILLISECONDS));
    }

    @Override
    public ScheduledHandle runGlobal(Runnable run) {
        return wrap(Bukkit.getGlobalRegionScheduler().run(plugin, task -> run.run()));
    }

    @Override
    public ScheduledHandle runGlobalLater(Runnable run, long delay) {
        if (isImmediate(delay)) return runGlobal(run);
        return wrap(Bukkit.getGlobalRegionScheduler().runDelayed(plugin, task -> run.run(), clampTicks(delay)));
    }

    @Override
    public ScheduledHandle runGlobalTimer(Runnable run, long delay, long period) {
        return wrap(Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> run.run(),
                clampTicks(delay), clampTicks(period)));
    }

    @Override
    public ScheduledHandle runGlobalTimer(Consumer<ScheduledHandle> run, long delay, long period) {
        return wrap(Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> run.accept(new FoliaHandle(task)),
                clampTicks(delay), clampTicks(period)));
    }

    @Override
    public ScheduledHandle runAt(Location location, Runnable run) {
        return wrap(Bukkit.getRegionScheduler().run(plugin, location, task -> run.run()));
    }

    @Override
    public ScheduledHandle runAtLater(Location location, Runnable run, long delay) {
        if (isImmediate(delay)) return runAt(location, run);
        return wrap(Bukkit.getRegionScheduler().runDelayed(plugin, location, task -> run.run(), clampTicks(delay)));
    }

    @Override
    public ScheduledHandle runFor(Entity entity, Runnable run) {
        if (!isValid(entity)) return null;
        return wrap(entity.getScheduler().run(plugin, task -> run.run(), null));
    }

    @Override
    public ScheduledHandle runFor(Entity entity, Runnable run, Runnable retired) {
        if (!isValid(entity)) return null;
        return wrap(entity.getScheduler().run(plugin, task -> run.run(), retired));
    }

    @Override
    public ScheduledHandle runForLater(Entity entity, Runnable run, long delay) {
        if (!isValid(entity)) return null;
        return wrap(entity.getScheduler().runDelayed(plugin, task -> run.run(), null, clampTicks(delay)));
    }

    @Override
    public ScheduledHandle runForTimer(Entity entity, Runnable run, long delay, long period) {
        if (!isValid(entity)) return null;
        return wrap(entity.getScheduler().runAtFixedRate(plugin, task -> run.run(), null,
                clampTicks(delay), clampTicks(period)));
    }

    @Override
    public ScheduledHandle runForTimer(Entity entity, Consumer<ScheduledHandle> run, long delay, long period) {
        if (!isValid(entity)) return null;
        return wrap(entity.getScheduler().runAtFixedRate(plugin, task -> run.accept(new FoliaHandle(task)), null,
                clampTicks(delay), clampTicks(period)));
    }

    @Override
    public CompletableFuture<Boolean> teleport(Entity entity, Location location) {
        return entity.teleportAsync(location);
    }

    @Override
    public void cancelAll() {
        Bukkit.getAsyncScheduler().cancelTasks(plugin);
        Bukkit.getGlobalRegionScheduler().cancelTasks(plugin);
    }

    private static boolean isValid(Entity entity) {
        return entity != null && entity.isValid();
    }

    private static ScheduledHandle wrap(ScheduledTask task) {
        return task == null ? null : new FoliaHandle(task);
    }

    private static final class FoliaHandle implements ScheduledHandle {
        private final ScheduledTask task;

        private FoliaHandle(ScheduledTask task) {
            this.task = task;
        }

        @Override
        public void cancel() {
            task.cancel();
        }

        @Override
        public boolean isCancelled() {
            return task.isCancelled();
        }
    }
}
