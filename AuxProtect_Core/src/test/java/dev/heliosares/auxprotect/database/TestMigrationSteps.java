package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Proves the step planner and the per-version step loop: which versions a database at {@code stored}
 * runs to reach {@code target}, and that a future step runs after step 20 inside the one
 * transaction. Versions 16-19 never shipped, so every start below 20 begins at the folded step 20.
 */
public class TestMigrationSteps {

    @After
    public void resetHooks() {
        MigrationManager.targetOverride = null;
        MigrationManager.extraActions.clear();
    }

    @Test
    public void stepsToRun_startsBelowFirstStep_onlyRunsStep20() {
        assertEquals(List.of(20), MigrationManager.stepsToRun(15, 20));
        assertEquals(List.of(20), MigrationManager.stepsToRun(19, 20));
    }

    @Test
    public void stepsToRun_atOrPastTarget_runsNothing() {
        assertEquals(List.of(), MigrationManager.stepsToRun(20, 20));
        assertEquals(List.of(), MigrationManager.stepsToRun(21, 20));
        assertEquals(List.of(), MigrationManager.stepsToRun(25, 20));
    }

    @Test
    public void stepsToRun_futureTarget_runsEveryStepFromTheFirst() {
        assertEquals(List.of(20, 21, 22), MigrationManager.stepsToRun(15, 22));
        assertEquals(List.of(20, 21, 22), MigrationManager.stepsToRun(19, 22));
    }

    @Test
    public void stepsToRun_futureTarget_runsOnlyStepsAfterAStoredVersion() {
        assertEquals(List.of(21, 22), MigrationManager.stepsToRun(20, 22));
        assertEquals(List.of(22), MigrationManager.stepsToRun(21, 22));
    }

