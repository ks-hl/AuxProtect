package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * Session rows from before the upgrade keep their address in data; the migration has to move it to
 * target_id or IP lookups miss them.
 */
public class TestSessionNormalization {

    private static final String BARE = "1.2.3.4";
    private static final String PREFIXED = "5.6.7.8";

    @Test
    public void sessionAddressesAreMovedIntoTargetId() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v19Clean();
        insertSessions(file);
        try (TestPlugin ignored = TestMigration.open(file)) {
            try (Connection connection = open(file)) {
                Map<Long, String> resolved = resolvedAddresses(connection);
                // The clean fixture already has one normalised session row.
                assertEquals(3, resolved.size());
                assertEquals(BARE, resolved.get(MigrationFixtures.INVDIFF_TIME * Snowflake.COUNTER_FACTOR + 500));
                assertEquals(PREFIXED, resolved.get(MigrationFixtures.INVDIFF_TIME * Snowflake.COUNTER_FACTOR + 501));
                assertEquals("data must be emptied", 0, count(connection,
                        "SELECT COUNT(*) FROM auxprotect_main WHERE action_id=5 AND data IS NOT NULL AND target_id IS NULL"));
            }
        }

        // A second start must be a no-op. The first plugin is closed first so that only one plugin
        // owns the AuxProtect API instance at a time.
        try (TestPlugin again = TestMigration.open(file)) {
            try (Connection connection = open(file)) {
                assertEquals(3, resolvedAddresses(connection).size());
                assertEquals("no rows may be added", 6, count(connection, "SELECT COUNT(*) FROM auxprotect_main"));
            }
        }
    }

    private static void insertSessions(File file) throws SQLException {
        try (Connection connection = open(file)) {
            for (int i = 0; i < 2; i++) {
                try (var statement = connection.prepareStatement("INSERT INTO auxprotect_main "
                        + "(time, uid, action_id, world_id, x, y, z, target_id, data) VALUES (?, 1, 5, 0, 0, 0, 0, NULL, ?)")) {
                    statement.setLong(1, MigrationFixtures.INVDIFF_TIME * Snowflake.COUNTER_FACTOR + 500 + i);
                    statement.setString(2, i == 0 ? BARE : "IP: " + PREFIXED);
                    statement.executeUpdate();
                }
            }
        }
    }

    /** time -> address of every session row whose target_id resolves to a uid. */
    private static Map<Long, String> resolvedAddresses(Connection connection) throws SQLException {
        Map<Long, String> out = new LinkedHashMap<>();
        try (var statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT m.time, u.value FROM auxprotect_main m "
                     + "JOIN auxprotect_uids u ON u.id=m.target_id WHERE m.action_id=5 ORDER BY m.time")) {
            while (rs.next()) {
                out.put(rs.getLong(1), rs.getString(2));
            }
        }
        return out;
    }

    private static int count(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            return rs.next() ? rs.getInt(1) : -1;
        }
    }

    private static Connection open(File file) throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
    }
}
