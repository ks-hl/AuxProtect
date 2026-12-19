package dev.heliosares.auxprotect.utils;

import jakarta.annotation.Nonnull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class UpdateChecker {

    /**
     * A newer release found in the feed: its version and the release page.
     */
    public record Update(String version, String url) {
    }

    /**
     * The GitHub Atom feed of AuxProtect's releases.
     */
    public static final String FEED = "https://github.com/ks-hl/AuxProtect/releases.atom";

    static final Pattern RELEASE_TAG = Pattern.compile("^v?\\d+(\\.\\d+)*(-(pre|rc)\\.?\\d+)?$", Pattern.CASE_INSENSITIVE);

    private static final Pattern RELEASE_LINK = Pattern.compile("href=\"([^\"]*/releases/tag/([^\"/?#]+))\"");

    static final int CONNECT_TIMEOUT_MS = 5000;
    static final int READ_TIMEOUT_MS = 5000;
    static final int MAX_FEED_BYTES = 1_048_576;

    /**
     * Whether a version is a release or pre-release that can be compared with the feed's tags.
     */
    public static boolean isCheckable(String version) {
        return version != null && RELEASE_TAG.matcher(version).matches();
    }

    /**
     * Picks the newest release in the feed that is newer than the running version, or a newer pre-release when running one.
     */
    static Optional<Update> pick(String feed, String running) {
        if (!isCheckable(running) || feed == null) return Optional.empty();
        List<Update> releases = new ArrayList<>();
        List<Update> preReleases = new ArrayList<>();
        Matcher link = RELEASE_LINK.matcher(feed);
        while (link.find()) {
            String tag = URLDecoder.decode(link.group(2), StandardCharsets.UTF_8);
            if (!RELEASE_TAG.matcher(tag).matches()) continue;
            String version = tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
            if (compareVersions(running, version) != 1) continue;
            Update update = new Update(version, link.group(1));
            if (version.contains("-")) preReleases.add(update);
            else releases.add(update);
        }
        Comparator<Update> byVersion = Comparator.comparing(u -> new Version(u.version()));
        if (!releases.isEmpty()) return releases.stream().max(byVersion);
        if (running.contains("-")) return preReleases.stream().max(byVersion);
        return Optional.empty();
    }

    /**
     * Downloads the feed and picks the update to offer.
     *
     * @throws IOException when the server does not answer 200 in time or the feed exceeds 1 MiB
     */
    static Optional<Update> fetch(URI feed, String running) throws IOException {
        if (!isCheckable(running)) return Optional.empty();
        HttpURLConnection connection = (HttpURLConnection) feed.toURL().openConnection();
        try {
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestProperty("User-Agent", "AuxProtect/" + running);
            connection.setRequestProperty("Accept", "application/atom+xml");
            int code = connection.getResponseCode();
            if (code != 200) throw new IOException("Update check got HTTP " + code);
            String body;
            try (InputStream in = connection.getInputStream()) {
                body = readLimited(in);
            }
            return pick(body, running);
        } finally {
            connection.disconnect();
        }
    }

    private static String readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > MAX_FEED_BYTES) throw new IOException("Update feed is larger than 1 MB");
            out.write(buffer, 0, read);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    /**
     * Checks AuxProtect's GitHub release feed for a newer version than the running one.
     */
    public static Optional<Update> check(String running) throws IOException {
        return fetch(URI.create(FEED), running);
    }

    private static final Pattern PRE_RELEASE_TAG = Pattern.compile("^(build|pre|rc)\\.?(\\d+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEVELOPMENT_BUILD = Pattern.compile("-build\\.?\\d+$", Pattern.CASE_INSENSITIVE);

    /**
     * @return -1 if ver1 is greater, 0 if equal, 1 if ver2 is greater
     */
    public static int compareVersions(String ver1, String ver2) {
        return new Version(ver2).compareTo(new Version(ver1));
    }

    /**
     * Whether the version ends in a build tag, such as 1.4-build.1.
     */
    public static boolean isDevelopmentBuild(String version) {
        return version != null && DEVELOPMENT_BUILD.matcher(version).find();
    }

    /**
     * A version ordered by its numbers, then build before pre before rc before the release.
     */
    public static class Version implements Comparable<Version> {
        private final List<Integer> core;
        private final int rank;
        private final int number;

        public Version(String versionString) {
            if (versionString.startsWith("v") || versionString.startsWith("V")) {
                versionString = versionString.substring(1);
            }
            String[] coreAndTag = versionString.split("-", 2);
            core = Arrays.stream(coreAndTag[0].split("\\.")).map(Version::parse).toList();

            Matcher tag = PRE_RELEASE_TAG.matcher(coreAndTag.length > 1 ? coreAndTag[1] : "");
            if (tag.matches()) {
                rank = switch (tag.group(1).toLowerCase(Locale.ROOT)) {
                    case "build" -> -3;
                    case "pre" -> -2;
                    default -> -1;
                };
                number = parse(tag.group(2));
            } else {
                rank = 0;
                number = 0;
            }
        }

        private static int parse(String part) {
            try {
                return Integer.parseInt(part);
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }

        @Override
        public int compareTo(@Nonnull Version other) {
            for (int i = 0; i < core.size() || i < other.core.size(); i++) {
                int partThis = i < core.size() ? core.get(i) : 0;
                int partOther = i < other.core.size() ? other.core.get(i) : 0;
                if (partThis != partOther) return Integer.compare(partThis, partOther);
            }
            if (rank != other.rank) return Integer.compare(rank, other.rank);
            return Integer.compare(number, other.number);
        }
    }
}
