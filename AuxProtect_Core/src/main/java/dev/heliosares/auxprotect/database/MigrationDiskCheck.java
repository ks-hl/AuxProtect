package dev.heliosares.auxprotect.database;

import jakarta.annotation.Nullable;

import java.util.Locale;

/**
 * Pure arithmetic and wording for the free-disk check before a SQLite upgrade.
 */
final class MigrationDiskCheck {
    private MigrationDiskCheck() {
    }

    /**
     * The free bytes an upgrade needs: 5 times the database, or 4 times when the backup is skipped.
     */
    static long requiredBytes(long databaseBytes, boolean backupSkipped) {
        return databaseBytes * (backupSkipped ? 4 : 5);
    }

    /**
     * Formats a byte count as GB with one decimal from 1 GB up, else whole MB (at least 1).
     */
    static String formatSize(long bytes) {
        if (bytes >= 1073741824L) {
            return String.format(Locale.ROOT, "%.1f GB", bytes / 1073741824.0);
        }
        return Math.max(1, Math.round(bytes / 1048576.0)) + " MB";
    }

    /**
     * The refusal text, or null when there is enough free space.
     */
    @Nullable
    static String refusal(long freeBytes, long databaseBytes, boolean backupSkipped, String folder) {
        if (freeBytes >= requiredBytes(databaseBytes, backupSkipped)) {
            return null;
        }
        String head = "Not enough free disk space to upgrade the database: " + formatSize(freeBytes) + " free in "
                + folder + ", about " + formatSize(requiredBytes(databaseBytes, backupSkipped))
                + " needed (the database is " + formatSize(databaseBytes) + "). ";
        if (backupSkipped) {
            return head + "Free up space. To upgrade anyway, set MigrationFreeSpaceCheck: false. Nothing was changed.";
        }
        return head + "Free up space, or set SkipMigrationBackup: true in config.yml if you have your own backup (then about "
                + formatSize(requiredBytes(databaseBytes, true)) + " is needed). To upgrade anyway, set MigrationFreeSpaceCheck: false. Nothing was changed.";
    }
}
