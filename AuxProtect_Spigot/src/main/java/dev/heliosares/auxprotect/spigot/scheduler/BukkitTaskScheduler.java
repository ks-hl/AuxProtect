package dev.heliosares.auxprotect.spigot.scheduler;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Runs every task on the Bukkit scheduler: async work off the main thread, everything else on it.
 */
public class BukkitTaskScheduler implements TaskScheduler {
    private final Plugin plugin;

    public BukkitTaskScheduler(Plugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean isFolia() {
        return false;
    }

    @Override
    public ScheduledHandle runAsync(Runnable run) {
        return new BukkitHandle().bind(Bukkit.getScheduler().runTaskAsynchronously(plugin, run));
    }

    @Override
    public ScheduledHandle runAsyncLater(Runnable run, long delay) {
        return new BukkitHandle().bind(Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, run, delay));
    }

    @Override
    public ScheduledHandle runAsyncTimer(Runnable run, long delay, long period) {
        return new BukkitHandle().bind(Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, run, delay, period));
    }

    @Override
    public ScheduledHandle runAsyncTimer(Consumer<ScheduledHandle> run, long delay, long period) {
        BukkitHandle handle = new BukkitHandle();
        return handle.bind(Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> run.accept(handle), delay, period));
    }

    @Override
    public ScheduledHandle runGlobal(Runnable run) {
        return new BukkitHandle().bind(Bukkit.getScheduler().runTask(plugin, run));
    }

    @Override
    public ScheduledHandle runGlobalLater(Runnable run, long delay) {
        return new BukkitHandle().bind(Bukkit.getScheduler().runTaskLater(plugin, run, delay));
    }

    @Override
    public ScheduledHandle runGlobalTimer(Runnable run, long delay, long period) {
        return new BukkitHandle().bind(Bukkit.getScheduler().runTaskTimer(plugin, run, delay, period));
    }

    @Override
    public ScheduledHandle runGlobalTimer(Consumer<ScheduledHandle> run, long delay, long period) {
        BukkitHandle handle = new BukkitHandle();
        return handle.bind(Bukkit.getScheduler().runTaskTimer(plugin, () -> run.accept(handle), delay, period));
    }

    @Override
    public ScheduledHandle runAt(Location location, Runnable run) {
        return runGlobal(run);
    }

    @Override
    public ScheduledHandle runAtLater(Location location, Runnable run, long delay) {
        return runGlobalLater(run, delay);
    }

    @Override
    public ScheduledHandle runFor(Entity entity, Runnable run) {
        if (!isSchedulable(entity)) return null;
        return runGlobal(run);
    }

    @Override
    public ScheduledHandle runFor(Entity entity, Runnable run, Runnable retired) {
        if (!isSchedulable(entity)) return null;
        return runGlobal(guard(entity, run, retired));
    }

    static Runnable guard(Entity entity, Runnable run, Runnable retired) {
        return () -> {
            if (isSchedulable(entity)) run.run();
            else if (retired != null) retired.run();
        };
    }

    @Override
    public ScheduledHandle runForLater(Entity entity, Runnable run, long delay) {
        if (!isSchedulable(entity)) return null;
        return runGlobalLater(run, delay);
    }

    @Override
    public ScheduledHandle runForTimer(Entity entity, Runnable run, long delay, long period) {
        if (!isSchedulable(entity)) return null;
        return runGlobalTimer(run, delay, period);
    }

    @Override
    public ScheduledHandle runForTimer(Entity entity, Consumer<ScheduledHandle> run, long delay, long period) {
        if (!isSchedulable(entity)) return null;
        return runGlobalTimer(run, delay, period);
    }

    @Override
    public CompletableFuture<Boolean> teleport(Entity entity, Location location) {
        return CompletableFuture.completedFuture(entity.teleport(location));
    }

    @Override
    public void cancelAll() {
        Bukkit.getScheduler().cancelTasks(plugin);
    }

    static boolean isSchedulable(Entity entity) {
        if (entity == null) return false;
        // CraftBukkit fires PlayerJoinEvent before the player is added to the world, so isValid()
        // can be false for a player who is already online.
        if (entity instanceof Player player) return player.isOnline();
        return entity.isValid();
    }

    private static final class BukkitHandle implements ScheduledHandle {
        private BukkitTask task;

        private BukkitHandle bind(BukkitTask task) {
            this.task = task;
            return this;
        }

        @Override
        public void cancel() {
            BukkitTask bound = task;
            if (bound != null) {
                bound.cancel();
            }
        }

        @Override
        public boolean isCancelled() {
            BukkitTask bound = task;
            return bound != null && bound.isCancelled();
        }
    }
}
