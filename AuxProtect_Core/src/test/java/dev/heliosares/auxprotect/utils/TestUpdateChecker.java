package dev.heliosares.auxprotect.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Covers version ordering and the development build test.
 */
public class TestUpdateChecker {

    private static int cmp(String a, String b) {
        return new UpdateChecker.Version(a).compareTo(new UpdateChecker.Version(b));
    }

    private static void assertSameVersion(String a, String b) {
        assertEquals(a + " == " + b, 0, cmp(a, b));
        assertEquals(b + " == " + a, 0, cmp(b, a));
    }

    private static void assertOlder(String a, String b) {
        assertTrue(a + " < " + b, cmp(a, b) < 0);
        assertTrue(b + " > " + a, cmp(b, a) > 0);
    }

    @Test
    public void compareTo_sameVersionSpelledDifferently_isEqual() {
        assertSameVersion("1.4-pre1", "1.4.0-pre.1");
        assertSameVersion("1.4-pre1", "1.4-pre.1");
        assertSameVersion("v1.4", "1.4.0");
        assertSameVersion("1.4-rc2", "1.4.0-rc.2");
        assertSameVersion("1.4-build7", "1.4-build.7");
    }

    @Test
    public void compareTo_buildPreRcAndRelease_orderCorrectly() {
        assertOlder("1.4-pre.1", "1.4-pre.2");
        assertOlder("1.4-pre.2", "1.4-rc1");
        assertOlder("1.4-rc.1", "1.4");
        assertOlder("1.4-build.7", "1.4-pre.1");
        assertOlder("1.4-build.1", "1.4-build.2");
        assertOlder("1.3.3", "1.4-build.1");
        assertOlder("1.4", "1.4.1-build.1");
        assertOlder("1.9", "1.10");
        assertOlder("1.4-pre.9", "1.4-pre.10");
    }

    @Test
    public void compareVersions_returnsWhichSideIsGreater() {
        assertEquals(1, UpdateChecker.compareVersions("1.4-pre.1", "1.4"));
        assertEquals(-1, UpdateChecker.compareVersions("1.4", "1.4-pre.1"));
        assertEquals(0, UpdateChecker.compareVersions("1.4", "1.4.0"));
    }

    @Test
    public void isDevelopmentBuild_buildTag_true() {
        assertTrue(UpdateChecker.isDevelopmentBuild("1.4-build.1"));
        assertTrue(UpdateChecker.isDevelopmentBuild("1.4.2-build12"));
        assertTrue(UpdateChecker.isDevelopmentBuild("1.4-BUILD.3"));
    }

    @Test
    public void isDevelopmentBuild_releasePreOrNull_false() {
        assertFalse(UpdateChecker.isDevelopmentBuild("1.4"));
        assertFalse(UpdateChecker.isDevelopmentBuild("1.4-pre.1"));
        assertFalse(UpdateChecker.isDevelopmentBuild("1.4-pre1"));
        assertFalse(UpdateChecker.isDevelopmentBuild(null));
    }
}
