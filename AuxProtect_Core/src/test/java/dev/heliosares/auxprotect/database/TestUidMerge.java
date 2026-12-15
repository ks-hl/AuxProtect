package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Duplicate uids are merged onto the lowest id and every reference follows.
 */
public class TestUidMerge {

    @Test
    public void duplicateUidsCollapseOntoTheLowestId() throws Exception {
        MigrationFixtures fixtures = new MigrationFixtures(MigrationFixtures.newDirectory());
        File file = fixtures.v19DuplicateUids();
        try (TestPlugin ignored = TestMigration.open(file)) {
            try (Connection connection = open(file)) {
                assertEquals(List.of("1=uuid-alice", "2=uuid-bob"), uids(connection));
                assertFalse("the renamed table must be gone", tableExists(connection, "auxprotect_uids_aptemp"));
                assertEquals("no reference may keep the merged id", 0,
                        count(connection, "SELECT COUNT(*) FROM auxprotect_main WHERE uid=5 OR target_id=5"));
                assertEquals("every main row now points at the canonical id", 2,
                        count(connection, "SELECT COUNT(*) FROM auxprotect_main WHERE uid=1"));
                assertEquals(1, count(connection, "SELECT COUNT(*) FROM auxprotect_longterm WHERE target_id=1"));
            }
        }
    }

    @Test
    public void pendingInventoryKeepsTheNewestRow() throws Exception {
        MigrationFixtures fixtures = new MigrationFixtures(MigrationFixtures.newDirectory());
        File file = fixtures.v19DuplicateUids();
        try (Connection connection = open(file)) {
            sql(connection, "CREATE TABLE auxprotect_userdata_pendinv (time BIGINT, uid INTEGER PRIMARY KEY, pending MEDIUMBLOB)");
            sql(connection, "INSERT INTO auxprotect_userdata_pendinv (time, uid, pending) VALUES (100, 1, NULL)");
            sql(connection, "INSERT INTO auxprotect_userdata_pendinv (time, uid, pending) VALUES (200, 5, NULL)");
        }
        try (TestPlugin ignored = TestMigration.open(file)) {
            try (Connection connection = open(file)) {
                assertEquals(1, count(connection, "SELECT COUNT(*) FROM auxprotect_userdata_pendinv"));
                assertEquals(1, count(connection, "SELECT COUNT(*) FROM auxprotect_userdata_pendinv "
                        + "WHERE uid=1 AND time=200"));
            }
        }
    }

    @Test
    public void aptempOnlyDatabaseCompletesTheUidMerge() throws Exception {
        MigrationFixtures fixtures = new MigrationFixtures(MigrationFixtures.newDirectory());
        File file = fixtures.v19PartialUids();
        try (TestPlugin ignored = TestMigration.open(file)) {
            try (Connection connection = open(file)) {
                List<String> uids = uids(connection);
                assertTrue(uids.toString(), uids.contains("1=uuid-alice"));
                assertTrue(uids.toString(), uids.contains("2=uuid-bob"));
                assertFalse("the temporary table must be gone", tableExists(connection, "auxprotect_uids_aptemp"));
                assertTrue(tableExists(connection, "auxprotect_uids"));
            }
        }
    }

    private static List<String> uids(Connection connection) throws SQLException {
        List<String> out = new ArrayList<>();
        try (var statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT id, value FROM auxprotect_uids ORDER BY id")) {
            while (rs.next()) {
                out.add(rs.getInt(1) + "=" + rs.getString(2));
            }
        }
        return out;
    }

    private static int count(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            return rs.next() ? rs.getInt(1) : -1;
        }
    }

    private static boolean tableExists(Connection connection, String table) throws SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            statement.setString(1, table);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static void sql(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static Connection open(File file) throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
    }
}
