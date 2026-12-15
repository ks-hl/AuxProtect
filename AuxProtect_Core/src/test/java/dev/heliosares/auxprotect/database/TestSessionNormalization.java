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
                assertEquals(4, resolved.size());
                assertEquals("::1", resolved.get(MigrationFixtures.INVDIFF_TIME * Snowflake.COUNTER_FACTOR + 503));
                assertEquals("CANCELLED", string(connection, "SELECT data FROM auxprotect_main WHERE time="
                        + (MigrationFixtures.INVDIFF_TIME * Snowflake.COUNTER_FACTOR + 502)));
                assertEquals(1, count(connection, "SELECT COUNT(*) FROM auxprotect_main WHERE time="
                        + (MigrationFixtures.INVDIFF_TIME * Snowflake.COUNTER_FACTOR + 502)
                        + " AND (target_id IS NULL OR target_id<=0)"));
                assertEquals("CANCELLED must not become a uid", 0, count(connection,
                        "SELECT COUNT(*) FROM auxprotect_uids WHERE value='CANCELLED'"));
                assertEquals(BARE, resolved.get(MigrationFixtures.INVDIFF_TIME * Snowflake.COUNTER_FACTOR + 500));
                assertEquals(PREFIXED, resolved.get(MigrationFixtures.INVDIFF_TIME * Snowflake.COUNTER_FACTOR + 501));
                assertEquals("only the non-address data may remain", 1, count(connection,
                        "SELECT COUNT(*) FROM auxprotect_main WHERE action_id=5 AND data IS NOT NULL AND target_id IS NULL"));
            }
        }

        // A second start must be a no-op. The first plugin is closed first so that only one plugin
        // owns the AuxProtect API instance at a time.
        try (TestPlugin again = TestMigration.open(file)) {
            try (Connection connection = open(file)) {
                assertEquals(4, resolvedAddresses(connection).size());
                assertEquals("no rows may be added", 8, count(connection, "SELECT COUNT(*) FROM auxprotect_main"));
            }
        }
    }

    @Test
    public void moreThanOnePageOfSessionsIsMoved() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v19Clean();
        final long base = MigrationFixtures.INVDIFF_TIME * Snowflake.COUNTER_FACTOR + 10_000;
        try (Connection connection = open(file)) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("INSERT INTO auxprotect_main "
                    + "(time, uid, action_id, world_id, x, y, z, target_id, data) VALUES (?, 1, ?, 0, 0, 0, 0, NULL, ?)")) {
                for (int i = 0; i < 2500; i++) {
                    statement.setLong(1, base + i);
                    statement.setInt(2, 5);
                    statement.setString(3, "IP: 10.0." + (i / 250) + "." + (i % 250));
                    statement.executeUpdate();
                }
                for (int i = 0; i < 10; i++) {
                    statement.setLong(1, base + 3000 + i);
                    statement.setInt(2, 5);
                    statement.setString(3, "IP: ");
                    statement.executeUpdate();
                }
                for (int i = 0; i < 10; i++) {
                    statement.setLong(1, base + 4000 + i);
                    statement.setInt(2, 1);
                    statement.setString(3, "keep me");
                    statement.executeUpdate();
                }
            }
            connection.commit();
        }
        try (TestPlugin ignored = TestMigration.open(file)) {
            try (Connection connection = open(file)) {
                assertEquals("no unmoved session data remains", 0, count(connection,
                        "SELECT COUNT(*) FROM auxprotect_main WHERE action_id=5 AND (target_id IS NULL OR target_id<=0) AND data IS NOT NULL AND data<>''"));
                assertEquals("moved rows have a target", 2500, count(connection,
                        "SELECT COUNT(*) FROM auxprotect_main WHERE action_id=5 AND target_id>0 AND time >= " + base
                                + " AND time < " + (base + 2500)));
                assertEquals("other actions keep their data", 10, count(connection,
                        "SELECT COUNT(*) FROM auxprotect_main WHERE action_id=1 AND data='keep me'"));
            }
        }
    }

    private static String string(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private static void insertSessions(File file) throws SQLException {
        try (Connection connection = open(file)) {
            for (int i = 0; i < 4; i++) {
                try (var statement = connection.prepareStatement("INSERT INTO auxprotect_main "
                        + "(time, uid, action_id, world_id, x, y, z, target_id, data) VALUES (?, 1, 5, 0, 0, 0, 0, NULL, ?)")) {
                    statement.setLong(1, MigrationFixtures.INVDIFF_TIME * Snowflake.COUNTER_FACTOR + 500 + i);
                    statement.setString(2, i == 0 ? BARE : i == 1 ? "IP: " + PREFIXED : i == 2 ? "CANCELLED" : "IP: ::1");
                    statement.executeUpdate();
                }
            }
        }
    }

    /**
     * time -> address of every session row whose target_id resolves to a uid.
     */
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
