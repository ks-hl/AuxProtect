package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Runs the real migration against the historical fixtures. Every test asserts that a single start
 * leaves the database at {@link MigrationManager#TARGET_DB_VERSION} with its data intact.
 */
public class TestMigration {

    @Test
    public void testV15UpgradesToTargetVersion() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        try (TestPlugin ignored = open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file));
            try (Connection connection = openConnection(file)) {
                assertEquals(MigrationFixtures.MAIN_ROWS, count(connection, "SELECT COUNT(*) FROM auxprotect_main"));
                assertEquals(MigrationFixtures.LONGTERM_ROWS, count(connection, "SELECT COUNT(*) FROM auxprotect_longterm"));
                assertEquals(MigrationFixtures.CHAT_ROWS, count(connection, "SELECT COUNT(*) FROM auxprotect_chat"));
                assertEquals(MigrationFixtures.INVDIFF_ROWS, count(connection, "SELECT COUNT(*) FROM auxprotect_invdiff"));

                for (String table : List.of("auxprotect_main", "auxprotect_longterm", "auxprotect_chat")) {
                    assertEquals("duplicate timestamps in " + table, 0, count(connection,
                            "SELECT COUNT(*) FROM (SELECT time FROM " + table + " GROUP BY time HAVING COUNT(*) > 1)"));
                }

                for (String table : List.of("auxprotect_main", "auxprotect_longterm", "auxprotect_chat", "auxprotect_invdiff")) {
                    assertEquals("unresolvable uid in " + table, 0, count(connection,
                            "SELECT COUNT(*) FROM " + table + " WHERE uid > 0 AND uid NOT IN (SELECT id FROM auxprotect_uids)"));
                    if (hasColumn(connection, table, "target_id")) {
                        assertEquals("unresolvable target_id in " + table, 0, count(connection,
                                "SELECT COUNT(*) FROM " + table + " WHERE target_id > 0 AND target_id NOT IN (SELECT id FROM auxprotect_uids)"));
                    }
                }

                assertMillisecondsPreserved(connection);

                assertEquals("the session address must resolve to a uid", 1, count(connection,
                        "SELECT COUNT(*) FROM auxprotect_main m JOIN auxprotect_uids u ON u.id=m.target_id "
                                + "WHERE m.action_id=5 AND u.value='" + MigrationFixtures.SESSION_ADDRESS + "'"));
                assertEquals("the chat body must move into data", 1, count(connection,
                        "SELECT COUNT(*) FROM auxprotect_chat WHERE data='" + MigrationFixtures.CHAT_MESSAGE + "'"));
                assertEquals("the longterm name must resolve to a uid", 1, count(connection,
                        "SELECT COUNT(*) FROM auxprotect_longterm l JOIN auxprotect_uids u ON u.id=l.target_id "
                                + "WHERE u.value='" + MigrationFixtures.LONGTERM_NAME + "'"));
            }
        }
    }

    @Test
    public void everyStartVersionFrom15To19UpgradesToV20() throws Exception {
        List<Map.Entry<String, File>> fixtures = new ArrayList<>();
        fixtures.add(Map.entry("v15.db", new MigrationFixtures(MigrationFixtures.newDirectory()).v15()));
        fixtures.add(Map.entry("v16.db", new MigrationFixtures(MigrationFixtures.newDirectory()).v16()));
        fixtures.add(Map.entry("v17.db", new MigrationFixtures(MigrationFixtures.newDirectory()).v17()));
        fixtures.add(Map.entry("v18.db", new MigrationFixtures(MigrationFixtures.newDirectory()).v18()));
        fixtures.add(Map.entry("v19clean.db", new MigrationFixtures(MigrationFixtures.newDirectory()).v19Clean()));

        for (Map.Entry<String, File> fixture : fixtures) {
            String name = fixture.getKey();
            File file = fixture.getValue();
            Map<String, Integer> first;
            try (TestPlugin ignored = open(file)) {
                assertEquals(name + ": stored version", MigrationManager.TARGET_DB_VERSION, readVersion(file));
                try (Connection connection = openConnection(file)) {
                    assertEquals(name + ": main rows", MigrationFixtures.MAIN_ROWS,
                            count(connection, "SELECT COUNT(*) FROM auxprotect_main"));
                    assertEquals(name + ": longterm rows", MigrationFixtures.LONGTERM_ROWS,
                            count(connection, "SELECT COUNT(*) FROM auxprotect_longterm"));
                    assertEquals(name + ": chat rows", MigrationFixtures.CHAT_ROWS,
                            count(connection, "SELECT COUNT(*) FROM auxprotect_chat"));
                    assertEquals(name + ": invdiff rows", MigrationFixtures.INVDIFF_ROWS,
                            count(connection, "SELECT COUNT(*) FROM auxprotect_invdiff"));

                    for (String table : List.of("auxprotect_main", "auxprotect_longterm", "auxprotect_chat")) {
                        assertEquals(name + ": duplicate timestamps in " + table, 0, count(connection,
                                "SELECT COUNT(*) FROM (SELECT time FROM " + table + " GROUP BY time HAVING COUNT(*) > 1)"));
                    }
                    for (String table : List.of("auxprotect_main", "auxprotect_longterm", "auxprotect_chat", "auxprotect_invdiff")) {
                        assertEquals(name + ": unresolvable uid in " + table, 0, count(connection,
                                "SELECT COUNT(*) FROM " + table + " WHERE uid > 0 AND uid NOT IN (SELECT id FROM auxprotect_uids)"));
                        if (hasColumn(connection, table, "target_id")) {
                            assertEquals(name + ": unresolvable target_id in " + table, 0, count(connection,
                                    "SELECT COUNT(*) FROM " + table + " WHERE target_id > 0 AND target_id NOT IN (SELECT id FROM auxprotect_uids)"));
                        }
                    }

                    assertMillisecondsPreserved(connection, name + ": ");

                    assertEquals(name + ": the session address must resolve to a uid", 1, count(connection,
                            "SELECT COUNT(*) FROM auxprotect_main m JOIN auxprotect_uids u ON u.id=m.target_id "
                                    + "WHERE m.action_id=5 AND u.value='" + MigrationFixtures.SESSION_ADDRESS + "'"));
                    assertEquals(name + ": the chat body must move into data", 1, count(connection,
                            "SELECT COUNT(*) FROM auxprotect_chat WHERE data='" + MigrationFixtures.CHAT_MESSAGE + "'"));
                    assertEquals(name + ": the longterm name must resolve to a uid", 1, count(connection,
                            "SELECT COUNT(*) FROM auxprotect_longterm l JOIN auxprotect_uids u ON u.id=l.target_id "
                                    + "WHERE u.value='" + MigrationFixtures.LONGTERM_NAME + "'"));
                }
                first = snapshot(file);
            }
            try (TestPlugin ignored = open(file)) {
                assertEquals(name + ": second run stored version", MigrationManager.TARGET_DB_VERSION, readVersion(file));
                assertEquals(name + ": a second run must not change anything", first, snapshot(file));
            }
        }
    }

    @Test
    public void testV19CleanUpgradesAndIsIdempotent() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v19Clean();
        Map<String, Integer> first;
        try (TestPlugin ignored = open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file));
            first = snapshot(file);
        }
        try (TestPlugin ignored = open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file));
            assertEquals("a second run must not change anything", first, snapshot(file));
        }
    }

    @Test
    public void testV19PartialUpgradesToTargetVersion() throws Exception {
        MigrationFixtures fixtures = new MigrationFixtures(MigrationFixtures.newDirectory());
        for (File file : new File[]{fixtures.v19PartialUids(), fixtures.v19PartialChat()}) {
            Map<String, Integer> first;
            try (TestPlugin ignored = open(file)) {
                assertEquals(file.getName(), MigrationManager.TARGET_DB_VERSION, readVersion(file));
                first = snapshot(file);
                try (Connection connection = openConnection(file)) {
                    assertEquals("chat must end up in data", 1, count(connection,
                            "SELECT COUNT(*) FROM auxprotect_chat WHERE data='" + MigrationFixtures.CHAT_MESSAGE + "'"));
                    assertEquals(0, count(connection,
                            "SELECT COUNT(*) FROM (SELECT time FROM auxprotect_main GROUP BY time HAVING COUNT(*) > 1)"));
                }
            }
            try (TestPlugin ignored = open(file)) {
                assertEquals(file.getName(), MigrationManager.TARGET_DB_VERSION, readVersion(file));
                assertEquals("a second run must not change anything", first, snapshot(file));
            }
        }
    }

    @Test
    public void failedRunKeepsVersionAndSurvivesARerun() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v19PartialUids();
        MigrationManager.failureHook = () -> {
            throw new SQLException("injected failure");
        };
        try {
            assertThrows(SQLException.class, () -> open(file));
        } finally {
            MigrationManager.failureHook = null;
        }

        assertEquals("a failed run must not stamp the new version", 19, readVersion(file));
        try (Connection connection = openConnection(file)) {
            assertTrue("the only copy of the uids must survive",
                    tableExists(connection, "auxprotect_uids_aptemp"));
            if (tableExists(connection, "auxprotect_migration_lock")) {
                assertEquals("the lock must be released", 0, count(connection, "SELECT COUNT(*) FROM auxprotect_migration_lock"));
            }
        }

        try (TestPlugin ignored = open(file)) {
            assertEquals("a rerun has to converge", MigrationManager.TARGET_DB_VERSION, readVersion(file));
            try (Connection connection = openConnection(file)) {
                assertTrue("the merge must drop the temporary table",
                        !tableExists(connection, "auxprotect_uids_aptemp"));
            }
        }
    }

    @Test
    public void v15MigrationBacksUpEveryRowAndTheStoredVersion() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        // The online backup rewrites the file, so it cannot be compared byte for byte. What it has
        // to preserve is the logical content the run started from.
        Map<String, Integer> before = snapshot(file);
        int versionBefore = readVersion(file);

        try (TestPlugin ignored = open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file));
        }

        File[] backups = file.getParentFile().listFiles((dir, name) ->
                name.startsWith(file.getName() + ".pre-v15-") && name.endsWith(".bak"));
        assertNotNull("a pre-v15 backup must sit beside the database", backups);
        assertEquals("one run writes exactly one backup", 1, backups.length);
        assertEquals("the backup must hold the row count every table had before the run",
                before, snapshot(backups[0]));
        assertEquals("the backup must keep the version the database was migrating from",
                versionBefore, readVersion(backups[0]));
        assertEquals(15, versionBefore);
    }

    @Test
    public void backupContainsRowsThatOnlyExistInTheWriteAheadLog() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        String marker = "wal-only-marker";
        long walTime = 1_600_000_000_000L;
        File wal = new File(file.getPath() + "-wal");

        try (Connection snapshotHolder = openConnection(file);
             Connection writer = openConnection(file)) {
            execute(snapshotHolder, "PRAGMA journal_mode=WAL");
            // Holding a read transaction from before the insert stops SQLite from checkpointing
            // those frames out of the WAL, which is the state a crash leaves the database in.
            snapshotHolder.setAutoCommit(false);
            count(snapshotHolder, "SELECT COUNT(*) FROM auxprotect_main");
            for (int i = 0; i < 5; i++) {
                execute(writer, "INSERT INTO auxprotect_main (time, uid, action_id, world_id, x, y, z, "
                                + "target_id, data) VALUES (?, 1, 128, 0, 0, 0, 0, -1, ?)",
                        walTime + i, marker + "-" + i);
            }
            assertTrue("the inserted rows have to sit in the WAL for this test to mean anything",
                    wal.isFile() && wal.length() > 0);

            try (TestPlugin ignored = open(file)) {
                assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file));
            }
            snapshotHolder.rollback();
        }

        File[] backups = file.getParentFile().listFiles((dir, name) ->
                name.startsWith(file.getName() + ".pre-v15-") && name.endsWith(".bak"));
        assertNotNull("a pre-v15 backup must sit beside the database", backups);
        assertEquals("one run writes exactly one backup", 1, backups.length);
        try (Connection backup = openConnection(backups[0])) {
            assertEquals("a file copy would miss these rows; the snapshot must not", 5,
                    count(backup, "SELECT COUNT(*) FROM auxprotect_main WHERE data LIKE '" + marker + "-%'"));
        }
    }

    @Test
    public void expiredBackups_selectsByTheTimestampInTheName() throws Exception {
        File directory = MigrationFixtures.newDirectory();
        File database = new File(directory, "database.db");
        long day = 86_400_000L;
        long now = 1_700_000_000_000L;
        File old = touch(directory, "database.db.pre-v15-" + (now - 31 * day) + ".bak");
        File fresh = touch(directory, "database.db.pre-v15-" + (now - 29 * day) + ".bak");
        File justNow = touch(directory, "database.db.pre-v21-" + now + ".bak");
        File otherDatabase = touch(directory, "other.db.pre-v15-" + (now - 40 * day) + ".bak");
        File nonMatching = touch(directory, "database.db.pre-v15-yesterday.bak");
        File unrelated = touch(directory, "database.db.backup");

        assertEquals("only a matching name with a timestamp older than the retention may expire",
                List.of(old.getName()), names(MigrationBackups.expiredBackups(database, now, 30)));
        assertEquals("a retention of zero keeps everything", List.of(),
                names(MigrationBackups.expiredBackups(database, now, 0)));
        assertEquals("a negative retention keeps everything", List.of(),
                names(MigrationBackups.expiredBackups(database, now, -1)));
        assertEquals("every matching name expires at a huge retention",
                List.of(fresh.getName(), justNow.getName(), old.getName()).stream().sorted().toList(),
                names(MigrationBackups.expiredBackups(database, now + 400L * day, 30)).stream().sorted().toList());
        assertTrue(nonMatching.isFile() && unrelated.isFile() && otherDatabase.isFile());
    }

    @Test
    public void startupDeletesExpiredPreMigrationBackupsAndKeepsFreshOnes() throws Exception {
        File directory = MigrationFixtures.newDirectory();
        File file = new File(directory, "database.db");
        String retention = "MigrationBackupRetentionDays: 30\n";
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null, retention)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file));
        }

        long day = 86_400_000L;
        long now = System.currentTimeMillis();
        File old = touch(directory, "database.db.pre-v15-" + (now - 31 * day) + ".bak");
        File recent = touch(directory, "database.db.pre-v15-" + (now - day) + ".bak");
        File justNow = touch(directory, "database.db.pre-v21-" + now + ".bak");

        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null, retention)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file));
        }

        assertTrue("a backup older than the retention must be gone", !old.exists());
        assertTrue("a backup inside the retention must survive", recent.isFile());
        assertTrue("a backup written just now must survive", justNow.isFile());
    }

    @Test
    public void startupWithoutRetentionKeyUsesTheThirtyDayDefault() throws Exception {
        File directory = MigrationFixtures.newDirectory();
        File file = new File(directory, "database.db");
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null, "")) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file));
        }

        long day = 86_400_000L;
        long now = System.currentTimeMillis();
        File old = touch(directory, "database.db.pre-v15-" + (now - 31 * day) + ".bak");
        File recent = touch(directory, "database.db.pre-v15-" + (now - day) + ".bak");

        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null, "")) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file));
        }

        assertTrue("the default retention is 30 days, so a 31-day-old backup must be gone", !old.exists());
        assertTrue("a backup inside the default retention must survive", recent.isFile());
    }

    @Test
    public void startupWithZeroRetentionKeepsExpiredBackups() throws Exception {
        File directory = MigrationFixtures.newDirectory();
        File file = new File(directory, "database.db");
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null,
                "MigrationBackupRetentionDays: 0\n")) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file));
        }

        File old = touch(directory, "database.db.pre-v15-" + (System.currentTimeMillis() - 400 * 86_400_000L) + ".bak");

        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null,
                "MigrationBackupRetentionDays: 0\n")) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file));
        }

        assertTrue("a retention of zero must keep an ancient backup", old.isFile());
    }

    @Test
    public void startsFromV16ToV19_addOneVersionRowPerPlannedStep() throws Exception {
        List<Map.Entry<String, File>> fixtures = new ArrayList<>();
        fixtures.add(Map.entry("v16.db", new MigrationFixtures(MigrationFixtures.newDirectory()).v16()));
        fixtures.add(Map.entry("v17.db", new MigrationFixtures(MigrationFixtures.newDirectory()).v17()));
        fixtures.add(Map.entry("v18.db", new MigrationFixtures(MigrationFixtures.newDirectory()).v18()));
        fixtures.add(Map.entry("v19clean.db", new MigrationFixtures(MigrationFixtures.newDirectory()).v19Clean()));

        for (Map.Entry<String, File> fixture : fixtures) {
            String name = fixture.getKey();
            File file = fixture.getValue();
            int before;
            try (Connection connection = openConnection(file)) {
                before = count(connection, "SELECT COUNT(*) FROM auxprotect_version");
            }
            try (TestPlugin ignored = open(file)) {
                assertEquals(name + ": stored version", MigrationManager.TARGET_DB_VERSION, readVersion(file));
            }
            try (Connection connection = openConnection(file)) {
                assertEquals(name + ": the planned steps 20, 21 and 22 each stamp once",
                        List.of(20, 21, 22), versionRowsFrom(connection, before));
            }
        }
    }

    @Test
    public void verifyBackup_refusalNamesThePassedTargetVersion() throws Exception {
        File target = new File(MigrationFixtures.newDirectory(), "truncated.bak");
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(new byte[100]);
        }
        SQLException thrown = assertThrows(SQLException.class, () -> MigrationBackups.verifyBackup(target, 10, 23));
        assertTrue("the refusal must name the version the migration goes to: " + thrown.getMessage(),
                thrown.getMessage().contains("Refusing to migrate to v23"));
    }

    @Test
    public void refusedBackupNamesTheOverriddenTargetVersion() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v19Clean();
        MigrationManager.targetOverride = 22;
        MigrationManager.extraActions.put(22, new MigrationManager.MigrationAction(true, () -> {
        }, () -> {
        }));
        MigrationManager.verificationHook = connection -> truncateTheFirstBackupOfAnyVersion(file);
        try {
            SQLException thrown = assertThrows(SQLException.class, () -> open(file));
            assertTrue("a refusal must not name TARGET_DB_VERSION when the run goes further: "
                            + thrown.getMessage(),
                    thrown.getMessage().contains("Refusing to migrate to v22"));
        } finally {
            MigrationManager.verificationHook = null;
        }
        assertEquals("a refused migration must not stamp the target", 19, readVersion(file));
    }

    /** Truncates the single backup beside {@code file}, whatever version its name says. */
    private static void truncateTheFirstBackupOfAnyVersion(File file) {
        File[] backups = backupsOfAnyVersion(file);
        if (backups == null || backups.length != 1) {
            throw new AssertionError("expected exactly one backup, found " + (backups == null ? 0 : backups.length));
        }
        try (FileOutputStream out = new FileOutputStream(backups[0], false)) {
            out.write(new byte[0]);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    /** Every pre-migration backup beside {@code file}, whatever version its name says. */
    private static File[] backupsOfAnyVersion(File file) {
        return file.getParentFile().listFiles((dir, name) ->
                name.startsWith(file.getName() + ".pre-v") && name.endsWith(".bak"));
    }

    private static List<Integer> versionRowsFrom(Connection connection, int alreadyThere) throws SQLException {
        List<Integer> versions = new ArrayList<>();
        try (var statement = connection.createStatement();
             var rs = statement.executeQuery("SELECT version FROM auxprotect_version ORDER BY rowid")) {
            while (rs.next()) {
                versions.add(rs.getInt(1));
            }
        }
        return versions.subList(Math.min(alreadyThere, versions.size()), versions.size());
    }

    @After
    public void resetMigrationHooks() {
        MigrationManager.targetOverride = null;
        MigrationManager.extraActions.clear();
    }

    private static File touch(File directory, String name) throws Exception {
        File file = new File(directory, name);
        assertTrue("unable to create " + name, file.createNewFile());
        return file;
    }

    private static List<String> names(List<File> files) {
        List<String> out = new ArrayList<>();
        for (File file : files) {
            out.add(file.getName());
        }
        return out;
    }

    @Test
    public void writeBackup_uncommittedWriteOnSource_throwsBusyMessage() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        File target = new File(file.getParentFile(), "uncommitted.bak");
        try (Connection connection = openConnection(file)) {
            connection.setAutoCommit(false);
            execute(connection, "INSERT INTO auxprotect_main (time, uid, action_id, world_id, x, y, z, "
                    + "target_id, data) VALUES (1, 1, 128, 0, 0, 0, 0, -1, 'uncommitted')");
            int pages = count(connection, "PRAGMA page_count");
            SQLException thrown = assertThrows(SQLException.class,
                    () -> MigrationBackups.writeBackup(connection, target, pages, MigrationManager.TARGET_DB_VERSION));
            assertTrue("the message must name the busy copy: " + thrown.getMessage(),
                    thrown.getMessage().contains("SQLite refused to copy the database"));
            assertTrue("the message must carry the result code: " + thrown.getMessage(),
                    thrown.getMessage().contains("result code 5"));
            connection.rollback();
        }
        assertTrue("a failed copy must not leave a file that looks like a backup", !target.exists());
        assertEquals("a refused backup must not change the stored version", 15, readVersion(file));
        assertEquals("a refused backup must not be mistaken for a pre-migration backup",
                0, backupFiles(file).length);
    }

    @Test
    public void writeBackup_successfulCopy_writesAFileBesideTheDatabase() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        File target = new File(file.getParentFile(), "good.bak");
        try (Connection connection = openConnection(file)) {
            int pages = count(connection, "PRAGMA page_count");
            MigrationBackups.writeBackup(connection, target, pages, MigrationManager.TARGET_DB_VERSION);
        }
        assertTrue("the copy must exist", target.isFile());
        assertTrue("the copy must not be empty", target.length() > 0);
    }

    @Test
    public void writeBackup_closedConnection_throwsAndLeavesNoTarget() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        File target = new File(file.getParentFile(), "closed.bak");
        Connection connection = openConnection(file);
        int pages = count(connection, "PRAGMA page_count");
        connection.close();
        SQLException thrown = assertThrows(SQLException.class, () -> MigrationBackups.writeBackup(
                connection, target, pages, MigrationManager.TARGET_DB_VERSION));
        assertTrue("the failure must be the closed database: " + thrown.getMessage(),
                thrown.getMessage().contains("closed"));
        assertTrue("a refused copy must not leave a file that looks like a backup", !target.exists());
    }

    @Test
    public void writeBackup_closedConnectionWithStaleTarget_deletesTheTarget() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        File target = new File(file.getParentFile(), "stale.bak");
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(new byte[] {1, 2, 3});
        }
        Connection connection = openConnection(file);
        int pages = count(connection, "PRAGMA page_count");
        connection.close();
        assertThrows(SQLException.class, () -> MigrationBackups.writeBackup(
                connection, target, pages, MigrationManager.TARGET_DB_VERSION));
        assertTrue("every exit that is not a verified success must delete the target", !target.exists());
    }

    @Test
    public void verifyBackup_pageCountMismatch_deletesFileAndThrows() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        File target = new File(file.getParentFile(), "mismatch.bak");
        try (Connection connection = openConnection(file)) {
            int pages = count(connection, "PRAGMA page_count");
            SQLException thrown = assertThrows(SQLException.class, () -> MigrationBackups.writeBackup(
                    connection, target, pages + 1, MigrationManager.TARGET_DB_VERSION));
            assertTrue("the message must refuse the migration: " + thrown.getMessage(),
                    thrown.getMessage().contains("does not match the database it was copied from"));
            assertTrue("the message must name both page counts: " + thrown.getMessage(),
                    thrown.getMessage().contains("the source had " + (pages + 1)));
        }
        assertTrue("the rejected backup must be deleted", !target.exists());
        assertTrue("its sidecars must be deleted", !new File(target.getPath() + "-wal").exists()
                && !new File(target.getPath() + "-shm").exists());
    }

    @Test
    public void verifyBackup_truncatedFile_deletesAndThrows() throws Exception {
        File target = new File(MigrationFixtures.newDirectory(), "truncated.bak");
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(new byte[100]);
        }
        SQLException thrown = assertThrows(SQLException.class, () -> MigrationBackups.verifyBackup(target, 10, MigrationManager.TARGET_DB_VERSION));
        assertTrue("a file that cannot be read must be refused: " + thrown.getMessage(),
                thrown.getMessage().contains("does not match the database it was copied from"));
        assertTrue("the unreadable backup must be deleted", !target.exists());
    }

    @Test
    public void migrationFailedVerification_leavesVersionAt15() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        MigrationManager.verificationHook = connection -> truncateTheBackup(file);
        try {
            assertThrows(SQLException.class, () -> open(file));
        } finally {
            MigrationManager.verificationHook = null;
        }
        assertEquals("a refused migration must not stamp the new version", 15, readVersion(file));
        assertEquals("a failed verification must leave no backup behind", 0, backupFiles(file).length);
    }

    @Test
    public void verifyBackup_matchingPageCountButCorruptPage_deletesAndThrows() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        File target = new File(file.getParentFile(), "corrupt.bak");
        int pages;
        int pageSize;
        try (Connection connection = openConnection(file)) {
            pages = count(connection, "PRAGMA page_count");
            pageSize = count(connection, "PRAGMA page_size");
            MigrationBackups.writeBackup(connection, target, pages, MigrationManager.TARGET_DB_VERSION);
        }
        assertTrue("the fixture needs a data page besides page 1", pages > 1);

        // Corrupt the cell pointer array at the start of the first data page: past the 100 byte
        // header of page 1, and never the last page, so the file keeps its size and page count.
        try (RandomAccessFile copy = new RandomAccessFile(target, "rw")) {
            copy.seek(pageSize + 8L);
            copy.write(new byte[16]);
        }

        try (Connection corrupted = openConnection(target)) {
            assertEquals("the corruption must not change the page count, or this would test that instead",
                    pages, count(corrupted, "PRAGMA page_count"));
        }

        SQLException thrown = assertThrows(SQLException.class, () -> MigrationBackups.verifyBackup(target, pages, MigrationManager.TARGET_DB_VERSION));
        assertTrue("the message must name quick_check: " + thrown.getMessage(),
                thrown.getMessage().contains("quick_check"));
        assertTrue("the rejected backup must be deleted", !target.exists());
    }

    @Test
    public void migration_verifiedBackup_leavesOneSelfContainedFile() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        int[] sourcePages = new int[1];
        boolean[] insideReadTransaction = new boolean[2];
        MigrationManager.verificationHook = connection -> {
            try {
                insideReadTransaction[0] = !connection.getAutoCommit();
                insideReadTransaction[1] = true;
            } catch (SQLException e) {
                throw new AssertionError(e);
            }
        };
        try (Connection probe = openConnection(file)) {
            sourcePages[0] = count(probe, "PRAGMA page_count");
        }
        try (TestPlugin ignored = open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file));
        } finally {
            MigrationManager.verificationHook = null;
        }

        assertTrue("the verification hook must have run", insideReadTransaction[1]);
        assertTrue("the copy must be taken inside the deferred read transaction", insideReadTransaction[0]);

        File[] backups = backupFiles(file);
        assertEquals("one run writes exactly one backup", 1, backups.length);
        assertEquals("nothing may sit beside the backup", 0,
                file.getParentFile().list((dir, name) -> name.startsWith(backups[0].getName() + "-")).length);

        try (Connection backup = openConnection(backups[0])) {
            assertEquals("the backup must have the source's page count",
                    sourcePages[0], count(backup, "PRAGMA page_count"));
            assertEquals("the backup must pass quick_check", List.of("ok"), quickCheckRows(backup));
        }
    }

    @Test
    public void committedLockRowAbortsWithTheStatementThatClearsIt() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        try (Connection connection = openConnection(file)) {
            execute(connection, "CREATE TABLE auxprotect_migration_lock (name varchar(64) PRIMARY KEY, acquired BIGINT)");
            execute(connection, "INSERT INTO auxprotect_migration_lock (name, acquired) VALUES ('migration', 1)");
        }

        SQLException thrown = assertThrows(SQLException.class, () -> open(file));
        assertTrue("the message must name the conflict: " + thrown.getMessage(),
                thrown.getMessage().contains("Another server is migrating"));
        assertTrue("the message must name the statement that clears the lock: " + thrown.getMessage(),
                thrown.getMessage().contains("DELETE FROM auxprotect_migration_lock WHERE name='migration'"));

        try (Connection connection = openConnection(file)) {
            assertEquals("this run did not own the lock, so it must survive",
                    1, count(connection, "SELECT COUNT(*) FROM auxprotect_migration_lock"));
        }
        assertEquals("a refused run must not stamp the new version", 15, readVersion(file));
    }

    @Test
    public void prefixedMigrationCreatesAndReleasesThePrefixedLockTable() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "prefixed.db");
        try (TestPlugin ignored = openPrefixed(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file, "srv_"));
        }
        try (Connection connection = openConnection(file)) {
            execute(connection, "DROP TABLE IF EXISTS srv_auxprotect_migration_lock");
            execute(connection, "DELETE FROM srv_auxprotect_version");
            execute(connection, "INSERT INTO srv_auxprotect_version (time, version) VALUES (?, 20)",
                    System.currentTimeMillis());
        }

        try (TestPlugin ignored = openPrefixed(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file, "srv_"));
        }

        try (Connection connection = openConnection(file)) {
            assertTrue("the lock table must carry the table prefix",
                    tableExists(connection, "srv_auxprotect_migration_lock"));
            assertEquals("the lock must be released", 0,
                    count(connection, "SELECT COUNT(*) FROM srv_auxprotect_migration_lock"));
            assertTrue("the unprefixed lock table must not be created in a prefixed database",
                    !tableExists(connection, "auxprotect_migration_lock"));
        }
    }

    @Test
    public void unprefixedLockRowDoesNotBlockAPrefixedDatabase() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "prefixed.db");
        try (TestPlugin ignored = openPrefixed(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file, "srv_"));
        }
        try (Connection connection = openConnection(file)) {
            execute(connection, "CREATE TABLE auxprotect_migration_lock (name varchar(64) PRIMARY KEY, acquired BIGINT)");
            execute(connection, "INSERT INTO auxprotect_migration_lock (name, acquired) VALUES ('migration', 1)");
            execute(connection, "DELETE FROM srv_auxprotect_version");
            execute(connection, "INSERT INTO srv_auxprotect_version (time, version) VALUES (?, 20)",
                    System.currentTimeMillis());
        }

        try (TestPlugin ignored = openPrefixed(file)) {
            assertEquals("a lock in another schema's table must not stop the migration",
                    MigrationManager.TARGET_DB_VERSION, readVersion(file, "srv_"));
        }

        try (Connection connection = openConnection(file)) {
            assertEquals("the unprefixed lock row must be left alone", 1,
                    count(connection, "SELECT COUNT(*) FROM auxprotect_migration_lock"));
            assertEquals("the prefixed lock must be released", 0,
                    count(connection, "SELECT COUNT(*) FROM srv_auxprotect_migration_lock"));
        }
    }

    @Test
    public void prefixedCommittedLockRowAbortsNamingThePrefixedTable() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "prefixed.db");
        try (TestPlugin ignored = openPrefixed(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, readVersion(file, "srv_"));
        }
        try (Connection connection = openConnection(file)) {
            execute(connection, "CREATE TABLE srv_auxprotect_migration_lock (name varchar(64) PRIMARY KEY, acquired BIGINT)");
            execute(connection, "INSERT INTO srv_auxprotect_migration_lock (name, acquired) VALUES ('migration', 1)");
            execute(connection, "DELETE FROM srv_auxprotect_version");
            execute(connection, "INSERT INTO srv_auxprotect_version (time, version) VALUES (?, 20)",
                    System.currentTimeMillis());
        }

        SQLException thrown = assertThrows(SQLException.class, () -> openPrefixed(file));
        assertTrue("the message must name the conflict: " + thrown.getMessage(),
                thrown.getMessage().contains("Another server is migrating"));
        assertTrue("the message must name the statement that clears the prefixed lock: " + thrown.getMessage(),
                thrown.getMessage().contains("DELETE FROM srv_auxprotect_migration_lock WHERE name='migration'"));

        try (Connection connection = openConnection(file)) {
            assertEquals("this run did not own the lock, so it must survive", 1,
                    count(connection, "SELECT COUNT(*) FROM srv_auxprotect_migration_lock"));
        }
        assertEquals("a refused run must not stamp the new version", 20, readVersion(file, "srv_"));
    }

    static TestPlugin open(File file) throws Exception {
        return new TestPlugin(null, null, null, file, null, null);
    }

    /** Opens a SQLite database whose every table carries the {@code srv_} prefix. */
    static TestPlugin openPrefixed(File file) throws Exception {
        return new TestPlugin(null, null, "srv_", file, null, null);
    }

    /** Every pre-migration backup the run left beside {@code file}, sidecars excluded. */
    static File[] backupFiles(File file) {
        return file.getParentFile().listFiles((dir, name) ->
                name.startsWith(file.getName() + ".pre-v15-") && name.endsWith(".bak"));
    }

    /** Truncates the single backup beside {@code file}, which is what a torn copy looks like. */
    static void truncateTheBackup(File file) {
        File[] backups = backupFiles(file);
        if (backups == null || backups.length != 1) {
            throw new AssertionError("expected exactly one backup, found " + (backups == null ? 0 : backups.length));
        }
        try (FileOutputStream out = new FileOutputStream(backups[0], false)) {
            out.write(new byte[0]);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    /** Every row quick_check returns; a healthy database returns exactly one, "ok". */
    static List<String> quickCheckRows(Connection connection) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (var statement = connection.createStatement(); ResultSet rs = statement.executeQuery("PRAGMA quick_check")) {
            while (rs.next()) {
                rows.add(rs.getString(1));
            }
        }
        return rows;
    }

    static Connection openConnection(File file) throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
    }

    static int readVersion(File file) throws SQLException {
        return readVersion(file, "");
    }

    static int readVersion(File file, String prefix) throws SQLException {
        try (Connection connection = openConnection(file);
             var statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT version FROM " + prefix + "auxprotect_version ORDER BY time DESC LIMIT 1")) {
            return rs.next() ? rs.getInt(1) : -1;
        }
    }

    static Map<String, Integer> snapshot(File file) throws SQLException {
        Map<String, Integer> out = new LinkedHashMap<>();
        try (Connection connection = openConnection(file)) {
            List<String> tables = new ArrayList<>();
            try (var statement = connection.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT name FROM sqlite_master WHERE type='table' "
                         + "AND name NOT LIKE 'sqlite_%' ORDER BY name")) {
                while (rs.next()) {
                    tables.add(rs.getString(1));
                }
            }
            for (String table : tables) {
                out.put(table, count(connection, "SELECT COUNT(*) FROM " + table));
            }
        }
        return out;
    }

    static int count(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            return rs.next() ? rs.getInt(1) : -1;
        }
    }

    static boolean tableExists(Connection connection, String table) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            statement.setString(1, table);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        }
    }

    static void execute(Connection connection, String sql, Object... args) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            statement.execute();
        }
    }

    static boolean hasColumn(Connection connection, String table, String column) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT 1 FROM pragma_table_info(?) WHERE name=?")) {
            statement.setString(1, table);
            statement.setString(2, column);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static void assertMillisecondsPreserved(Connection connection) throws SQLException {
        assertMillisecondsPreserved(connection, "");
    }

    private static void assertMillisecondsPreserved(Connection connection, String context) throws SQLException {
        for (long millisecond : MigrationFixtures.V15_MILLIS) {
            long low = millisecond * Snowflake.COUNTER_FACTOR;
            long high = low + Snowflake.COUNTER_FACTOR;
            int found = 0;
            for (String table : List.of("auxprotect_main", "auxprotect_longterm", "auxprotect_chat", "auxprotect_invdiff")) {
                found += count(connection, "SELECT COUNT(*) FROM " + table
                        + " WHERE time >= " + low + " AND time < " + high);
            }
            assertTrue(context + "no row left in millisecond " + millisecond, found > 0);
        }
    }
}
