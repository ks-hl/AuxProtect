package dev.heliosares.auxprotect.spigot.scheduler;

import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

/**
 * Chooses the scheduler implementation for the running server.
 */
public final class TaskSchedulers {
    // Folia is detected by the regionised server class.
    private static final String FOLIA_SERVER_CLASS = "io.papermc.paper.threadedregions.RegionizedServer";
    private static final String FOLIA_SCHEDULER_CLASS = "dev.heliosares.auxprotect.folia.FoliaTaskScheduler";
    private static final String FOLIA_RESPAWN_CLASS = "dev.heliosares.auxprotect.folia.FoliaRespawnListener";

    private TaskSchedulers() {
    }

    /**
     * Returns whether the running server is Folia.
     */
    public static boolean isFoliaServer() {
        try {
            Class.forName(FOLIA_SERVER_CLASS);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /**
     * Creates the scheduler for the running server.
     *
     * @throws IllegalStateException when Folia is detected but its scheduler class is not in the jar
     */
    public static TaskScheduler create(Plugin plugin) {
        if (!isFoliaServer()) {
            return new BukkitTaskScheduler(plugin);
        }
        return load(FOLIA_SCHEDULER_CLASS, TaskScheduler.class, Plugin.class, plugin);
    }

    /**
     * Creates the listener that logs respawns on Folia, which fires no PlayerRespawnEvent after a death.
     *
     * @throws IllegalStateException when the listener's class is not in the jar
     */
    public static Listener createFoliaRespawnListener(AuxProtectSpigot plugin) {
        return load(FOLIA_RESPAWN_CLASS, Listener.class, AuxProtectSpigot.class, plugin);
    }

    private static <T, P> T load(String className, Class<T> type, Class<P> parameterType, P parameter) {
        try {
            return type.cast(Class.forName(className).getConstructor(parameterType).newInstance(parameter));
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalStateException("AuxProtect's Folia support is missing from this jar", e);
        }
    }
}
