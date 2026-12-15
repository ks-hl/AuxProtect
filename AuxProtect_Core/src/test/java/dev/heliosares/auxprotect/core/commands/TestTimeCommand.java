package dev.heliosares.auxprotect.core.commands;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Covers the direction of /ap time arguments: plain offsets look back, a plus prefix looks forward.
 */
public class TestTimeCommand {
    private static final long NOW = 1_800_000_000_000L;
    private static final long HOUR = 3_600_000L;
    private static final long MINUTE = 60_000L;
    private static final long SECOND = 1_000L;

    @Test
    public void resolveEpoch_plainHours_pointsIntoThePast() {
        assertEquals(NOW - 2 * HOUR, TimeCommand.resolveEpoch("2h", NOW));
    }

    @Test
    public void resolveEpoch_minusHours_pointsIntoThePast() {
        assertEquals(NOW - 2 * HOUR, TimeCommand.resolveEpoch("-2h", NOW));
    }

    @Test
    public void resolveEpoch_plusHours_pointsIntoTheFuture() {
        assertEquals(NOW + 2 * HOUR, TimeCommand.resolveEpoch("+2h", NOW));
    }

    @Test
    public void resolveEpoch_plainMinutes_pointsIntoThePast() {
        assertEquals(NOW - 90 * MINUTE, TimeCommand.resolveEpoch("90m", NOW));
    }

    @Test
    public void resolveEpoch_eachUnit_keepsItsDuration() {
        assertEquals(NOW - 2 * HOUR - 30 * MINUTE, TimeCommand.resolveEpoch("2h30m", NOW));
        assertEquals(NOW - 2 * SECOND, TimeCommand.resolveEpoch("2s", NOW));
        assertEquals(NOW - 250, TimeCommand.resolveEpoch("250ms", NOW));
    }

    @Test
    public void resolveEpoch_epochSuffix_isExact() {
        assertEquals(1_795_100_824_978L, TimeCommand.resolveEpoch("1795100824978e", NOW));
    }

    @Test(expected = NumberFormatException.class)
    public void resolveEpoch_unknownUnit_throws() {
        TimeCommand.resolveEpoch("5x", NOW);
    }
}
