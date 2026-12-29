package dev.heliosares.auxprotect.utils;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.commands.LookupCommand;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.utils.PlayTimeSolver.Playtime;
import dev.heliosares.auxprotect.utils.PlayTimeSolver.SessionRow;
import org.junit.Test;

import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class TestPlayTimeSolver {
    private static final long MINUTE = 60_000L;
    private static final long HOUR = 60 * MINUTE;
    private static final long DAY = 24 * HOUR;
    /**
     * 12:00 UTC on some day.
     */
    private static final long NOON = 20_000 * DAY + 12 * HOUR;
    private static final double DELTA = 1e-9;

    private static SessionRow in(long time) {
        return new SessionRow(time, true);
    }

    private static SessionRow out(long time) {
        return new SessionRow(time, false);
    }

    private static Playtime calculate(long start, long now, boolean online, SessionRow... rows) {
        return PlayTimeSolver.calculate(List.of(rows), start, now, now, online, ZoneOffset.UTC);
    }

    @Test
    public void calculate_onlineForThreeHoursWithAnHourWindow_countsTheWindowAndAllDays() {
        Playtime playtime = calculate(NOON - HOUR, NOON, true, in(NOON - 3 * HOUR));
        assertArrayEquals(new double[]{1}, playtime.hours(), DELTA);
        assertArrayEquals(new double[]{3, 3, 3}, playtime.recent(), DELTA);
    }

    @Test
    public void calculate_loginWithoutLogoutWhileOffline_countsNothing() {
        Playtime playtime = calculate(NOON - HOUR, NOON, false, in(NOON - 3 * HOUR));
        assertArrayEquals(new double[]{0}, playtime.hours(), DELTA);
        assertArrayEquals(new double[]{0, 0, 0}, playtime.recent(), DELTA);
    }

    @Test
    public void calculate_sessionEndedBeforeTheWindow_leavesTheGraphForLaterOnes() {
        Playtime playtime = calculate(NOON - 3 * HOUR, NOON, false,
                in(NOON - 10 * HOUR), out(NOON - 8 * HOUR),
                in(NOON - 2 * HOUR), out(NOON - 90 * MINUTE));
        assertArrayEquals(new double[]{0, 0.5, 0}, playtime.hours(), DELTA);
        assertArrayEquals(new double[]{2.5, 2.5, 2.5}, playtime.recent(), DELTA);
    }

    @Test
    public void calculate_twoSessionsInOneHour_areAddedUp() {
        Playtime playtime = calculate(NOON - 2 * HOUR, NOON, false,
                in(NOON - 55 * MINUTE), out(NOON - 49 * MINUTE),
                in(NOON - 30 * MINUTE), out(NOON - 18 * MINUTE));
        assertArrayEquals(new double[]{0, 0.3}, playtime.hours(), DELTA);
    }

    @Test
    public void calculate_windowStartsMidHour_keepsTheLastPartialHour() {
        // 10:45 to 12:15 touches the hours of 10, 11 and 12.
        Playtime playtime = calculate(NOON - 75 * MINUTE, NOON + 15 * MINUTE, true, in(NOON - 30 * MINUTE));
        assertEquals(10, playtime.firstHour().getHour());
        assertArrayEquals(new double[]{0, 0.5, 0.25}, playtime.hours(), DELTA);
    }

    @Test
    public void calculate_dayLines_areCutAtTheirOwnCutoffs() {
        Playtime playtime = calculate(NOON - HOUR, NOON, false,
                in(NOON - 14 * DAY - HOUR), out(NOON - 14 * DAY + 2 * HOUR),
                in(NOON - 7 * DAY - HOUR), out(NOON - 7 * DAY + 3 * HOUR),
                in(NOON - 3 * DAY - HOUR), out(NOON - 3 * DAY + 4 * HOUR));
        assertArrayEquals(new double[]{2 + 4 + 5, 3 + 5, 4}, playtime.recent(), DELTA);
    }

    @Test
    public void calculate_loginAfterLogin_theLaterOneCounts() {
        Playtime playtime = calculate(NOON - 4 * HOUR, NOON, false,
                out(NOON - 230 * MINUTE), in(NOON - 3 * HOUR), in(NOON - HOUR), out(NOON - 30 * MINUTE), out(NOON - 10 * MINUTE));
        assertArrayEquals(new double[]{0, 0, 0, 0.5}, playtime.hours(), DELTA);
    }

    private static final class SessionEntry extends DbEntry {
        SessionEntry(String user, long time, boolean login) {
            super(time * 100_000L, 0, EntryAction.SESSION, login, null, 0, 0, 0, 0, 0, "", 0, "", SQLManager.getInstance());
            this.userLabel = user;
        }
    }

    private static List<String> playtimeLines(TestPlugin plugin, String user, String time) throws Exception {
        TestPlugin.TestSender console = new TestPlugin.TestSender(true, UUID.randomUUID(), Set.of("auxprotect.*"));
        int before = plugin.getSentMessages().size();
        new LookupCommand<Object, IAuxProtect, TestPlugin.TestSender>(plugin).onCommand(console, "ap",
                new String[]{"lookup", "#playtime", "user:" + user, "action:session", "time:" + time});
        return plugin.getSentMessages().stream().skip(before).flatMap(m -> Arrays.stream(m.text().split("\n"))).toList();
    }

    @Test
    public void lookup_shortWindow_findsSessionsFromBeforeIt() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            plugin.pauseQueue();
            long now = System.currentTimeMillis();
            String longAgo = "$" + UUID.randomUUID();
            String recent = "$" + UUID.randomUUID();
            plugin.add(new SessionEntry(recent, now - 5 * HOUR, true));
            plugin.add(new SessionEntry(recent, now - 2 * HOUR, false));
            // Logged in before the two weeks the day lines cover, so only the extra query finds the login.
            plugin.add(new SessionEntry(longAgo, now - 15 * DAY, true));
            plugin.add(new SessionEntry(longAgo, now - 14 * DAY + 90 * MINUTE, false));
            plugin.drainForShutdown();

            List<String> lines = playtimeLines(plugin, recent, "1h");
            for (int days : new int[]{14, 7, 3}) {
                assertTrue(lines.toString(), lines.stream().anyMatch(l -> l.startsWith(days + " days.") && l.endsWith(" - 3.0h")));
            }
            lines = playtimeLines(plugin, longAgo, "1h");
            assertTrue(lines.toString(), lines.stream().anyMatch(l -> l.startsWith("14 days.") && l.endsWith(" - 1.5h")));
            assertTrue(lines.toString(), lines.stream().anyMatch(l -> l.startsWith("7 days.") && l.endsWith(" - 0.0h")));
            plugin.drainForShutdown();
        }
    }
}
