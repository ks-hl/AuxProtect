package dev.heliosares.auxprotect.spigot.scheduler;

import org.bukkit.plugin.Plugin;

/**
 * Chooses the scheduler implementation for the running server.
 */
public final class TaskSchedulers {
    // Folia is detected by the regionised server class. The name is assembled from parts so this
    // module never contains a compile-time or textual reference to Paper packages.
    private static final String FOLIA_SERVER_CLASS = "io." + "papermc.paper.threadedregions.RegionizedServer";
    private static final String FOLIA_SCHEDULER_CLASS = "dev.heliosares.auxprotect.folia.FoliaTaskScheduler";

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
        try {
            Class<?> clazz = Class.forName(FOLIA_SCHEDULER_CLASS);
            return (TaskScheduler) clazz.getConstructor(Plugin.class).newInstance(plugin);
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalStateException("AuxProtect's Folia support is missing from this jar", e);
        }
    }
}
