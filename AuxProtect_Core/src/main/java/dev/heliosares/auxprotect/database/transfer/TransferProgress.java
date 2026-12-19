package dev.heliosares.auxprotect.database.transfer;

import java.util.function.LongSupplier;

/**
 * Tracks rows copied against a known total and reports to a sink every interval and per finished table.
 *
 * <p>Not thread-safe; it is fed from the single copy thread.
 */
public final class TransferProgress {
    /**
     * Receives one progress report.
     */
    @FunctionalInterface
    public interface Sink {
        void progress(long done, long total, int percent, String table);
    }

    private final long total;
    private final Sink sink;
    private final LongSupplier clock;
    private final long interval;
    private long doneTables;
    private long current;
    private String table = "";
    private long lastLine;
    private boolean lastWasComplete;
    private long lastDone;
    private String lastTable;

    public TransferProgress(long total, Sink sink, LongSupplier clockMillis, long intervalMillis) {
        this.total = total;
        this.sink = sink;
        this.clock = clockMillis;
        this.interval = intervalMillis;
        this.lastLine = clockMillis.getAsLong();
    }

    public TransferProgress(long total, Sink sink) {
        this(total, sink, System::currentTimeMillis, 10_000);
    }

    /**
     * Records the rows copied so far of the table in progress; reports when the interval has passed.
     */
    public void table(String base, long rowsSoFar) {
        table = base;
        current = rowsSoFar;
        if (clock.getAsLong() - lastLine >= interval) {
            emit();
        }
    }

    /**
     * Records a finished table and reports unless the last line already showed the same table and count.
     */
    public void tableDone(String base, long rows) {
        table = base;
        doneTables += rows;
        current = 0;
        if (lastTable == null || !lastTable.equals(base) || lastDone != doneTables) {
            emit();
        }
    }

    /**
     * Reports 100% for a completed copy unless the last line already did.
     */
    public void finish() {
        if (total > 0 && doneTables + current != total) {
            doneTables = total;
            current = 0;
        }
        if (!lastWasComplete) {
            emit();
        }
    }

    private void emit() {
        long done = doneTables + current;
        int percent = total <= 0 ? 100 : (int) Math.min(100, done * 100 / total);
        sink.progress(done, total, percent, table);
        lastLine = clock.getAsLong();
        lastWasComplete = done == total;
        lastDone = done;
        lastTable = table;
    }
}
