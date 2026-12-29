package dev.heliosares.auxprotect.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TestExperience {
    /**
     * The experience between a level and the next, as the Minecraft wiki gives it.
     */
    private static int toNext(int level) {
        if (level >= 31) return 9 * level - 158;
        if (level >= 16) return 5 * level - 38;
        return 2 * level + 7;
    }

    @Test
    void getExpFromLevel_everyLevel_isTheSumOfTheSteps() {
        int total = 0;
        for (int level = 0; level < 200; level++) {
            assertEquals(total, Experience.getExpFromLevel(level), "level " + level);
            total += toNext(level);
        }
    }

    @Test
    void progress_levelBordersWithEmptyHalfAndFullBar_roundTrips() {
        for (int level : new int[]{0, 1, 15, 16, 17, 30, 31, 32, 100, 21000}) {
            int from = Experience.getExpFromLevel(level);
            for (int into : new int[]{0, toNext(level) / 2, toNext(level) - 1}) {
                Experience.Progress progress = Experience.progress(from + into);
                assertEquals(level, progress.level(), "level " + level + " plus " + into);
                assertEquals((float) into / toNext(level), progress.bar(), 1e-6f);
                assertEquals(from + into, Experience.getTotalExp(progress.level(), progress.bar(), toNext(level)));
            }
        }
    }

    @Test
    void progress_everyAmountUpToLevel40_roundTrips() {
        for (int exp = 0; exp < Experience.getExpFromLevel(40); exp++) {
            Experience.Progress progress = Experience.progress(exp);
            assertEquals(exp, Experience.getTotalExp(progress.level(), progress.bar(), toNext(progress.level())));
        }
    }

    @Test
    void progress_largestAmount_ends() {
        assertEquals(21863, Experience.progress(Integer.MAX_VALUE).level());
    }
}
