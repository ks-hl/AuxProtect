package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import dev.heliosares.auxprotect.utils.TimeUtil;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Startup auto-purge on SQLite: it must run after initialization, not inside the init transaction.
 */
public class TestAutoPurge {
    /**
     * Purges only auxprotect_main. Every other purgeable table is switched off: this core test schema
     * lacks the Spigot-only blob tables, so purging the inventory tables would fail for that reason.
     */
    static final String CONFIG = buildConfig();

    private static String buildConfig() {
        StringBuilder sb = new StringBuilder("AutoPurge:\n  Enabled: true\n  default: 180d\n  periodicity: 3d\n  Table:\n"
                + "    auxprotect_main: default\n");
        for (Table table : Table.values()) {
            if (table.canPurge() && table != Table.AUXPROTECT_MAIN) {
                sb.append("    ").append(table.getName()).append(": off\n");
            }
        }
        return sb.toString();
    }

    private static final long DAY = 86_400_000L;

    @Before
    public void setUp() {
        WarningPlugin.WARNINGS.clear();
        SQLManager.clearLastCacheForTests();
    }

    @After
    public void tearDown() {
        SQLManager.clearLastCacheForTests();
        SQLManager.autoPurgeFailureHook = null;
        SQLManager.vacuumStatementHook = null;
        for (Table table : Table.values()) {
            if (table.canPurge()) table.setAutoPurgeInterval(0);
        }
    }

    static long oldTime() {
        return (System.currentTimeMillis() - 200L * DAY) * Snowflake.COUNTER_FACTOR;
    }

    static long recentTime() {
        return (System.currentTimeMillis() - DAY) * Snowflake.COUNTER_FACTOR + 1;
    }

    static void insertMain(File file, long... times) throws Exception {
        try (Connection connection = TestMigration.openConnection(file)) {
            connection.setAutoCommit(false);
            try (PreparedStatement stmt = connection.prepareStatement(
                    "INSERT INTO auxprotect_main (time, uid, action_id) VALUES (?, 1, 128)")) {
                for (long time : times) {
                    stmt.setLong(1, time);
                    stmt.executeUpdate();
                }
            }
            connection.commit();
        }
    }

    static int countTime(File file, long time) throws Exception {
        try (Connection connection = TestMigration.openConnection(file)) {
            return TestMigration.count(connection, "SELECT COUNT(*) FROM auxprotect_main WHERE time = " + time);
        }
    }

    /**
     * Returns the stored value for the key, or 0 when it is NULL or absent.
     */
    static long lastValue(File file, int name) throws Exception {
        try (Connection connection = TestMigration.openConnection(file);
             ResultSet rs = connection.createStatement().executeQuery(
                     "SELECT value FROM auxprotect_lasts WHERE name=" + name)) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    @Test
    public void startup_withAutoPurgeOn_deletesOldRowsAndKeepsRecentOnes() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "autopurge-startup.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
        }
        long old = oldTime();
        long recent = recentTime();
        insertMain(file, old, recent);
        SQLManager.clearLastCacheForTests();

        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null, CONFIG)) {
            assertEquals("old row purged", 0, countTime(file, old));
            assertEquals("recent row kept", 1, countTime(file, recent));
            long stamped = lastValue(file, 1);
            assertTrue("auto-purge time recorded: " + stamped,
                    stamped > 0 && System.currentTimeMillis() - stamped < 60_000L);
        }
    }

    /**
     * A TestPlugin that records warning lines.
     */
    static class WarningPlugin extends TestPlugin {
        // static: warning() is called from the super constructor, before instance fields exist
        static final List<String> WARNINGS = new java.util.concurrent.CopyOnWriteArrayList<>();
        final List<String> warnings = WARNINGS;

        WarningPlugin(File file, String config) throws Exception {
            super(null, null, null, file, null, null, config);
        }

        @Override
        public void warning(String message) {
            WARNINGS.add(message);
            super.warning(message);
        }
    }

    @Test
    public void startup_oneTableFails_doesNotStampAndRetriesNextStart() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "autopurge-fail.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
        }
        long old = oldTime();
        insertMain(file, old, recentTime());
        SQLManager.clearLastCacheForTests();

        SQLManager.autoPurgeFailureHook = table -> table == Table.AUXPROTECT_MAIN;
        try (WarningPlugin plugin = new WarningPlugin(file, CONFIG)) {
            assertEquals("old row survives the failed purge", 1, countTime(file, old));
            assertTrue("not stamped", lastValue(file, 1) <= 0);
            assertTrue(plugin.warnings.toString(),
                    plugin.warnings.contains("Auto-purge did not finish; it will be retried at the next start."));
        }

        SQLManager.autoPurgeFailureHook = null;
        SQLManager.clearLastCacheForTests();
        WarningPlugin.WARNINGS.clear();
        try (WarningPlugin plugin = new WarningPlugin(file, CONFIG)) {
            assertEquals("old row purged on retry", 0, countTime(file, old));
            assertTrue("stamped after retry", lastValue(file, 1) > 0);
            assertTrue(plugin.warnings.toString(),
                    plugin.warnings.stream().noneMatch(w -> w.startsWith("Auto-purge did not finish")));
        }
    }

    @Test
    public void startup_purgedRecently_skips() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "autopurge-skip.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
        }
        insertMain(file, oldTime());
        SQLManager.clearLastCacheForTests();
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null, CONFIG)) {
        }
        long second = oldTime() + 1;
        insertMain(file, second);
        SQLManager.clearLastCacheForTests();
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null, CONFIG)) {
            assertEquals("purge skipped within the periodicity", 1, countTime(file, second));
        }
    }

    @Test
    public void startup_afterPurge_vacuumsSqliteAndStampsIt() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "autopurge-vacuum.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
        }
        insertMain(file, oldTime(), recentTime());
        SQLManager.clearLastCacheForTests();

        boolean[] fired = {false};
        SQLManager.vacuumStatementHook = () -> fired[0] = true;
        try (WarningPlugin plugin = new WarningPlugin(file, CONFIG)) {
            assertTrue("the VACUUM statement was reached", fired[0]);
            long stamped = lastValue(file, 2);
            assertTrue("vacuum time recorded: " + stamped,
                    stamped > 0 && System.currentTimeMillis() - stamped < 60_000L);
            assertTrue(plugin.warnings.toString(),
                    plugin.warnings.stream().noneMatch(w -> w.startsWith("Skipped the database vacuum")));
        }
    }

    @Test
    public void purge_timeLongerThanTheClock_keepsEveryRow() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "purge-huge.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            long old = oldTime();
            insertMain(file, old);
            for (long time : new long[]{TimeUtil.stringToMillis("9999999d"), Long.MAX_VALUE}) {
                assertEquals(0, plugin.getSqlManager().purge(Table.AUXPROTECT_MAIN, time));
                assertEquals("time " + time, 1, countTime(file, old));
            }
        }
    }

    @Test
    public void purge_twoWeeks_deletesOnlyOlderRows() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "purge-2w.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            long old = (System.currentTimeMillis() - 15 * DAY) * Snowflake.COUNTER_FACTOR;
            long kept = (System.currentTimeMillis() - 13 * DAY) * Snowflake.COUNTER_FACTOR;
            insertMain(file, old, kept);
            assertEquals(1, plugin.getSqlManager().purge(Table.AUXPROTECT_MAIN, TimeUtil.stringToMillis("2w")));
            assertEquals(0, countTime(file, old));
            assertEquals(1, countTime(file, kept));
        }
    }
}
