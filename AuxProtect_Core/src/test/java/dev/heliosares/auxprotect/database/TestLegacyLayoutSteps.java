package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.database.migrations.MigrationContext;
import dev.heliosares.auxprotect.database.migrations.MigrationStep;
import dev.heliosares.auxprotect.database.migrations.Step10LastsColumn;
import dev.heliosares.auxprotect.database.migrations.Step11PositionIncrement;
import dev.heliosares.auxprotect.database.migrations.Step12BucketRows;
import dev.heliosares.auxprotect.database.migrations.Step7InvDiffBlobHash;
import dev.heliosares.auxprotect.database.migrations.Step8LegacyBlobLayout;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TestLegacyLayoutSteps {

    private static Connection open(File file) throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
    }

    private static void run(File db, MigrationStep... steps) throws Exception {
        File dir = db.getParentFile();
        try (TestPlugin plugin = new TestPlugin(null, null, null, new File(dir, "unrelated.db"), null, null);
             Connection c = open(db)) {
            MigrationContext ctx = new MigrationContext(plugin.getSqlManager(), c, plugin);
            for (MigrationStep s : steps) s.preTable(ctx);
        }
    }

    private static void exec(File db, String sql) throws SQLException {
        try (Connection c = open(db); Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private static long count(File db, String sql) throws SQLException {
        try (Connection c = open(db); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static Set<String> columns(File db, String table) throws SQLException {
        Set<String> out = new HashSet<>();
        try (Connection c = open(db); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rs.next()) out.add(rs.getString("name"));
        }
        return out;
    }

    private static Set<Long> longs(File db, String sql) throws SQLException {
        Set<Long> out = new HashSet<>();
        try (Connection c = open(db); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) out.add(rs.getLong(1));
        }
        return out;
    }

    private static List<List<Object>> dump(File db, String sql) throws SQLException {
        List<List<Object>> out = new ArrayList<>();
        try (Connection c = open(db); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            ResultSetMetaData md = rs.getMetaData();
            while (rs.next()) {
                List<Object> row = new ArrayList<>();
                for (int i = 1; i <= md.getColumnCount(); i++) {
                    Object o = rs.getObject(i);
                    row.add(o instanceof byte[] b ? java.util.Arrays.toString(b) : o);
                }
                out.add(row);
            }
        }
        return out;
    }

    @Test
    public void step8_renamesBlobColumnsAndLinksSnapshots() throws Exception {
        File db = LegacyFixtures.sqlite("v6", MigrationFixtures.newDirectory());
        long n = count(db, "SELECT COUNT(*) FROM auxprotect_inventory WHERE hasblob=1");
        assertTrue(n > 0);
        Set<Long> times = longs(db, "SELECT time FROM auxprotect_invblob");
        run(db, new Step8LegacyBlobLayout());
        Set<String> blobCols = columns(db, "auxprotect_invblob");
        assertEquals(Set.of("blobid", "ablob", "hash"), blobCols);
        assertEquals(times, longs(db, "SELECT blobid FROM auxprotect_invblob"));
        Set<String> invCols = columns(db, "auxprotect_inventory");
        assertTrue(invCols.containsAll(Set.of("blobid", "damage", "qty")));
        assertEquals(n, count(db, "SELECT COUNT(*) FROM auxprotect_inventory WHERE blobid IS NOT NULL"));
        assertEquals(0, count(db, "SELECT COUNT(*) FROM auxprotect_inventory WHERE blobid IS NOT NULL AND blobid != time"));
        assertEquals(0, count(db, "SELECT COUNT(*) FROM auxprotect_inventory WHERE blobid IS NOT NULL "
                + "AND blobid NOT IN (SELECT blobid FROM auxprotect_invblob)"));
        assertEquals(0, count(db, "SELECT COUNT(*) FROM auxprotect_inventory WHERE hasblob IS NOT NULL"));
        assertEquals(21, count(db, "SELECT COUNT(*) FROM auxprotect_invblob"));
        assertEquals(25, count(db, "SELECT COUNT(*) FROM auxprotect_inventory"));
    }

    @Test
    public void step8_secondRunChangesNothing() throws Exception {
        File db = LegacyFixtures.sqlite("v6", MigrationFixtures.newDirectory());
        long n = count(db, "SELECT COUNT(*) FROM auxprotect_inventory WHERE hasblob=1");
        run(db, new Step8LegacyBlobLayout());
        List<List<Object>> before = dump(db, "SELECT * FROM auxprotect_inventory ORDER BY time");
        run(db, new Step8LegacyBlobLayout());
        assertEquals(n, count(db, "SELECT COUNT(*) FROM auxprotect_inventory WHERE blobid IS NOT NULL"));
        assertEquals(before, dump(db, "SELECT * FROM auxprotect_inventory ORDER BY time"));
    }

    @Test
    public void step8_newLayoutIsLeftAlone() throws Exception {
        File db = LegacyFixtures.sqlite("v12", MigrationFixtures.newDirectory());
        List<List<Object>> blobs = dump(db, "SELECT * FROM auxprotect_invblob");
        List<List<Object>> inv = dump(db, "SELECT * FROM auxprotect_inventory");
        run(db, new Step8LegacyBlobLayout());
        assertEquals(blobs, dump(db, "SELECT * FROM auxprotect_invblob"));
        assertEquals(inv, dump(db, "SELECT * FROM auxprotect_inventory"));
    }

    @Test
    public void step10_renamesKeyColumn() throws Exception {
        File db = LegacyFixtures.sqlite("v6", MigrationFixtures.newDirectory());
        exec(db, "CREATE TABLE auxprotect_lasts (`key` SMALLINT PRIMARY KEY, value BIGINT)");
        exec(db, "INSERT INTO auxprotect_lasts VALUES (1, 5)");
        exec(db, "INSERT INTO auxprotect_lasts VALUES (2, 7)");
        run(db, new Step10LastsColumn());
        assertEquals(Set.of("name", "value"), columns(db, "auxprotect_lasts"));
        assertEquals(7, count(db, "SELECT value FROM auxprotect_lasts WHERE name=2"));
        run(db, new Step10LastsColumn());
        assertEquals(Set.of("name", "value"), columns(db, "auxprotect_lasts"));
    }

    @Test
    public void step10_missingTableIsFine() throws Exception {
        File db = LegacyFixtures.sqlite("v6", MigrationFixtures.newDirectory());
        run(db, new Step10LastsColumn());
        assertTrue(columns(db, "auxprotect_lasts").isEmpty());
    }

    @Test
    public void step11_addsIncrementAsZero() throws Exception {
        File db = LegacyFixtures.sqlite("v6", MigrationFixtures.newDirectory());
        assertFalse(columns(db, "auxprotect_position").contains("increment"));
        run(db, new Step11PositionIncrement());
        assertEquals(39, count(db, "SELECT COUNT(*) FROM auxprotect_position"));
        assertEquals(39, count(db, "SELECT COUNT(*) FROM auxprotect_position WHERE increment=0"));

        File db12 = LegacyFixtures.sqlite("v12", MigrationFixtures.newDirectory());
        List<List<Object>> before = dump(db12, "SELECT * FROM auxprotect_position");
        run(db12, new Step11PositionIncrement());
        assertEquals(before, dump(db12, "SELECT * FROM auxprotect_position"));
    }

    private static List<Object> strings(List<Object> row) {
        List<Object> out = new ArrayList<>();
        for (Object o : row) out.add(String.valueOf(o));
        return out;
    }

    @Test
    public void step12_movesBucketRows() throws Exception {
        File db = LegacyFixtures.sqlite("v6", MigrationFixtures.newDirectory());
        String cols = "time, uid, action_id, world_id, x, y, z, target_id, data";
        List<List<Object>> rows = dump(db, "SELECT " + cols + " FROM auxprotect_main WHERE action_id IN (10, 11)");
        assertEquals(4, rows.size());
        long mainBefore = count(db, "SELECT COUNT(*) FROM auxprotect_main");
        long invBefore = count(db, "SELECT COUNT(*) FROM auxprotect_inventory");
        run(db, new Step8LegacyBlobLayout(), new Step12BucketRows());
        assertEquals(0, count(db, "SELECT COUNT(*) FROM auxprotect_main WHERE action_id IN (10, 11)"));
        assertEquals(mainBefore - 4, count(db, "SELECT COUNT(*) FROM auxprotect_main"));
        assertEquals(invBefore + 4, count(db, "SELECT COUNT(*) FROM auxprotect_inventory"));
        for (List<Object> r : rows) {
            long action = ((Number) r.get(2)).longValue() == 10 ? 1158 : 1159;
            List<Object> expected = new ArrayList<>(r);
            expected.set(2, action);
            expected = strings(expected);
            List<List<Object>> found = dump(db, "SELECT " + cols + " FROM auxprotect_inventory WHERE time=" + r.get(0)
                    + " AND action_id=" + action + " AND blobid IS NULL AND qty IS NULL AND damage IS NULL");
            List<List<Object>> foundStrings = new ArrayList<>();
            for (List<Object> f : found) foundStrings.add(strings(f));
            assertTrue("missing " + expected + " in " + foundStrings, foundStrings.contains(expected));
        }
    }

    @Test
    public void step12_secondRunMovesNothing() throws Exception {
        File db = LegacyFixtures.sqlite("v6", MigrationFixtures.newDirectory());
        run(db, new Step8LegacyBlobLayout(), new Step12BucketRows());
        long main = count(db, "SELECT COUNT(*) FROM auxprotect_main");
        long inv = count(db, "SELECT COUNT(*) FROM auxprotect_inventory");
        run(db, new Step12BucketRows());
        assertEquals(main, count(db, "SELECT COUNT(*) FROM auxprotect_main"));
        assertEquals(inv, count(db, "SELECT COUNT(*) FROM auxprotect_inventory"));
    }

    private static File diffBlobDb(boolean hashColumn) throws Exception {
        File db = LegacyFixtures.sqlite("v6", MigrationFixtures.newDirectory());
        try (Connection c = open(db); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE auxprotect_invdiffblob (blobid BIGINT, ablob MEDIUMBLOB" + (hashColumn ? ", hash INT" : "") + ")");
            c.setAutoCommit(false);
            try (var ps = c.prepareStatement("INSERT INTO auxprotect_invdiffblob (blobid, ablob) VALUES (?, ?)")) {
                for (int i = 0; i < 25; i++) {
                    ps.setLong(1, 1000 + i);
                    ps.setBytes(2, new byte[]{(byte) i, 1, 2});
                    ps.executeUpdate();
                }
                ps.setLong(1, 5000);
                ps.setBytes(2, null);
                ps.executeUpdate();
                ps.setLong(1, -5);
                ps.setBytes(2, new byte[]{9});
                ps.executeUpdate();
            }
            c.commit();
        }
        return db;
    }

    private static void assertHashes(File db) throws Exception {
        try (Connection c = open(db); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT blobid, ablob, hash FROM auxprotect_invdiffblob")) {
            int hashed = 0;
            while (rs.next()) {
                byte[] b = rs.getBytes("ablob");
                if (b == null) {
                    rs.getInt("hash");
                    assertTrue(rs.wasNull());
                } else if (rs.getLong("blobid") != 1000) {
                    assertEquals(java.util.Arrays.hashCode(b), rs.getInt("hash"));
                    hashed++;
                }
            }
            assertTrue(hashed >= 25);
        }
    }

    @Test
    public void step7_hashesEveryBlobAcrossPages() throws Exception {
        File db = diffBlobDb(false);
        run(db, new Step7InvDiffBlobHash(10));
        assertEquals(27, count(db, "SELECT COUNT(*) FROM auxprotect_invdiffblob"));
        assertEquals(26, count(db, "SELECT COUNT(*) FROM auxprotect_invdiffblob WHERE hash IS NOT NULL"));
        assertEquals(1, count(db, "SELECT COUNT(*) FROM auxprotect_invdiffblob WHERE hash IS NULL"));
        assertEquals(java.util.Arrays.hashCode(new byte[]{9}), count(db, "SELECT hash FROM auxprotect_invdiffblob WHERE blobid=-5"));
        assertHashes(db);
    }

    @Test
    public void step7_keepsExistingHashes() throws Exception {
        File db = diffBlobDb(true);
        exec(db, "UPDATE auxprotect_invdiffblob SET hash=42 WHERE blobid=1000");
        run(db, new Step7InvDiffBlobHash(10));
        assertEquals(42, count(db, "SELECT hash FROM auxprotect_invdiffblob WHERE blobid=1000"));
        assertEquals(26, count(db, "SELECT COUNT(*) FROM auxprotect_invdiffblob WHERE hash IS NOT NULL"));
        assertHashes(db);
    }

    @Test
    public void step7_missingTableIsFine() throws Exception {
        File db = LegacyFixtures.sqlite("v6", MigrationFixtures.newDirectory());
        run(db, new Step7InvDiffBlobHash());
        assertTrue(columns(db, "auxprotect_invdiffblob").isEmpty());
    }

    @Test(expected = IllegalArgumentException.class)
    public void step7_nonPositivePageSize_throws() {
        new Step7InvDiffBlobHash(0);
    }
}
