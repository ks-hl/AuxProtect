package dev.heliosares.auxprotect.folia;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the tick conversion and delay clamping the Folia scheduler applies.
 */
class TestFoliaTaskScheduler {

    @Test
    void ticksToMillis_convertsTicks() {
        assertEquals(0L, FoliaTaskScheduler.ticksToMillis(0L));
        assertEquals(50L, FoliaTaskScheduler.ticksToMillis(1L));
        assertEquals(1000L, FoliaTaskScheduler.ticksToMillis(20L));
    }

    @Test
    void isImmediate_onlyForZeroAndNegativeDelays() {
        assertTrue(FoliaTaskScheduler.isImmediate(0L));
        assertTrue(FoliaTaskScheduler.isImmediate(-5L));
        assertFalse(FoliaTaskScheduler.isImmediate(1L));
    }

    @Test
    void clampTicks_atLeastOneTick() {
        assertEquals(1L, FoliaTaskScheduler.clampTicks(0L));
        assertEquals(1L, FoliaTaskScheduler.clampTicks(1L));
        assertEquals(20L, FoliaTaskScheduler.clampTicks(20L));
    }

    @Test
    void asyncTimerDelayMillis_zeroDelayUsesOneMillisecond() {
        assertEquals(1L, FoliaTaskScheduler.asyncTimerDelayMillis(0L));
        assertEquals(50L, FoliaTaskScheduler.asyncTimerDelayMillis(1L));
        assertEquals(1000L, FoliaTaskScheduler.asyncTimerDelayMillis(20L));
    }
}
