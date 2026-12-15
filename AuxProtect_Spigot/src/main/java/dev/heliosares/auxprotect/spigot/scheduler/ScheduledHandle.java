package dev.heliosares.auxprotect.spigot.scheduler;

/**
 * Handle of a scheduled task that allows the task body to cancel itself.
 */
public interface ScheduledHandle {

    /**
     * Cancels the task; calling it more than once has no further effect.
     */
    void cancel();

    /**
     * Returns whether the task will not run again.
     */
    boolean isCancelled();
}
