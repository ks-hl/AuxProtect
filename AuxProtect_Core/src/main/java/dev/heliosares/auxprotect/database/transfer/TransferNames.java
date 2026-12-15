package dev.heliosares.auxprotect.database.transfer;

import java.io.File;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pure naming rules for the SQLite/MySQL transfer: file names typed by an admin, and the mapping
 * between the table names of a database that uses a configured prefix and the bare
 * {@code auxprotect_*} names SQLite uses.
 *
 * <p>Nothing here reads the database or consults {@link dev.heliosares.auxprotect.database.Table},
 * which resolves through the {@code SQLManager} singleton and would report the wrong prefix while a
 * temporary manager is installed.
 */
public final class TransferNames {
    public static final String CORE_PREFIX = "auxprotect_";
    /**
     * Created by {@link dev.heliosares.auxprotect.database.MigrationManager} under the configured
     * table prefix; never copied, because it is bookkeeping, not data.
     */
    public static final String LOCK_TABLE = "auxprotect_migration_lock";
    /**
     * Temporary tables left behind by an interrupted migration.
     */
    private static final String TEMP_SUFFIX = "_aptemp";
    /**
     * Tables every install fills by itself (one version row, one row per last-key). Their rows
     * must not be mistaken for data when deciding whether an import needs confirmation.
     */
    public static final String VERSION_TABLE = CORE_PREFIX + "version";
    public static final String LASTS_TABLE = CORE_PREFIX + "lasts";
    private static final Pattern FILE_NAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*$");

    private TransferNames() {
    }

    /**
     * Resolves a file name typed by an admin against the database folder.
     *
     * @throws IllegalArgumentException when the name is empty, is null, contains path separators,
     *                                  contains {@code ..}, or does not start with a letter or digit
     */
    public static File resolve(File databaseDir, String name) {
        if (name == null || name.isEmpty() || name.contains("..") || !FILE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid file name.");
        }
        if (name.indexOf('.') < 0) {
            name += ".db";
        }
        return new File(databaseDir, name);
    }

    /**
     * Whether a table seen in one of the databases belongs to AuxProtect and should be copied.
     */
    public static boolean isAuxProtectTable(String actualName, String prefix) {
        if (actualName == null) {
            return false;
        }
        String lower = actualName.toLowerCase(Locale.ROOT);
        String normalized = normalizePrefix(prefix).toLowerCase(Locale.ROOT);
        if (lower.equals(LOCK_TABLE) || lower.equals(normalized + LOCK_TABLE)) {
            return false;
        }
        if (!lower.startsWith(normalized + CORE_PREFIX)) {
            return false;
        }
        return !lower.endsWith(TEMP_SUFFIX);
    }

    /**
     * Whether a table only holds the bookkeeping rows a fresh install writes.
     */
    public static boolean isBookkeepingTable(String actualName, String prefix) {
        if (actualName == null) {
            return false;
        }
        String base = baseName(actualName, prefix);
        return base.equals(VERSION_TABLE) || base.equals(LASTS_TABLE);
    }

    /**
     * {@code srv1_auxprotect_main} with prefix {@code srv1_} becomes {@code auxprotect_main}.
     */
    public static String baseName(String actualName, String prefix) {
        String normalized = normalizePrefix(prefix);
        if (!normalized.isEmpty() && actualName.regionMatches(true, 0, normalized, 0, normalized.length())) {
            return actualName.substring(normalized.length()).toLowerCase(Locale.ROOT);
        }
        return actualName.toLowerCase(Locale.ROOT);
    }

    /**
     * The prefix plus a bare table name; the base name is lowercased, a null prefix means none.
     */
    public static String actualName(String baseName, String prefix) {
        return normalizePrefix(prefix) + baseName.toLowerCase(Locale.ROOT);
    }

    /**
     * The prefix rule {@code SQLManager} applies to its own table names: an empty value means no
     * prefix, spaces become underscores, and the result always ends with one.
     */
    public static String normalizePrefix(String prefix) {
        if (prefix == null || prefix.isEmpty()) {
            return "";
        }
        String out = prefix.replaceAll(" ", "_");
        if (!out.endsWith("_")) {
            out += "_";
        }
        return out;
    }
}
