package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.IAuxProtect;
import jakarta.annotation.Nullable;
import org.sqlite.SQLiteConnection;

import java.io.File;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Takes and prunes the pre-migration backups of the SQLite database. The migration itself
 * is planned and run by {@link MigrationManager}.
 */
final class MigrationBackups {
    private final SQLManager sql;
    private final Connection connection;
    private final IAuxProtect plugin;
    private final int target;
    /**
     * The backup this start wrote, if any; pruning never removes it.
     */
    @Nullable
    private File lastBackup;

    MigrationBackups(SQLManager sql, Connection connection, IAuxProtect plugin, int target) {
        this.sql = sql;
        this.connection = connection;
        this.plugin = plugin;
        this.target = target;
    }

    void backup(int storedVersion) throws SQLException {
        if (sql.isMySQL()) {
            plugin.warning("MySQL: no automatic backup can be made before migrating to v" + target
                    + ". Make sure you have your own backup; this migration cannot be undone.");
            return;
        }
        if (plugin.getAPConfig() != null && plugin.getAPConfig().isSkipMigrationBackup()) {
            plugin.warning("Skipping the pre-migration backup because SkipMigrationBackup is true. Make sure you have your own backup; this migration cannot be undone.");
            return;
        }
        File file = sql.getSqliteFile();
        // The online backup API overwrites an existing destination, so the counter that unique()
        // adds when a name exists is what keeps a second attempt in the same second from
        // replacing the first backup.
        File backup = dev.heliosares.auxprotect.utils.FileStamp.unique(file.getAbsoluteFile().getParentFile(),
                file.getName() + ".pre-v" + storedVersion + "-",
                dev.heliosares.auxprotect.utils.FileStamp.format(System.currentTimeMillis(), java.time.ZoneId.systemDefault()), ".bak");
        try {
            writeBackup(connection, backup);
        } catch (SQLException e) {
            throw new SQLException("Refusing to migrate to v" + target + " without a backup: " + e.getMessage(), e);
        }
        lastBackup = backup;
        plugin.info("Created a pre-migration backup at " + backup.getAbsolutePath());
    }

    /**
     * Deletes every pre-migration backup of this database whose name says it is older than the
     * configured retention. Runs on every SQLite start, after this start's backup, and never fails
     * the start.
     */
    void pruneBackups() {
        try {
            if (sql.isMySQL()) return;
            File file = sql.getSqliteFile();
            if (file == null || plugin.getAPConfig() == null) return;
            int days = plugin.getAPConfig().getMigrationBackupRetentionDays();
            for (File backup : expiredBackups(file, System.currentTimeMillis(), days)) {
                if (backup.equals(lastBackup)) continue;
                if (backup.delete()) {
                    plugin.info("Deleted pre-migration backup " + backup.getAbsolutePath()
                            + " (older than " + days + " days)");
                } else if (backup.exists()) {
                    plugin.warning("Unable to delete the pre-migration backup " + backup.getAbsolutePath());
                }
            }
        } catch (RuntimeException e) {
            plugin.warning("Unable to prune old pre-migration backups: " + e);
        }
    }

    /**
     * The pre-migration backups of {@code databaseFile} whose name carries a timestamp more than
     * {@code retentionDays} days before {@code now}. The timestamp in the name is what counts, not
     * the file's modification time, which a copy or a restore rewrites. A retention of zero or less
     * keeps everything; files that are not this database's own backups are never selected.
     */
    static List<File> expiredBackups(File databaseFile, long now, int retentionDays) {
        return expiredBackups(databaseFile, now, retentionDays, java.time.ZoneId.systemDefault());
    }

    static List<File> expiredBackups(File databaseFile, long now, int retentionDays, java.time.ZoneId zone) {
        List<File> expired = new ArrayList<>();
        if (retentionDays <= 0) return expired;
        File directory = databaseFile.getAbsoluteFile().getParentFile();
        File[] files = directory == null ? null : directory.listFiles();
        if (files == null) return expired;
        long cutoff = now - retentionDays * 86_400_000L;
        String prefix = databaseFile.getName() + ".pre-v";
        for (File file : files) {
            Long written = backupTimestamp(file.getName(), prefix, zone);
            if (written == null || !file.isFile()) continue;
            if (written < cutoff) expired.add(file);
        }
        return expired;
    }

    /**
     * The time in a name of the form {@code <database file name>.pre-v<digits>-<millis>.bak} (earlier
     * builds) or {@code ...-<yyyy-MM-dd_HH-mm-ss>[-N].bak}, as epoch millis, or null for anything else.
     */
    @Nullable
    private static Long backupTimestamp(String name, String prefix, java.time.ZoneId zone) {
        String suffix = ".bak";
        if (!name.startsWith(prefix) || !name.endsWith(suffix) || name.length() <= prefix.length() + suffix.length()) {
            return null;
        }
        String middle = name.substring(prefix.length(), name.length() - suffix.length());
        int dash = middle.indexOf('-');
        if (dash <= 0) return null;
        String rest = middle.substring(dash + 1);
        if (!allDigits(middle.substring(0, dash))) return null;
        if (!allDigits(rest)) return dev.heliosares.auxprotect.utils.FileStamp.parse(rest, zone);
        try {
            return Long.parseLong(rest);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean allDigits(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) < '0' || value.charAt(i) > '9') return false;
        }
        return !value.isEmpty();
    }

    /**
     * Copies the database through SQLite's online backup API on the connection that is already
     * open, which reads through the write-ahead log. Deletes the target on failure and throws.
     */
    static void writeBackup(Connection source, File target) throws SQLException {
        boolean ok = false;
        try {
            int rc = source.unwrap(SQLiteConnection.class).getDatabase().backup("main", target.getAbsolutePath(), null);
            if (rc != 0) {
                throw new SQLException("Unable to back up the database to " + target + ": SQLite returned result code " + rc);
            }
            ok = true;
        } finally {
            if (!ok) {
                target.delete();
                new File(target.getPath() + "-journal").delete();
            }
        }
    }
}
