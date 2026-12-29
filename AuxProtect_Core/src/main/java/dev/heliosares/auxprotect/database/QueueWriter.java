package dev.heliosares.auxprotect.database;

import dev.kshl.kshlib.exceptions.BusyException;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Writes queued entries in batches and keeps the ones a failure did not store, in their order.
 *
 * <p>A row the database refuses is skipped alone. A lost connection or any other failure puts the
 * entries back at the front of the queue, so an outage never drops rows and one bad row never
 * blocks the rest forever.
 */
abstract class QueueWriter<T> {
    static final int BATCH_SIZE = 128;
    /**
     * How often a batch or a lone entry may fail before it is written one by one or skipped.
     */
    static final int MAX_FAILURES = 5;
    private static final long MAX_PASS_NANOS = 30_000_000_000L;
    /**
     * MariaDB's error for a statement whose connection was killed; its SQLState is not 08.
     */
    private static final int CONNECTION_KILLED = 1927;
    private static final int INCORRECT_STRING = 1366;

    /**
     * What a failed write means for the entries of its batch.
     */
    enum Failure {
        CONNECTION, ROW, OTHER
    }

    /**
     * What earlier failed writes left on one queued entry.
     */
    static final class State {
        /**
         * The server may have stored this entry although the write failed.
         */
        boolean writeAttempted;
        int failures;
        int lostInBatch;
        int lostAlone;
    }

    /**
     * The outcome of one batch: how many entries left the queue, and why to stop, or null.
     */
    record Result(int taken, Failure stop) {
    }

    private final Deque<T> queue;
    private final SQLManager sql;
    private boolean executing;

    QueueWriter(Deque<T> queue, SQLManager sql) {
        this.queue = queue;
        this.sql = sql;
    }

    /**
     * Inserts all entries with one statement, calling {@link #executing()} right before running it.
     */
    abstract void write(Connection connection, List<T> entries) throws SQLException, BusyException;

    abstract State state(T entry);

    /**
     * Names the entry's action and table for a warning.
     */
    abstract String describe(T entry);

    /**
     * Notes that the insert itself runs now, so a lost connection may still have stored the rows.
     */
    final void executing() {
        executing = true;
    }

    static Failure classify(Exception e, Predicate<Exception> constraintViolation) {
        if (e instanceof BusyException) return Failure.CONNECTION;
        if (!(e instanceof SQLException sql)) return Failure.ROW;
        String state = sql.getSQLState();
        if (sql instanceof SQLRecoverableException || sql instanceof SQLNonTransientConnectionException
                || sql instanceof SQLTransientConnectionException || sql.getErrorCode() == CONNECTION_KILLED) {
            return Failure.CONNECTION;
        }
        if (state == null) {
            String message = sql.getMessage() == null ? "" : sql.getMessage().toLowerCase(Locale.ROOT);
            if (message.contains("connection is closed") || message.contains("connection closed")) {
                return Failure.CONNECTION;
            }
        } else if (state.startsWith("08")) {
            return Failure.CONNECTION;
        } else if (state.startsWith("22") || state.startsWith("23")) {
            return Failure.ROW;
        }
        if (sql.getErrorCode() == INCORRECT_STRING || constraintViolation.test(sql)) return Failure.ROW;
        return Failure.OTHER;
    }

    /**
     * Takes one batch from the queue and writes it.
     */
    final Result writeBatch(Connection connection) {
        List<T> batch = new ArrayList<>();
        T next;
        while (batch.size() < BATCH_SIZE && (next = queue.pollFirst()) != null) batch.add(next);
        if (batch.isEmpty()) return new Result(0, null);
        State first = state(batch.get(0));
        // Losing the connection on every try may be the fault of one entry, such as an oversized one.
        if (batch.size() == 1 || first.lostInBatch >= MAX_FAILURES) return writeOneByOne(connection, batch);

        Exception e = tryWrite(connection, batch);
        if (e == null) return new Result(batch.size(), null);
        return switch (classify(e, sql::isConstraintViolation)) {
            case ROW -> writeOneByOne(connection, batch);
            case CONNECTION -> {
                if (executing) {
                    for (T entry : batch) {
                        state(entry).writeAttempted = true;
                        state(entry).lostInBatch++;
                    }
                }
                yield stop(batch, 0, Failure.CONNECTION, e);
            }
            case OTHER -> {
                for (T entry : batch) state(entry).failures++;
                if (first.failures >= MAX_FAILURES) yield writeOneByOne(connection, batch);
                yield stop(batch, 0, Failure.OTHER, e);
            }
        };
    }

    private Result writeOneByOne(Connection connection, List<T> batch) {
        // Once the batch has failed often enough, a pass continues past unknown failures to find the entry at fault.
        final boolean continuePastFailures = batch.size() > 1 && state(batch.get(0)).failures >= MAX_FAILURES;
        final long start = System.nanoTime();
        List<T> failed = new ArrayList<>();
        List<Exception> reasons = new ArrayList<>();
        int stored = 0;
        for (int i = 0; i < batch.size(); i++) {
            T entry = batch.get(i);
            State state = state(entry);
            Exception e = tryWrite(connection, List.of(entry));
            if (e == null) {
                stored++;
                continue;
            }
            switch (classify(e, sql::isConstraintViolation)) {
                case ROW -> {
                    if (executing && state.writeAttempted && sql.isConstraintViolation(e)) {
                        stored++; // the write that lost its connection had stored it
                    } else {
                        skip(entry, e);
                    }
                }
                case CONNECTION -> {
                    int rest = i;
                    if (executing) {
                        state.writeAttempted = true;
                        if (++state.lostAlone >= MAX_FAILURES) {
                            skip(entry, e);
                            rest++;
                        }
                    }
                    List<T> unwritten = new ArrayList<>(failed);
                    unwritten.addAll(batch.subList(rest, batch.size()));
                    return stop(unwritten, batch.size() - unwritten.size(), Failure.CONNECTION, e);
                }
                case OTHER -> {
                    if (!continuePastFailures) {
                        state.failures++;
                        return stop(batch.subList(i, batch.size()), i, Failure.OTHER, e);
                    }
                    failed.add(entry);
                    reasons.add(e);
                    if (stored == 0 && System.nanoTime() - start > MAX_PASS_NANOS) {
                        failed.addAll(batch.subList(i + 1, batch.size()));
                        i = batch.size();
                    }
                }
            }
        }
        if (failed.isEmpty()) return new Result(batch.size(), null);
        if (stored > 0) {
            for (int i = 0; i < reasons.size(); i++) skip(failed.get(i), reasons.get(i));
            return new Result(batch.size(), null);
        }
        for (T entry : failed) state(entry).failures = 0;
        return stop(failed, batch.size() - failed.size(), Failure.OTHER, reasons.get(0));
    }

    private Exception tryWrite(Connection connection, List<T> entries) {
        executing = false;
        try {
            write(connection, entries);
        } catch (SQLException | BusyException | RuntimeException e) {
            return e;
        }
        sql.reportWritten();
        return null;
    }

    private Result stop(List<T> unwritten, int taken, Failure why, Exception e) {
        for (int i = unwritten.size() - 1; i >= 0; i--) queue.addFirst(unwritten.get(i));
        if (why == Failure.CONNECTION) {
            sql.reportConnectionLost();
        } else {
            sql.reportWriteFailure(describe(unwritten.get(0)), e);
        }
        return new Result(taken, why);
    }

    private void skip(T entry, Exception e) {
        sql.reportSkipped(describe(entry), e);
    }
}
