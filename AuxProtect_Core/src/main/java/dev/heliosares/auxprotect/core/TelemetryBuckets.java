package dev.heliosares.auxprotect.core;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns raw telemetry values into the coarse chart labels reported to bStats.
 */
public final class TelemetryBuckets {
    private static final long DAY = 86_400_000L;
    private static final Pattern MAJOR_MINOR = Pattern.compile("^(\\d+)\\.(\\d+)");
    private static final Set<String> LANGUAGES = Set.of("en-us", "de-de", "es-es", "fr-fr", "ja-jp", "pt-br", "pt-pt", "ru-ru", "zh-cn");

    private static final Set<String> LEGACY_HOOKS = Set.of("auctionhouse", "chestshop", "dynamicshop", "economyshopgui", "essentials", "jobs", "playerauctions", "shopguiplus", "towny", "vault");

    private TelemetryBuckets() {
    }

    /**
     * Returns the bStats chart ID for a hook plugin name as passed to Telemetry.reportHook.
     * The legacy IDs exist on bstats.org and cannot be renamed without losing data from old servers;
     * new hooks must get IDs of letters, digits and underscores only.
     */
    public static String hookChartId(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (LEGACY_HOOKS.contains(lower)) return "hook-" + lower;
        return "hook" + name.replaceAll("[^A-Za-z0-9_]", "");
    }

    /**
     * The database server type with its major.minor version as the drill-down.
     */
    public record DatabaseServer(String type, String version) {
        /**
         * Returns the type and version joined by a space.
         */
        public String label() {
            return type + " " + version;
        }
    }

    /**
     * Returns the row-count bucket label.
     */
    public static String rows(long count, boolean skipped) {
        if (skipped) return "Not counted";
        if (count < 1_000_000L) return "Under 1M";
        if (count < 10_000_000L) return "1M-10M";
        if (count < 100_000_000L) return "10M-100M";
        if (count < 1_000_000_000L) return "100M-1B";
        return "Over 1B";
    }

    /**
     * Returns the AutoPurge default retention bucket label.
     */
    public static String autoPurge(boolean enabled, long defaultMillis, boolean perTable) {
        if (!enabled) return "Off";
        if (defaultMillis <= 0) return perTable ? "Per table only" : "Off";
        long days = defaultMillis / DAY;
        if (days < 30) return "Under 30d";
        if (days < 90) return "30-89d";
        if (days < 180) return "90-179d";
        if (days == 180) return "180d";
        if (days < 365) return "181-364d";
        return "365d or more";
    }

    /**
     * Classifies the database server from the driver's version string.
     */
    public static DatabaseServer databaseServer(boolean mysql, String rawVersion) {
        boolean maria = mysql && rawVersion != null && rawVersion.toLowerCase(Locale.ROOT).contains("mariadb");
        String type = !mysql ? "SQLite" : maria ? "MariaDB" : "MySQL";
        String version = "Unknown";
        if (rawVersion != null) {
            String v = rawVersion;
            if (maria && v.startsWith("5.5.5-")) v = v.substring(6);
            Matcher m = MAJOR_MINOR.matcher(v);
            if (m.find()) version = m.group(1) + "." + m.group(2);
        }
        return new DatabaseServer(type, version);
    }

    /**
     * Returns the locale if it is a bundled one, otherwise "Other".
     */
    public static String language(String locale) {
        if (locale == null) return "Other";
        String l = locale.toLowerCase(Locale.ROOT);
        return LANGUAGES.contains(l) ? l : "Other";
    }

    /**
     * Returns the median of the samples in milliseconds, or -1 when there are none.
     */
    public static double medianMillis(long[] nanos) {
        if (nanos == null || nanos.length == 0) return -1;
        long[] sorted = nanos.clone();
        java.util.Arrays.sort(sorted);
        int n = sorted.length;
        double middle = n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0;
        return middle / 1_000_000.0;
    }

    /**
     * Returns the median and maximum round-trip time for the dump, or "unavailable".
     */
    public static String latencyLine(long[] nanos) {
        if (nanos == null || nanos.length == 0) return "unavailable";
        long max = 0;
        for (long v : nanos) max = Math.max(max, v);
        int n = nanos.length;
        return String.format(Locale.ROOT, "median %.1f ms, max %.1f ms (%d round trip%s)",
                medianMillis(nanos), max / 1_000_000.0, n, n == 1 ? "" : "s");
    }

    /**
     * Returns the latency bucket label, or null when there are no samples.
     */
    public static String latency(long[] nanos) {
        if (nanos == null || nanos.length == 0) return null;
        double median = medianMillis(nanos);
        if (median < 1) return "Under 1 ms";
        if (median < 5) return "1-5 ms";
        if (median < 20) return "5-20 ms";
        return "Over 20 ms";
    }
}
