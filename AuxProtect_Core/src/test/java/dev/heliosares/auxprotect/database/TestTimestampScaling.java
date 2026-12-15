package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;

import static org.junit.Assert.assertEquals;

/**
 * Timestamps are scaled exactly once, into the snowflake domain everything else uses.
 */
public class TestTimestampScaling {

    @Test
    public void scalingIsAppliedOnce() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "scaling.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            SQLManager sql = plugin.getSqlManager();
            final long unscaled = 1_600_000_000_000L;
            final long scaled = unscaled * Snowflake.COUNTER_FACTOR;

            sql.execute(connection -> {
                sql.execute(connection, "INSERT INTO " + Table.AUXPROTECT_MAIN
                        + " (time, uid, action_id, world_id, x, y, z, target_id, data) VALUES (?, 1, 128, 0, 0, 0, 0, -1, NULL)", unscaled);
                return null;
            }, 30000L);

            sql.execute(connection -> {
                MigrationManager migration = new MigrationManager(sql, connection, plugin);
                migration.preMigrate();
                assertEquals(1, countWithTime(connection, scaled));
                assertEquals(0, countWithTime(connection, unscaled));

                migration.preMigrate();
                assertEquals("a second run must not scale again", 1, countWithTime(connection, scaled));
                assertEquals(0, countWithTime(connection, scaled * Snowflake.COUNTER_FACTOR));
                return null;
            }, 30000L);
        }
    }

    private static int countWithTime(Connection connection, long time) throws java.sql.SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM " + Table.AUXPROTECT_MAIN + " WHERE time=?")) {
            statement.setLong(1, time);
            try (var rs = statement.executeQuery()) {
                return rs.next() ? rs.getInt(1) : -1;
            }
        }
    }
}
