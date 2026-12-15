package dev.heliosares.auxprotect.utils;

import jakarta.annotation.Nonnull;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Scanner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class UpdateChecker {

    /**
     * <a href="https://www.spigotmc.org/wiki/creating-an-update-checker-that-checks-for-updates">Source</a>
     */
    public static String getVersion(int resourceId) throws IOException {
        try (InputStream inputStream = new URL("https://api.spigotmc.org/legacy/update.php?resource=" + resourceId).openStream(); Scanner scanner = new Scanner(inputStream)) {
            if (scanner.hasNext()) return scanner.next();
        }
        return null;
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
