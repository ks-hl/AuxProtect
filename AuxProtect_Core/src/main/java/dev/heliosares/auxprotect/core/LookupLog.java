package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import jakarta.annotation.Nullable;

/**
 * Formats the one data line written to the lookup log for a /ap lookup.
 */
public final class LookupLog {
    /**
     * Lookups at or above this many milliseconds get their query plan recorded. Not final so a test can lower it.
     */
    public static long planThresholdMs = 1000;

    private LookupLog() {
    }

    /**
     * The logged data: the arguments as typed, the row count when the count succeeded, the wall
     * time in whole milliseconds, and the plan and failure when they apply.
     */
    public static String format(String typed, @Nullable Integer rows, long ms,
                                @Nullable String plan, @Nullable String failure) {
        StringBuilder data = new StringBuilder(typed);
        if (rows != null) {
            data.append(" | ").append(rows).append(" rows");
        }
        data.append(" | ").append(ms).append(" ms");
        if (plan != null) {
            data.append(" | plan: ").append(plan);
        }
        if (failure != null) {
            data.append(" | failed: ").append(failure);
        }
        return data.toString();
    }

    /**
     * The label the lookup row is attributed to: {@code #console} or {@code $<uuid>}.
     */
    public static String userLabel(SenderAdapter<?, ?> sender) {
        return sender.isConsole() ? "#console" : "$" + sender.getUniqueId();
    }
}
