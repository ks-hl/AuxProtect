package dev.heliosares.auxprotect.utils;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * The newest log lines and stack traces, kept for /ap dump.
 */
public class StackLog {
    private static final int MAX_LINES = 500;

    private final Deque<String> lines = new ArrayDeque<>();
    private long dropped;

    /**
     * Adds a text of one or more lines and drops the oldest lines beyond the limit.
     */
    public synchronized void add(String text) {
        for (String line : text.stripTrailing().split("\\R")) {
            lines.addLast(line);
            if (lines.size() > MAX_LINES) {
                lines.removeFirst();
                dropped++;
            }
        }
    }

    /**
     * The kept lines, after a line that says how many earlier ones are missing.
     */
    @Override
    public synchronized String toString() {
        if (lines.isEmpty()) return "";
        String kept = String.join("\n", lines) + "\n";
        return dropped == 0 ? kept : "(" + dropped + " earlier lines omitted)\n" + kept;
    }
}
