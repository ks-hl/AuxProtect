package dev.heliosares.auxprotect.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Covers TimeUtil.stringToMillis unit parsing, including the ms unit that tab completion offers.
 */
public class TestTimeUtil {
    @Test
    public void stringToMillis_milliseconds_returnsMillis() {
        assertEquals(250L, TimeUtil.stringToMillis("250ms"));
    }

    @Test
    public void stringToMillis_minutes_returnsMinutes() {
        assertEquals(600_000L, TimeUtil.stringToMillis("10m"));
    }

    @Test
    public void stringToMillis_bareNumber_returnsMillis() {
        assertEquals(500L, TimeUtil.stringToMillis("500"));
    }

    @Test
    public void stringToMillis_combinedUnits_addsEachPart() {
        assertEquals(5_400_000L, TimeUtil.stringToMillis("1h30m"));
        assertEquals(60_500L, TimeUtil.stringToMillis("1m500ms"));
        assertEquals(3_723_004L, TimeUtil.stringToMillis("1h2m3s4ms"));
    }

    @Test
    public void stringToMillis_fractionalSeconds_roundDownToMillis() {
        assertEquals(2_500L, TimeUtil.stringToMillis("2.5s"));
    }

    @Test
    public void stringToMillis_epochSuffix_returnsEpoch() {
        assertEquals(1_795_100_824_978L, TimeUtil.stringToMillis("1795100824978e"));
    }

    @Test
    public void stringToMillis_zeroMilliseconds_returnsZero() {
        assertEquals(0L, TimeUtil.stringToMillis("0ms"));
    }

    @Test
    public void stringToMillis_fiveMilliseconds_returnsFive() {
        assertEquals(5L, TimeUtil.stringToMillis("5ms"));
    }

    @Test
    public void stringToMillis_twoHours_returnsHours() {
        assertEquals(7_200_000L, TimeUtil.stringToMillis("2h"));
    }

    @Test
    public void stringToMillis_oneMinute_returnsOneMinute() {
        assertEquals(60_000L, TimeUtil.stringToMillis("1m"));
    }

    @Test(expected = NumberFormatException.class)
    public void stringToMillis_hourFollowedByStraySecond_throws() {
        TimeUtil.stringToMillis("2hs");
    }

    @Test(expected = NumberFormatException.class)
    public void stringToMillis_unknownUnit_throws() {
        TimeUtil.stringToMillis("5x");
    }

    @Test(expected = NumberFormatException.class)
    public void stringToMillis_unitWithoutNumber_throws() {
        TimeUtil.stringToMillis("ms");
    }
}