    @Test
    public void v15RunsEveryStepUpToStep22() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        List<String> events = new ArrayList<>();
        MigrationManager.targetOverride = 22;
        MigrationManager.extraActions.put(22, new MigrationManager.MigrationAction(true,
                () -> events.add("pre22"), () -> events.add("post22")));

        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(22, TestMigration.readVersion(file));
            assertEquals(List.of("pre22", "post22"), events);
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals(List.of(20, 21, 22), lastVersions(connection, 3));
                assertEquals("step 20 must still do its work", MigrationFixtures.MAIN_ROWS,
                        TestMigration.count(connection, "SELECT COUNT(*) FROM auxprotect_main"));
                assertEquals(1, TestMigration.count(connection,
                        "SELECT COUNT(*) FROM auxprotect_uids WHERE value='uuid-alice'"));
            }
        }
    }

    @Test
    public void v21RunsOnlyStep22() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
            assertEquals("the upgrade from a fixture must land on the current target", 21,
                    MigrationManager.TARGET_DB_VERSION);
        }

        List<String> events = new ArrayList<>();
        MigrationManager.targetOverride = 22;
        MigrationManager.extraActions.put(22, new MigrationManager.MigrationAction(true,
                () -> events.add("pre22"), () -> events.add("post22")));
        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(22, TestMigration.readVersion(file));
            assertEquals(List.of("pre22", "post22"), events);
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals(List.of(21, 22), lastVersions(connection, 2));
                assertEquals("step 21 must not run a second time", 1, TestMigration.count(connection,
                        "SELECT COUNT(*) FROM auxprotect_version WHERE version=21"));
            }
        }

        File[] backups = file.getParentFile().listFiles((dir, name) ->
                name.startsWith(file.getName() + ".pre-v21-") && name.endsWith(".bak"));
        assertNotNull("the v21 to v22 run must back up first", backups);
        assertEquals(1, backups.length);
    }

    @Test
    public void v20RunsOnlyStep21() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        MigrationManager.targetOverride = 20;
        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(20, TestMigration.readVersion(file));
        }
        MigrationManager.targetOverride = null;

        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(21, TestMigration.readVersion(file));
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals(List.of(20, 21), lastVersions(connection, 2));
                assertEquals("step 20 must not run a second time", 1, TestMigration.count(connection,
                        "SELECT COUNT(*) FROM auxprotect_version WHERE version=20"));
            }
        }
    }

    @Test
    public void v20DatabaseOpenedAtV21_writesNoBackup() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "fresh.db");
        MigrationManager.targetOverride = 20;
        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(20, TestMigration.readVersion(file));
        }
        MigrationManager.targetOverride = null;
        assertEquals("a fresh v20 database must start with no pre-migration backup beside it",
                0, preMigrationBackups(file).length);

        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
        }

        assertEquals("step 21 changes nothing on SQLite, so it must not warrant a backup",
                0, preMigrationBackups(file).length);
    }

    @Test
    public void extraStepWithoutBackupFlag_writesNoBackup() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
        }

        List<String> events = new ArrayList<>();
        MigrationManager.targetOverride = 22;
        MigrationManager.extraActions.put(22, new MigrationManager.MigrationAction(true,
                () -> events.add("pre22"), () -> events.add("post22"), false));
        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(22, TestMigration.readVersion(file));
            assertEquals(List.of("pre22", "post22"), events);
        }

        assertEquals("a step that declines the backup must leave no copy of v21",
                0, backupsOf(file, 21).length);
    }

    @Test
    public void extraStepWithBackupFlag_writesOneBackup() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
        }

        MigrationManager.targetOverride = 22;
        MigrationManager.extraActions.put(22, new MigrationManager.MigrationAction(true,
                () -> {
                }, () -> {
                }, true));
        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(22, TestMigration.readVersion(file));
        }

        assertEquals("a step that asks for a backup must get exactly one copy",
                1, backupsOf(file, 21).length);
    }

    @Test
    public void widenBlobStatement_namesTheTableAndMediumBlob() {
        assertEquals("ALTER TABLE auxprotect_main MODIFY ablob MEDIUMBLOB",
                MigrationManager.widenBlobStatement("auxprotect_main"));
    }

    @Test
    public void widenBlobs_sqliteUpgrade_stampsStep21AndKeepsTheData() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();

        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals("the fixture must upgrade to the current target", 21,
                    MigrationManager.TARGET_DB_VERSION);
            assertEquals(21, TestMigration.readVersion(file));
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals(List.of(20, 21), lastVersions(connection, 2));
                assertEquals("step 21 must not touch the rows", MigrationFixtures.MAIN_ROWS,
                        TestMigration.count(connection, "SELECT COUNT(*) FROM auxprotect_main"));
            }
        }
    }

    @Test
    public void failingStep22RollsBackEarlierSteps() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        List<String> events = new ArrayList<>();
        MigrationManager.targetOverride = 22;
        MigrationManager.extraActions.put(22, new MigrationManager.MigrationAction(true,
                () -> events.add("pre22"), () -> {
                    events.add("post22");
                    throw new SQLException("injected");
                }));

        assertThrows(SQLException.class, () -> TestMigration.open(file));

        assertEquals("the whole run must roll back, step 20 included", 15, TestMigration.readVersion(file));
        assertEquals(List.of("pre22", "post22"), events);
        try (Connection connection = TestMigration.openConnection(file)) {
            assertTrue("the v15 uids schema must be restored",
                    TestMigration.hasColumn(connection, "auxprotect_uids", "uuid"));
            assertFalse("step 20's uid rewrite must be rolled back",
                    TestMigration.hasColumn(connection, "auxprotect_uids", "value"));
            if (TestMigration.tableExists(connection, MigrationManager.LOCK_TABLE)) {
                assertEquals("the lock must be released", 0, TestMigration.count(connection,
                        "SELECT COUNT(*) FROM " + MigrationManager.LOCK_TABLE));
            }
        }
    }

    @Test
    public void currentDatabaseRunsNoStep() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v19Clean();
        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals(List.of(20, 21), lastVersions(connection, 2));
            }
        }
    }

    /** Every pre-migration backup beside {@code file}, whatever version it was taken from. */
    private static File[] preMigrationBackups(File file) {
        return file.getParentFile().listFiles((dir, name) ->
                name.startsWith(file.getName() + ".pre-v") && name.endsWith(".bak"));
    }

    /** The pre-migration backups {@code file} took while stored at {@code version}. */
    private static File[] backupsOf(File file, int version) {
        return file.getParentFile().listFiles((dir, name) ->
                name.startsWith(file.getName() + ".pre-v" + version + "-") && name.endsWith(".bak"));
    }

    /** The last {@code count} version rows in insertion order. */
    private static List<Integer> lastVersions(Connection connection, int count) throws SQLException {
        List<Integer> versions = new ArrayList<>();
        try (var statement = connection.createStatement();
             var rs = statement.executeQuery("SELECT version FROM auxprotect_version ORDER BY rowid")) {
            while (rs.next()) {
                versions.add(rs.getInt(1));
            }
        }
        return versions.subList(Math.max(0, versions.size() - count), versions.size());
    }
}
