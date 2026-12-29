package dev.heliosares.auxprotect.database;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Payments are merged into one row only when player, job and currency are the same.
 */
class TestJobsEntry {
    private static final String PLAYER = "$00000000-0000-0000-0000-000000000001";
    private static final String OTHER_PLAYER = "$00000000-0000-0000-0000-000000000002";

    private static JobsEntry entry(String player, String job, char type, double value) {
        return new JobsEntry(player, job, type, value);
    }

    @Test
    void add_samePlayerJobAndCurrency_merges() {
        JobsEntry entry = entry(PLAYER, "Miner", '$', 1.25);

        assertTrue(entry.add(entry(PLAYER, "Miner", '$', 2.5)));
        assertTrue(entry.add(entry(PLAYER, "Miner", '$', 0.25)));

        assertEquals("$4.0", entry.getData());
    }

    @Test
    void add_anotherJob_staysSeparate() {
        JobsEntry entry = entry(PLAYER, "Miner", '$', 1.25);

        assertFalse(entry.add(entry(PLAYER, "Digger", '$', 2.5)));

        assertEquals("$1.25", entry.getData());
    }

    @Test
    void add_moneyAndXp_stayApart() {
        JobsEntry entry = entry(PLAYER, "Miner", '$', 1.25);

        assertFalse(entry.add(entry(PLAYER, "Miner", 'x', 2.5)));

        assertEquals("$1.25", entry.getData());
    }

    @Test
    void add_anotherPlayer_staysSeparate() {
        JobsEntry entry = entry(PLAYER, "Miner", '$', 1.25);

        assertFalse(entry.add(entry(OTHER_PLAYER, "Miner", '$', 2.5)));

        assertEquals("$1.25", entry.getData());
    }
}
