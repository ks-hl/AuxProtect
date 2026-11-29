package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.IAuxProtect;
import jakarta.annotation.Nullable;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConnection;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Takes, verifies and prunes the pre-migration backups of the SQLite database. The migration itself
 * is planned and run by {@link MigrationManager}; this class only guards what it copies.
 */
final class MigrationBackups {
    private final SQLManager sql;
    private final Connection connection;
    private final IAuxProtect plugin;
    private final int target;
    /** The backup this start wrote, if any; pruning never removes it. */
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
        File file = sql.getSqliteFile();
        // Read inside the read transaction the copy runs through, so the value cannot go stale
        // while the backup is being taken.
        int sourcePages = sql.query(connection, "PRAGMA page_count", rs -> rs.next() ? rs.getInt(1) : -1);
        if (sourcePages < 0) {
            throw new SQLException("Unable to read the page count of " + file + " before migrating to v"
                    + target + ". Refusing to migrate without a verified backup.");
        }
        // The online backup API overwrites an existing destination, so the epoch has to be fine
        // enough that two attempts in the same second get different names; otherwise the second
        // start would silently replace the first backup.
        File backup = new File(file.getAbsolutePath() + ".pre-v" + storedVersion + "-" + System.currentTimeMillis() + ".bak");
        writeBackup(connection, backup, sourcePages, target);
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
        List<File> expired = new ArrayList<>();
        if (retentionDays <= 0) return expired;
        File directory = databaseFile.getAbsoluteFile().getParentFile();
        File[] files = directory == null ? null : directory.listFiles();
        if (files == null) return expired;
        long cutoff = now - retentionDays * 86_400_000L;
        String prefix = databaseFile.getName() + ".pre-v";
        for (File file : files) {
            Long written = backupTimestamp(file.getName(), prefix);
            if (written == null || !file.isFile()) continue;
            if (written < cutoff) expired.add(file);
        }
        return expired;
    }

    /**
     * The epoch millis in a name of the form {@code <database file name>.pre-v<digits>-<millis>.bak},
     * or null when the name is anything else.
     */
    @Nullable
    private static Long backupTimestamp(String name, String prefix) {
        String suffix = ".bak";
        if (!name.startsWith(prefix) || !name.endsWith(suffix) || name.length() <= prefix.length() + suffix.length()) {
            return null;
        }
        String middle = name.substring(prefix.length(), name.length() - suffix.length());
        int dash = middle.indexOf('-');
        if (dash <= 0) return null;
        if (!allDigits(middle.substring(0, dash)) || !allDigits(middle.substring(dash + 1))) return null;
        try {
            return Long.parseLong(middle.substring(dash + 1));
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
     * open, which reads through the write-ahead log and needs no temporary space of its own.
     * Deletes the target on every failure and throws; nothing above this method rewraps it.
     */
    static void writeBackup(Connection source, File target, int sourcePages, int targetVersion) throws SQLException {
        // A failed copy can leave a zero byte or half written target behind; it must never be mistaken
        // for a backup. The flag keeps a verified copy, and every other exit - a result code, a
        // LinkageError, or a SQLException thrown out of unwrap or backup - deletes the target.
        boolean verified = false;
        try {
            int rc;
            try {
                rc = source.unwrap(SQLiteConnection.class).getDatabase()
                        .backup("main", target.getAbsolutePath(), null);
            } catch (LinkageError | ClassCastException e) {
                throw new SQLException("Unable to take a pre-migration backup of " + target
                        + ": the sqlite-jdbc driver loaded by this server does not expose the online backup API ("
                        + e + ", driver " + driverVersion(source) + "). Refusing to migrate without one.", e);
            }
            if (rc == 0) {
                if (MigrationManager.verificationHook != null) {
                    MigrationManager.verificationHook.accept(source);
                }
                verifyBackup(target, sourcePages, targetVersion);
                verified = true;
                return;
            }
            if (rc == 5 || rc == 6) {
                throw new SQLException("Refusing to migrate: SQLite refused to copy the database for the pre-migration"
                        + " backup (result code " + rc + ", SQLITE_BUSY or SQLITE_LOCKED). Something wrote through this"
                        + " connection earlier in prepare(), or another process is holding the database. The backup has"
                        + " to run before anything in prepare() writes.");
            }
            throw new SQLException("Unable to create a backup of " + target + " before migrating to v" + targetVersion
                    + ". Refusing to migrate without one: SQLite returned result code " + rc);
        } finally {
            if (!verified) {
                target.delete();
            }
        }
    }

    /** The driver version, or {@code "unknown"} when even that lookup fails on a broken connection. */
    private static String driverVersion(Connection source) {
        try {
            return source.getMetaData().getDriverVersion();
        } catch (SQLException ignored) {
            return "unknown";
        }
    }

    /**
     * Opens the copy read-only and proves it holds the same number of pages as the source and that
     * a quick check finds no corruption. A copy that fails is deleted along with its sidecars, and
     * the migration is refused.
     */
    static void verifyBackup(File target, int sourcePages, int targetVersion) throws SQLException {
        String reason = null;
        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);
        try (Connection check = DriverManager.getConnection("jdbc:sqlite:" + target.getAbsolutePath(), config.toProperties())) {
            List<String> pageRows = pragmaRows(check, "PRAGMA page_count");
            int pages = pageRows.isEmpty() ? -1 : Integer.parseInt(pageRows.get(0).trim());
            if (pages != sourcePages) {
                reason = "the backup has " + pages + " pages, the source had " + sourcePages;
            } else {
                IAuxProtect plugin = currentPlugin();
                if (plugin != null) {
                    plugin.info("Checking the pre-migration backup for corruption...");
                }
                List<String> checkRows = pragmaRows(check, "PRAGMA quick_check");
                if (checkRows.size() != 1 || !"ok".equals(checkRows.get(0).trim())) {
                    reason = "PRAGMA quick_check returned " + checkRows + " instead of a single ok row";
                }
            }
        } catch (SQLException | RuntimeException e) {
            reason = "the backup could not be opened or read: " + e.getMessage();
        }

        if (reason != null) {
            deleteQuietly(target);
            deleteSidecars(target);
            throw new SQLException("The backup at " + target + " does not match the database it was copied from,"
                    + " so it was deleted. Refusing to migrate to v" + targetVersion + " without one: " + reason);
        }
        // The copy keeps the source's WAL header, so opening it read-only leaves an empty -wal and
        // -shm beside it; the backup that stays on disk must be one self-contained file.
        deleteSidecars(target);
    }

    private static List<String> pragmaRows(Connection connection, String pragma) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(pragma)) {
            while (rs.next()) {
                rows.add(String.valueOf(rs.getString(1)));
            }
        }
        return rows;
    }

    private static void deleteSidecars(File target) {
        deleteQuietly(new File(target.getPath() + "-wal"));
        deleteQuietly(new File(target.getPath() + "-shm"));
        deleteQuietly(new File(target.getPath() + "-journal"));
    }

    private static void deleteQuietly(File file) {
        if (!file.delete() && file.exists()) {
            IAuxProtect plugin = currentPlugin();
            if (plugin != null) {
                plugin.warning("Unable to remove " + file.getAbsolutePath());
            }
        }
    }

    /**
     * The online backup path is static so it can be exercised without a manager; production always
     * has one, and the log lines are simply skipped when a test does not.
     */
    private static IAuxProtect currentPlugin() {
        SQLManager manager = SQLManager.getInstance();
        return manager == null ? null : manager.getPlugin();
    }
}
