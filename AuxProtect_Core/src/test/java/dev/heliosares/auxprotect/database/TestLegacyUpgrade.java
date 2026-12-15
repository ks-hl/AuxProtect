package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class TestLegacyUpgrade {

    @After
    public void clearHooks() {
        MigrationManager.failureHook = null;
    }

    private static Connection connect(File f) throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + f.getAbsolutePath());
    }

    private static long count(File f, String sql) throws SQLException {
        try (Connection c = connect(f); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static List<String> tableList(File f) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Connection c = connect(f); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT name, sql FROM sqlite_master ORDER BY name")) {
            while (rs.next()) out.add(rs.getString(1) + "|" + rs.getString(2));
        }
        return out;
    }

    @Test
    public void upgradesEveryOldLayoutToTheTarget() throws Exception {
        String[] names = {"v6", "v12", "v13", "v14"};
        int[] starts = {6, 12, 13, 14};
        for (int n = 0; n < names.length; n++) {
            File file = LegacyFixtures.sqlite(names[n], MigrationFixtures.newDirectory());
            long originalTime = count(file, "SELECT MAX(time) FROM auxprotect_version");
            try (TestPlugin plugin = TestMigration.open(file)) {
                assertEquals(names[n], MigrationManager.TARGET_DB_VERSION, plugin.getSqlManager().getVersion());
            }
            List<Integer> versions = new ArrayList<>();
            try (Connection c = connect(file); Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT version FROM auxprotect_version WHERE time > " + originalTime + " ORDER BY time")) {
                while (rs.next()) versions.add(rs.getInt(1));
                try (ResultSet ic = c.createStatement().executeQuery("PRAGMA integrity_check")) {
                    assertTrue(ic.next());
                    assertEquals("ok", ic.getString(1));
                }
            }
            assertEquals(names[n], MigrationManager.stepsToRun(starts[n], 22), versions);
            File[] backups = file.getParentFile().listFiles((d, name) ->
                    name.startsWith(file.getName() + ".pre-v") && name.endsWith(".bak"));
            assertNotNull(backups);
            String prefix = file.getName() + ".pre-v" + starts[n] + "-";
            assertTrue(names[n] + " backup", java.util.Arrays.stream(backups).anyMatch(b -> b.getName().startsWith(prefix)));
        }
    }

    @Test
    public void belowSchema6IsStillRefused() throws Exception {
        File file = LegacyFixtures.sqlite("v6", MigrationFixtures.newDirectory());
        try (Connection c = connect(file); Statement st = c.createStatement()) {
            st.execute("UPDATE auxprotect_version SET version=5");
        }
        List<String> before = tableList(file);
        assertThrows(Exception.class, () -> TestMigration.open(file));
        assertEquals(5, TestMigration.readVersion(file));
        assertEquals(before, tableList(file));
    }

    @Test
    public void schema15DoesNotRunTheShopConversion() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        try (Connection c = connect(file); Statement st = c.createStatement()) {
            st.execute("INSERT INTO auxprotect_main (time, uid, action_id, world_id, x, y, z, target_id, data) "
                    + "VALUES (1700000009000, 1, 9, 0, 0, 0, 0, 1, 'SGP, $1, QTY: 1')");
        }
        try (TestPlugin ignored = TestMigration.open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, ignored.getSqlManager().getVersion());
        }
        assertEquals(1, count(file, "SELECT COUNT(*) FROM auxprotect_main WHERE action_id=9"));
        assertEquals(0, count(file, "SELECT COUNT(*) FROM auxprotect_transactions"));
    }

    @Test
    public void failureInAnOldStepRollsBackAndKeepsTheBackup() throws Exception {
        File file = LegacyFixtures.sqlite("v6", MigrationFixtures.newDirectory());
        List<String> tablesBefore = tableList(file);
        int versionBefore = TestMigration.readVersion(file);
        long main = count(file, "SELECT COUNT(*) FROM auxprotect_main");
        long inventory = count(file, "SELECT COUNT(*) FROM auxprotect_inventory");
        long invblob = count(file, "SELECT COUNT(*) FROM auxprotect_invblob");
        assertEquals(6, versionBefore);

        MigrationManager.failureHook = () -> {
            throw new SQLException("boom");
        };
        assertThrows(Exception.class, () -> TestMigration.open(file));
        MigrationManager.failureHook = null;

        assertEquals(6, TestMigration.readVersion(file));
        assertEquals(tablesBefore, tableList(file));
        assertEquals(main, count(file, "SELECT COUNT(*) FROM auxprotect_main"));
        assertEquals(inventory, count(file, "SELECT COUNT(*) FROM auxprotect_inventory"));
        assertEquals(invblob, count(file, "SELECT COUNT(*) FROM auxprotect_invblob"));
        assertEquals(4, count(file, "SELECT COUNT(*) FROM auxprotect_main WHERE action_id IN (10, 11)"));
        try (Connection c = connect(file); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(auxprotect_invblob)")) {
            List<String> cols = new ArrayList<>();
            while (rs.next()) cols.add(rs.getString("name"));
            assertTrue(cols.toString(), cols.contains("time") && cols.contains("blob"));
        }
        File[] backups = file.getParentFile().listFiles((d, name) ->
                name.startsWith(file.getName() + ".pre-v6-") && name.endsWith(".bak"));
        assertNotNull(backups);
        assertTrue("a pre-v6 backup must sit beside the database", backups.length > 0);
        try (Connection c = connect(backups[0]); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA integrity_check")) {
            assertTrue(rs.next());
            assertEquals("ok", rs.getString(1));
        }

        try (TestPlugin plugin = TestMigration.open(file)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, plugin.getSqlManager().getVersion());
        }
        assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
    }
}
