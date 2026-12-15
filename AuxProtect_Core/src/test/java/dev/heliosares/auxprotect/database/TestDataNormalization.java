package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;

import static org.junit.Assert.assertEquals;

/**
 * The optional MigrateDataNormalization patch: off by default, runs once when enabled, and records
 * completion in auxprotect_migration_tasks so later starts skip it.
 */
public class TestDataNormalization {

    private static final long FIRST_TIME = 1700000009000L * Snowflake.COUNTER_FACTOR;
    private static final long SECOND_TIME = 1700000010000L * Snowflake.COUNTER_FACTOR;
    private static final String ENABLED = "MigrateDataNormalization: true\n";

    @Test
    public void disabledByDefault() throws Exception {
        File file = migratedV20();
        insertSession(file, FIRST_TIME, "IP: 9.9.9.9");

        try (TestPlugin ignored = TestMigration.open(file)) {
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals("the row must be untouched", 1, TestMigration.count(connection,
                        "SELECT COUNT(*) FROM auxprotect_main WHERE action_id=5 AND data='IP: 9.9.9.9' "
                                + "AND (target_id IS NULL OR target_id=0)"));
                assertEquals("the disabled task must not be recorded", 0, TestMigration.count(connection,
                        "SELECT COUNT(*) FROM auxprotect_migration_tasks"));
            }
        }
    }

    @Test
    public void runsOnceWhenEnabled() throws Exception {
        File file = migratedV20();
        insertSession(file, FIRST_TIME, "IP: 9.9.9.9");

        try (TestPlugin ignored = enabled(file)) {
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals("the address must move to target_id", 1, TestMigration.count(connection,
                        "SELECT COUNT(*) FROM auxprotect_main m JOIN auxprotect_uids u ON u.id=m.target_id "
                                + "WHERE m.action_id=5 AND u.value='9.9.9.9'"));
                assertEquals("the data column must be cleared", 1, TestMigration.count(connection,
                        "SELECT COUNT(*) FROM auxprotect_main WHERE time=" + FIRST_TIME + " AND data IS NULL"));
                assertEquals("the task must be recorded once", 1, TestMigration.count(connection,
                        "SELECT COUNT(*) FROM auxprotect_migration_tasks"));
            }
        }

        insertSession(file, SECOND_TIME, "IP: 8.8.8.8");
        try (TestPlugin ignored = enabled(file)) {
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals("a recorded task must be skipped", 1, TestMigration.count(connection,
                        "SELECT COUNT(*) FROM auxprotect_main WHERE time=" + SECOND_TIME + " AND data='IP: 8.8.8.8'"));
                assertEquals("the skip must not add another task row", 1, TestMigration.count(connection,
                        "SELECT COUNT(*) FROM auxprotect_migration_tasks"));
            }
        }
    }

    @Test
    public void spamRowsWithAHistoryActionAreLeftAlone() throws Exception {
        File file = migratedV20();
        insertSpam(file, FIRST_TIME, "IP: 7.7.7.7");

        try (TestPlugin ignored = enabled(file)) {
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals("the task no longer rewrites spam rows", 1, TestMigration.count(connection,
                        "SELECT COUNT(*) FROM auxprotect_spam WHERE action_id=5 AND data='IP: 7.7.7.7' "
                                + "AND target_id IS NULL"));
                assertEquals("the task must not build a spam data index", 0, TestMigration.count(connection,
                        "SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND name='idx_auxprotect_spam_data'"));
            }
        }
    }

    private static void insertSpam(File file, long time, String data) throws Exception {
        try (Connection connection = TestMigration.openConnection(file)) {
            TestMigration.execute(connection, "INSERT INTO auxprotect_spam "
                            + "(time, uid, action_id, world_id, x, y, z, target_id, data) VALUES (?, 1, 5, 0, 0, 0, 0, NULL, ?)",
                    time, data);
        }
    }

    private static File migratedV20() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
        }
        return file;
    }

    private static TestPlugin enabled(File file) throws Exception {
        return new TestPlugin(null, null, null, file, null, null, ENABLED);
    }

    private static void insertSession(File file, long time, String data) throws Exception {
        try (Connection connection = TestMigration.openConnection(file)) {
            TestMigration.execute(connection, "INSERT INTO auxprotect_main "
                            + "(time, uid, action_id, world_id, x, y, z, target_id, data) VALUES (?, 1, 5, 0, 0, 0, 0, NULL, ?)",
                    time, data);
        }
    }
}
