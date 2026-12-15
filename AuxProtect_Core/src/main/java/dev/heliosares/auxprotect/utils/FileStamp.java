package dev.heliosares.auxprotect.utils;

import java.io.File;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Date-and-time stamps for dump and backup file names.
 */
public final class FileStamp {
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern STAMP = Pattern.compile("^(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2})(?:-\\d+)?$");

    private FileStamp() {
    }

    /**
     * Formats the local date and time as yyyy-MM-dd_HH-mm-ss.
     */
    public static String format(long epochMillis, ZoneId zone) {
        return FORMAT.format(java.time.Instant.ofEpochMilli(epochMillis).atZone(zone));
    }

    /**
     * Parses a stamp, optionally followed by a -N collision counter, to epoch millis; null when it is not one.
     */
    public static Long parse(String stamp, ZoneId zone) {
        if (stamp == null) return null;
        Matcher m = STAMP.matcher(stamp);
        if (!m.matches()) return null;
        try {
            return LocalDateTime.parse(m.group(1), FORMAT).atZone(zone).toInstant().toEpochMilli();
        } catch (java.time.DateTimeException e) {
            return null;
        }
    }

    /**
     * Returns the first of prefix+stamp+suffix, then -2, -3 and so on, that does not exist in the directory.
     */
    public static File unique(File directory, String prefix, String stamp, String suffix) {
        File file = new File(directory, prefix + stamp + suffix);
        for (int n = 2; file.exists(); n++) {
            file = new File(directory, prefix + stamp + "-" + n + suffix);
        }
        return file;
    }
}
