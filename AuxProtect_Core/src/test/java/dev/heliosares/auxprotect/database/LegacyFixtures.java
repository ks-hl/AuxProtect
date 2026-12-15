package dev.heliosares.auxprotect.database;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Loads the real old-layout databases (and their two-hop reference results) from the test resources.
 */
public final class LegacyFixtures {
    private LegacyFixtures() {
    }

    /**
     * Copies the SQLite fixture {@code /legacy/sqlite/<name>.db} into the directory and returns the copy.
     */
    public static File sqlite(String name, File directory) throws IOException {
        File out = new File(directory, name + ".db");
        try (InputStream in = LegacyFixtures.class.getResourceAsStream("/legacy/sqlite/" + name + ".db")) {
            if (in == null) throw new IOException("Missing fixture " + name);
            Files.copy(in, out.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        return out;
    }

    /**
     * Returns the SQL statements (one per line) of {@code /legacy/mysql/<name>.sql}.
     */
    public static List<String> mysql(String name) throws IOException {
        try (InputStream in = LegacyFixtures.class.getResourceAsStream("/legacy/mysql/" + name + ".sql")) {
            if (in == null) throw new IOException("Missing fixture " + name);
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            List<String> lines = new ArrayList<>();
            for (String line : text.split("\n")) {
                if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                if (!line.isEmpty()) lines.add(line);
            }
            return lines;
        }
    }
}
