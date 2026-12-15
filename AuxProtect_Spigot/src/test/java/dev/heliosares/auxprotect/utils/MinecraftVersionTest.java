package dev.heliosares.auxprotect.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MinecraftVersionTest {

    private static MinecraftVersion v(String s) {
        return MinecraftVersion.parse(s);
    }

    @Nested
    @DisplayName("parse")
    class Parse {

        @ParameterizedTest(name = "\"{0}\" -> {1}.{2}.{3}")
        @CsvSource({
                "1.8,                         1,  8,  0",
                "1.8.8,                       1,  8,  8",
                "1.21,                        1, 21,  0",
                "1.21.1,                      1, 21,  1",
                "1.21.10,                     1, 21, 10",
                "26.1,                       26,  1,  0",
                "26.1.2,                     26,  1,  2",
                "27.4.11,                    27,  4, 11",
                "1.21.4-R0.1-SNAPSHOT,        1, 21,  4",
                "26.1.2-R0.1-SNAPSHOT,       26,  1,  2",
                "1.21-R0.1-SNAPSHOT,          1, 21,  0",
                "1.21.5-pre1,                 1, 21,  5",
                "MC: 26.1,                   26,  1,  0",
                "'  1.20.6  ',                1, 20,  6",
        })
        void parsesComponents(String input, int major, int minor, int patch) {
            MinecraftVersion version = v(input);
            assertEquals(major, version.getMajor());
            assertEquals(minor, version.getMinor());
            assertEquals(patch, version.getPatch());
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "abc", "1", "26", "v.1", "R0-SNAPSHOT"})
        void rejectsInputWithoutVersion(String input) {
            assertThrows(IllegalArgumentException.class, () -> v(input));
        }

        @Test
        void rejectsNull() {
            assertThrows(NullPointerException.class, () -> MinecraftVersion.parse(null));
        }

        @Test
        void constructorRejectsNegativeComponents() {
            assertThrows(IllegalArgumentException.class, () -> new MinecraftVersion(-1, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> new MinecraftVersion(1, -1, 0));
            assertThrows(IllegalArgumentException.class, () -> new MinecraftVersion(1, 0, -1));
        }
    }

    @Nested
    @DisplayName("ordering")
    class Ordering {

        @ParameterizedTest(name = "{0} < {1}")
        @CsvSource({
                // legacy scheme
                "1.8.8,   1.9",
                "1.20.4,  1.20.5",
                "1.20.6,  1.21",
                "1.21,    1.21.1",
                "1.21.9,  1.21.10",   // numeric, not lexical
                "1.9,     1.10",      // numeric, not lexical
                // scheme boundary
                "1.21.1,  26.1",
                "1.21.11, 26.1",
                "1.99.99, 26.1",
                // new scheme
                "26.1,    26.1.1",
                "26.1.9,  26.1.10",
                "26.1.5,  26.2",
                "26.4,    27.1",
        })
        void lowerIsBeforeHigher(String lower, String higher) {
            MinecraftVersion lo = v(lower);
            MinecraftVersion hi = v(higher);

            assertTrue(lo.compareTo(hi) < 0);
            assertTrue(hi.compareTo(lo) > 0);

            assertTrue(hi.isAfter(lo));
            assertTrue(hi.isAtLeast(lo));
            assertFalse(hi.isBefore(lo));

            assertTrue(lo.isBefore(hi));
            assertFalse(lo.isAfter(hi));
            assertFalse(lo.isAtLeast(hi));
        }

        @Test
        @DisplayName("26.1 is after 1.21.1")
        void yearBasedIsAfterLegacy() {
            assertTrue(v("26.1").isAfter("1.21.1"));
            assertTrue(v("26.1").isAtLeast("1.21.1"));
            assertTrue(v("1.21.1").isBefore("26.1"));
        }

        @Test
        void equalVersionsAreAtLeastButNotAfterOrBefore() {
            MinecraftVersion a = v("26.1");
            assertTrue(a.isAtLeast("26.1"));
            assertFalse(a.isAfter("26.1"));
            assertFalse(a.isBefore("26.1"));
            assertEquals(0, a.compareTo(v("26.1.0")));
        }

        @Test
        void sortsMixedSchemes() {
            List<MinecraftVersion> versions = new ArrayList<>(Arrays.asList(
                    v("26.2"), v("1.21.10"), v("1.8.8"), v("26.1"),
                    v("1.21.9"), v("26.1.1"), v("1.21")));
            Collections.sort(versions);

            assertEquals(
                    Arrays.asList(v("1.8.8"), v("1.21"), v("1.21.9"), v("1.21.10"),
                            v("26.1"), v("26.1.1"), v("26.2")),
                    versions);
        }
    }

    @Nested
    @DisplayName("equality and formatting")
    class EqualityAndFormatting {

        @Test
        void missingPatchEqualsZeroPatch() {
            assertEquals(v("1.21"), v("1.21.0"));
            assertEquals(v("1.21").hashCode(), v("1.21.0").hashCode());
        }

        @Test
        void suffixDoesNotAffectEquality() {
            assertEquals(v("1.21.4"), v("1.21.4-R0.1-SNAPSHOT"));
        }

        @Test
        void differentVersionsAreNotEqual() {
            assertNotEquals(v("1.21.1"), v("1.21.2"));
            assertNotEquals(v("1.21"), v("26.1"));
            assertNotEquals(v("1.21"), null);
            assertNotEquals(v("1.21"), "1.21");
        }

        @ParameterizedTest(name = "\"{0}\" -> \"{1}\"")
        @CsvSource({
                "1.21,                 1.21",
                "1.21.0,               1.21",
                "1.21.4,               1.21.4",
                "26.1,                 26.1",
                "26.1.2-R0.1-SNAPSHOT, 26.1.2",
        })
        void toStringOmitsZeroPatch(String input, String expected) {
            assertEquals(expected, v(input).toString());
        }

        @Test
        void toStringRoundTrips() {
            for (String s : new String[]{"1.8.8", "1.21", "1.21.10", "26.1", "26.1.3"}) {
                assertEquals(v(s), v(v(s).toString()));
            }
        }
    }

    @Nested
    @DisplayName("isYearBased")
    class YearBased {

        @ParameterizedTest
        @ValueSource(strings = {"26.1", "26.1.1", "27.3", "30.1.4"})
        void trueForNewScheme(String input) {
            assertTrue(v(input).isYearBased());
        }

        @ParameterizedTest
        @ValueSource(strings = {"1.8", "1.20.6", "1.21.11"})
        void falseForLegacyScheme(String input) {
            assertFalse(v(input).isYearBased());
        }
    }

    @Nested
    @DisplayName("server version detection")
    class Detect {

        @Test
        void usesBukkitVersionOnSpigotAndPaper() {
            assertEquals(v("1.21.4"),
                    MinecraftVersion.detect("1.21.4-R0.1-SNAPSHOT", "git-Paper-123 (MC: 1.21.4)"));
        }

        @Test
        void usesBukkitVersionOnYearBasedServer() {
            assertEquals(v("26.1.2"),
                    MinecraftVersion.detect("26.1.2-R0.1-SNAPSHOT", "git-Paper-7 (MC: 26.1.2)"));
        }

        @Test
        void fallsBackToMcTagWhenBukkitVersionIsUnparseable() {
            assertEquals(v("26.1"), MinecraftVersion.detect("unknown", "git-Paper-7 (MC: 26.1)"));
        }

        @Test
        void fallsBackToMcTagWhenBukkitVersionIsNull() {
            assertEquals(v("1.20.6"), MinecraftVersion.detect(null, "This server is running (MC: 1.20.6)"));
        }

        @Test
        void throwsWhenNothingIsParseable() {
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> MinecraftVersion.detect("unknown", "no tag here"));
            assertTrue(e.getMessage().contains("unknown"));
        }

        @Test
        void throwsWhenBothAreNull() {
            assertThrows(IllegalStateException.class, () -> MinecraftVersion.detect(null, null));
        }
    }
}