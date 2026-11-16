package dev.heliosares.auxprotect.utils;

import org.bukkit.Bukkit;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses and compares Minecraft versions across both schemes:
 * <ul>
 *   <li>Legacy: {@code 1.MINOR.PATCH} (e.g. 1.21.1)</li>
 *   <li>New (2026+): {@code YY.DROP.HOTFIX} (e.g. 26.1, 26.1.2)</li>
 * </ul>
 * Comparison is numeric and component-wise, so any new-scheme version (major 26+)
 * sorts after every legacy version (major 1). Missing components count as 0,
 * so "1.21" == "1.21.0".
 */
public final class MinecraftVersion implements Comparable<MinecraftVersion> {

    // First "X.Y" or "X.Y.Z" in the string. Handles "1.21.4-R0.1-SNAPSHOT",
    // "26.1", "git-Paper-123 (MC: 1.21.4)" (if you pass the MC part), etc.
    private static final Pattern VERSION_PATTERN = Pattern.compile("(\\d+)\\.(\\d+)(?:\\.(\\d+))?");
    private static final Pattern MC_TAG_PATTERN = Pattern.compile("\\(MC: ([^)]+)\\)");

    private static volatile MinecraftVersion current;

    private final int major;
    private final int minor;
    private final int patch;

    public MinecraftVersion(int major, int minor, int patch) {
        if (major < 0 || minor < 0 || patch < 0) {
            throw new IllegalArgumentException("Version components must be non-negative");
        }
        this.major = major;
        this.minor = minor;
        this.patch = patch;
    }

    /**
     * Parses the first version-looking token in {@code input}.
     *
     * @throws IllegalArgumentException if no version is found
     */
    public static MinecraftVersion parse(String input) {
        Objects.requireNonNull(input, "input");
        Matcher m = VERSION_PATTERN.matcher(input);
        if (!m.find()) {
            throw new IllegalArgumentException("No Minecraft version found in: " + input);
        }
        int major = Integer.parseInt(m.group(1));
        int minor = Integer.parseInt(m.group(2));
        int patch = m.group(3) != null ? Integer.parseInt(m.group(3)) : 0;
        return new MinecraftVersion(major, minor, patch);
    }

    /**
     * The running server's Minecraft version, parsed once and cached.
     */
    public static MinecraftVersion current() {
        MinecraftVersion v = current;
        if (v == null) {
            synchronized (MinecraftVersion.class) {
                v = current;
                if (v == null) {
                    v = detect();
                    current = v;
                }
            }
        }
        return v;
    }

    private static MinecraftVersion detect() {
        return detect(Bukkit.getBukkitVersion(), Bukkit.getVersion());
    }

    /**
     * Package-private for testing.
     *
     * @param bukkitVersion value of {@code Bukkit.getBukkitVersion()}, e.g. "1.21.4-R0.1-SNAPSHOT"
     * @param serverVersion value of {@code Bukkit.getVersion()}, e.g. "git-Paper-123 (MC: 1.21.4)"
     */
    static MinecraftVersion detect(String bukkitVersion, String serverVersion) {
        if (bukkitVersion != null) {
            try {
                return parse(bukkitVersion);
            } catch (IllegalArgumentException ignored) {
                // fall through
            }
        }
        if (serverVersion != null) {
            Matcher m = MC_TAG_PATTERN.matcher(serverVersion);
            if (m.find()) {
                return parse(m.group(1));
            }
        }
        throw new IllegalStateException("Unable to detect server version from '"
                + bukkitVersion + "' / '" + serverVersion + "'");
    }

    // ---- Convenience checks against the running server ----

    /**
     * True if the server is running {@code version} or newer.
     */
    public static boolean serverIsAtLeast(String version) {
        return current().isAtLeast(parse(version));
    }

    /**
     * True if the server is running something strictly newer than {@code version}.
     */
    public static boolean serverIsAfter(String version) {
        return current().isAfter(parse(version));
    }

    /**
     * True if the server is running something strictly older than {@code version}.
     */
    public static boolean serverIsBefore(String version) {
        return current().isBefore(parse(version));
    }

    // ---- Instance comparisons ----

    /**
     * {@code this >= other}
     */
    public boolean isAtLeast(MinecraftVersion other) {
        return compareTo(other) >= 0;
    }

    public boolean isAtLeast(String other) {
        return isAtLeast(parse(other));
    }

    /**
     * {@code this > other} (strict)
     */
    public boolean isAfter(MinecraftVersion other) {
        return compareTo(other) > 0;
    }

    public boolean isAfter(String other) {
        return isAfter(parse(other));
    }

    /**
     * {@code this < other} (strict)
     */
    public boolean isBefore(MinecraftVersion other) {
        return compareTo(other) < 0;
    }

    public boolean isBefore(String other) {
        return isBefore(parse(other));
    }

    /**
     * True for the year-based scheme introduced in 2026 (26.x and later).
     */
    public boolean isYearBased() {
        return major >= 26;
    }

    @Override
    public int compareTo(MinecraftVersion o) {
        int c = Integer.compare(major, o.major);
        if (c != 0) return c;
        c = Integer.compare(minor, o.minor);
        if (c != 0) return c;
        return Integer.compare(patch, o.patch);
    }

    public int getMajor() {
        return major;
    }

    public int getMinor() {
        return minor;
    }

    public int getPatch() {
        return patch;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MinecraftVersion)) return false;
        MinecraftVersion that = (MinecraftVersion) o;
        return major == that.major && minor == that.minor && patch == that.patch;
    }

    @Override
    public int hashCode() {
        return Objects.hash(major, minor, patch);
    }

    @Override
    public String toString() {
        return patch == 0 ? major + "." + minor : major + "." + minor + "." + patch;
    }
}