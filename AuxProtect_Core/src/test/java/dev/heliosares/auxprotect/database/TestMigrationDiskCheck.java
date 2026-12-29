package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class TestMigrationDiskCheck {
    @After
    public void reset() {
        MigrationManager.freeSpaceOverride = null;
    }

    @Test
    public void formatSize_vectors_matchSpec() {
        assertEquals("4.4 GB", MigrationDiskCheck.formatSize(4724464026L));
        assertEquals("22.0 GB", MigrationDiskCheck.formatSize(23622320130L));
        assertEquals("17.6 GB", MigrationDiskCheck.formatSize(18897856104L));
        assertEquals("18.2 GB", MigrationDiskCheck.formatSize(19542101197L));
        assertEquals("1.0 GB", MigrationDiskCheck.formatSize(1073741824L));
        assertEquals("1024 MB", MigrationDiskCheck.formatSize(1073741823L));
        assertEquals("19 MB", MigrationDiskCheck.formatSize(20275200L));
        assertEquals("1 MB", MigrationDiskCheck.formatSize(500000L));
    }

    @Test
    public void formatSize_germanLocale_stillUsesDot() {
        Locale old = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);
            assertEquals("4.4 GB", MigrationDiskCheck.formatSize(4724464026L));
        } finally {
            Locale.setDefault(old);
        }
    }

    @Test
    public void requiredBytes_backupSetting_changesFactor() {
        assertEquals(5000L, MigrationDiskCheck.requiredBytes(1000, false));
        assertEquals(4000L, MigrationDiskCheck.requiredBytes(1000, true));
    }

    @Test
    public void refusal_withBackup_exactText() {
        assertEquals("Not enough free disk space to upgrade the database: 18.2 GB free in /srv/plugins/AuxProtect/database, about 22.0 GB needed (the database is 4.4 GB). Free up space, or set SkipMigrationBackup: true in config.yml if you have your own backup (then about 17.6 GB is needed). To upgrade anyway, set MigrationFreeSpaceCheck: false. Nothing was changed.",
                MigrationDiskCheck.refusal(19542101197L, 4724464026L, false, "/srv/plugins/AuxProtect/database"));
    }

    @Test
    public void refusal_boundaries() {
        assertEquals("Not enough free disk space to upgrade the database: 17.6 GB free in /d, about 17.6 GB needed (the database is 4.4 GB). Free up space. To upgrade anyway, set MigrationFreeSpaceCheck: false. Nothing was changed.",
                MigrationDiskCheck.refusal(18897856103L, 4724464026L, true, "/d"));
        assertNull(MigrationDiskCheck.refusal(18897856104L, 4724464026L, true, "/d"));
        assertNotNull(MigrationDiskCheck.refusal(18897856104L, 4724464026L, false, "/d"));
        assertNull(MigrationDiskCheck.refusal(23622320130L, 4724464026L, false, "/d"));
    }

    @Test
    public void upgrade_noFreeSpace_refusedBeforeAnyBackup() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        MigrationManager.freeSpaceOverride = f -> 0L;
        Exception e = assertThrows(Exception.class, () -> TestMigration.open(file));
        StartRefusedException refused = StartRefusedException.in(e);
        assertNotNull("a refusal in the cause chain", refused);
        assertTrue(refused.getMessage(), refused.getMessage().contains("Not enough free disk space to upgrade the database"));
        assertEquals(15, TestMigration.readVersion(file));
        assertEquals(0, TestMigration.backupFiles(file).length);
    }

    @Test
    public void upgrade_checkDisabled_upgradesAnyway() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        MigrationManager.freeSpaceOverride = f -> 0L;
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null, "MigrationFreeSpaceCheck: false\n")) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
        }
    }

    private static long databaseBytes(File file) throws Exception {
        try (Connection connection = TestMigration.openConnection(file)) {
            return MigrationManager.databaseBytes(connection);
        }
    }

    @Test
    public void upgrade_largeWriteAheadLog_isNotCounted() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        // The open connection keeps the log, which holds the same pages many times over.
        try (Connection holder = TestMigration.openConnection(file); Statement statement = holder.createStatement()) {
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("PRAGMA wal_autocheckpoint=0");
            for (int i = 0; i < 40; i++) statement.execute("PRAGMA user_version=" + i);
            assertTrue("setup: the log must be there", new File(file.getPath() + "-wal").length() > 40 * 4096);
            long bytes = MigrationManager.databaseBytes(holder);
            MigrationManager.freeSpaceOverride = f -> bytes * 5;
            try (TestPlugin ignored = TestMigration.open(file)) {
                assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
            }
        }
    }

    @Test
    public void upgrade_requirementFollowsBackupSetting() throws Exception {
        File skip = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        long dbSkip = databaseBytes(skip);
        MigrationManager.freeSpaceOverride = f -> dbSkip * 4;
        try (TestPlugin ignored = new TestPlugin(null, null, null, skip, null, null, "SkipMigrationBackup: true\n")) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(skip));
        }

        File four = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        long db4 = databaseBytes(four);
        MigrationManager.freeSpaceOverride = f -> db4 * 4;
        assertThrows(Exception.class, () -> TestMigration.open(four));
        assertEquals(15, TestMigration.readVersion(four));

        File five = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        long db5 = databaseBytes(five);
        MigrationManager.freeSpaceOverride = f -> db5 * 5;
        try (TestPlugin ignored = TestMigration.open(five)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(five));
        }
    }

    @Test
    public void upgrade_fromSchema21_checkNotApplied() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v21WithoutInvdiff();
        MigrationManager.freeSpaceOverride = f -> 0L;
        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
        }
    }
}
