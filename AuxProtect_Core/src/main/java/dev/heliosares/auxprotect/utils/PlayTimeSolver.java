package dev.heliosares.auxprotect.utils;

import dev.heliosares.auxprotect.adapters.message.GenericBuilder;
import dev.heliosares.auxprotect.adapters.message.GenericComponent;
import dev.heliosares.auxprotect.adapters.message.GenericTextColor;
import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public class PlayTimeSolver {
    public static final char BLOCK = 9608;

    private static final int LIMIT_DAYS = 60;
    private static final long HOUR_MILLIS = 3_600_000L;
    private static final long DAY_MILLIS = 24 * HOUR_MILLIS;
    private static final int[] RECENT_DAYS = {14, 7, 3};
    /**
     * How far back the day lines look, so rows from this long ago are needed whatever window was asked for.
     */
    public static final long RECENT_MILLIS = 14 * DAY_MILLIS;

    /**
     * One session row: when, and whether it is a login.
     */
    record SessionRow(long time, boolean login) {
    }

    /**
     * The hours played in each clock hour from {@code firstHour} on, and in the last {@link #RECENT_DAYS} days.
     */
    record Playtime(LocalDateTime firstHour, double[] hours, double[] recent) {
    }

    /**
     * Adds up the sessions, without any output.
     *
     * <p>A login after a login replaces it, a logout without a login is ignored, and the last login counts until now
     * when the player is online.
     *
     * @param rows session rows, oldest first; they may begin before the window
     */
    static Playtime calculate(List<SessionRow> rows, long start, long stop, long now, boolean online, ZoneId zone) {
        LocalDateTime firstHour = Instant.ofEpochMilli(start).atZone(zone).toLocalDateTime().withMinute(0).withSecond(0).withNano(0);
        long firstMillis = firstHour.atZone(zone).toInstant().toEpochMilli();
        double[] hours = new double[(int) Math.max(0, -Math.floorDiv(firstMillis - stop, HOUR_MILLIS))];
        double[] recent = new double[RECENT_DAYS.length];

        long login = 0;
        for (SessionRow row : rows) {
            if (row.login()) {
                login = row.time();
            } else if (login != 0) {
                addSession(login, row.time(), firstMillis, hours, now, recent);
                login = 0;
            }
        }
        if (login != 0 && online) addSession(login, Math.min(now, stop), firstMillis, hours, now, recent);
        return new Playtime(firstHour, hours, recent);
    }

    private static void addSession(long login, long logout, long firstMillis, double[] hours, long now, double[] recent) {
        for (int i = 0; i < recent.length; i++) {
            recent[i] += overlapHours(login, logout, now - RECENT_DAYS[i] * DAY_MILLIS, Long.MAX_VALUE);
        }
        long first = Math.max(0, Math.floorDiv(login - firstMillis, HOUR_MILLIS));
        for (int i = (int) Math.min(first, hours.length); i < hours.length; i++) {
            long hourStart = firstMillis + i * HOUR_MILLIS;
            if (hourStart >= logout) break;
            hours[i] += overlapHours(login, logout, hourStart, hourStart + HOUR_MILLIS);
        }
    }

    private static double overlapHours(long login, long logout, long from, long to) {
        return Math.max(0, Math.min(logout, to) - Math.max(login, from)) / (double) HOUR_MILLIS;
    }

    private static double oneDecimal(double hours) {
        return Math.round(hours * 10.0) / 10.0;
    }

    public static GenericBuilder solvePlaytime(IAuxProtect plugin, List<DbEntry> entries, long startTimeMillis, long stopTimeMillis, String player, final boolean currentlyOnline) {
        final GenericBuilder message = new GenericBuilder(plugin);
        if (Math.ceil((stopTimeMillis - startTimeMillis) / (double) HOUR_MILLIS) - 1 > LIMIT_DAYS * 24) {
            message.append(Language.L.COMMAND__LOOKUP__PLAYTIME__TOOLONG.translate(LIMIT_DAYS));
            return message;
        }
        GenericComponent line = new GenericComponent(String.valueOf((char) 65293).repeat(6)).color(GenericTextColor.DARK_GRAY).strikethrough(true);
        message.append(line).append("  ").append(Language.L.COMMAND__LOOKUP__PLAYTIME__HEADER.translate(player, Language.getOptionalS(player))).append("  ").append(line);
        List<SessionRow> rows = new ArrayList<>();
        // Lookups return the newest row first.
        for (int i = entries.size() - 1; i >= 0; i--) {
            DbEntry entry = entries.get(i);
            if (entry.getAction() == EntryAction.SESSION) rows.add(new SessionRow(entry.getTime(), entry.getState()));
        }
        Playtime playtime = calculate(rows, startTimeMillis, stopTimeMillis, System.currentTimeMillis(), currentlyOnline, ZoneId.systemDefault());
        LocalDateTime startTime = playtime.firstHour();
        double[] counter = playtime.hours();
        message.builderBreak();

        DateTimeFormatter formatterDate = DateTimeFormatter.ofPattern("ddMMM");
        DateTimeFormatter formatterDateTime = DateTimeFormatter.ofPattern("ddMMM hh a");
        for (int i = 0; i < startTime.getHour(); i++) {
            message.append(new GenericComponent(BLOCK).color(GenericTextColor.BLACK));
        }
        double hourCount = 0;
        for (int i = 0; i < counter.length; i++) {
            LocalDateTime time = startTime.plusHours(i);
            double count = counter[i];
            message.append(new GenericComponent(BLOCK).hover(Language.L.COMMAND__LOOKUP__PLAYTIME__HOVER.translate(time.format(formatterDateTime), Math.round(count * 60.0))));
            if (count > 0.99) {
                message.color("#ffffff");
            } else if (count > 0.75) {
                message.color("#00ccff");
            } else if (count > 0.5) {
                message.color("#1ecb0d");
            } else if (count > 0.25) {
                message.color("#f9ff17");
            } else if (count > 0.001) {
                message.color("#c50000");
            } else {
                message.color("#4e0808");
            }
            hourCount += count;
            if (time.getHour() == 23) {
                message.append(" " + time.format(formatterDate)).color(GenericTextColor.BLUE);

                message.append(" (" + oneDecimal(hourCount) + "h)").color(GenericTextColor.GRAY);
                hourCount = 0;
                message.builderBreak();
            }
        }
        for (int i = counter.length; ; i++) {
            LocalDateTime time = startTime.plusHours(i);
            if (time.getHour() == 0) break;
            message.append(BLOCK + "").color(GenericTextColor.BLACK);
        }
        message.append(" " + startTime.plusHours(counter.length).format(formatterDate)).color(GenericTextColor.BLUE);
        message.append(" - (" + oneDecimal(hourCount) + "h)").color(GenericTextColor.GRAY);

        for (int i = 0; i < RECENT_DAYS.length; i++) {
            message.append("\n");
            message.append(RECENT_DAYS[i] + " days. ").color(GenericTextColor.BLUE);
            message.append(" - " + oneDecimal(playtime.recent()[i]) + "h").color(GenericTextColor.GRAY);
        }

        return message;
    }
}