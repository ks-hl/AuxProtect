package dev.heliosares.auxprotect.database.transfer;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;

public class TestTransferProgress {
    private final AtomicLong now = new AtomicLong();
    private final List<String> lines = new ArrayList<>();

    private TransferProgress make(long total) {
        return new TransferProgress(total,
                (d, t, p, table) -> lines.add(Arrays.asList(d, t, p, table).toString()),
                now::get, 10_000);
    }

    private static String line(long d, long t, int p, String table) {
        return Arrays.asList(d, t, p, table).toString();
    }

    @Test
    public void progress_intervalsAndTables_reportsAsSpecified() {
        TransferProgress progress = make(1000);
        progress.table("a", 100);
        now.set(9999);
        progress.table("a", 100);
        assertEquals(0, lines.size());
        now.set(10000);
        progress.table("a", 300);
        assertEquals(List.of(line(300, 1000, 30, "a")), lines);
        now.set(15000);
        progress.table("a", 400);
        assertEquals(1, lines.size());
        now.set(16000);
        progress.tableDone("a", 500);
        assertEquals(line(500, 1000, 50, "a"), lines.get(1));
        now.set(17000);
        progress.table("b", 1);
        assertEquals(2, lines.size());
        progress.tableDone("b", 495);
        assertEquals(3, lines.size());
        progress.finish();
        assertEquals(4, lines.size());
        assertEquals(line(1000, 1000, 100, "b"), lines.get(3));
    }

    @Test
    public void tableDone_afterIntervalLineForSameCount_addsNoDuplicate() {
        TransferProgress progress = make(1000);
        now.set(10000);
        progress.table("a", 500);
        assertEquals(List.of(line(500, 1000, 50, "a")), lines);
        progress.tableDone("a", 500);
        assertEquals(1, lines.size());
        progress.table("b", 1);
        assertEquals(1, lines.size());
        progress.tableDone("b", 500);
        assertEquals(List.of(line(500, 1000, 50, "a"), line(1000, 1000, 100, "b")), lines);
    }

    @Test
    public void tableDone_afterIntervalLineWithFewerRows_reportsFinalCount() {
        TransferProgress progress = make(1000);
        now.set(10000);
        progress.table("a", 400);
        progress.tableDone("a", 500);
        assertEquals(List.of(line(400, 1000, 40, "a"), line(500, 1000, 50, "a")), lines);
    }

    @Test
    public void tableDone_emptyTableAfterSameTotal_reportsNewTable() {
        TransferProgress progress = make(10);
        progress.tableDone("a", 5);
        progress.tableDone("b", 0);
        assertEquals(List.of(line(5, 10, 50, "a"), line(5, 10, 50, "b")), lines);
    }

    @Test
    public void tableDone_percentRoundsDown() {
        make(3).tableDone("a", 1);
        assertEquals(List.of(line(1, 3, 33, "a")), lines);
    }

    @Test
    public void tableDone_aboveTotal_percentCapped() {
        make(10).tableDone("a", 12);
        assertEquals(List.of(line(12, 10, 100, "a")), lines);
    }

    @Test
    public void finish_afterReachingTotal_recordsNothingMore() {
        TransferProgress progress = make(10);
        progress.tableDone("a", 10);
        progress.finish();
        progress.finish();
        assertEquals(1, lines.size());
    }

    @Test
    public void tableDone_totalZero_percent100() {
        make(0).tableDone("a", 0);
        assertEquals(List.of(line(0, 0, 100, "a")), lines);
    }
}
