package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class TestLegacyUpgradeEquivalence {
    private static final String OMLIO = "$9c095e75-b613-3235-81f0-d0b4f8ec0b5d";
    private static final String HELIOSARES = "$6eb9c426-5ed5-3d15-bd77-a7501ec87576";

    private static final List<String> LOG = Collections.synchronizedList(new ArrayList<>());

    private static final class LoggingPlugin extends TestPlugin {

        LoggingPlugin(File file) throws Exception {
            super(null, null, null, file, null, null);
        }

        @Override
        public void info(String msg) {
            LOG.add(msg);
            super.info(msg);
        }

        @Override
        public void warning(String msg) {
            LOG.add(msg);
            super.warning(msg);
        }
    }

    private static Connection open(File f) throws Exception {
        return DriverManager.getConnection("jdbc:sqlite:" + f.getAbsolutePath());
    }

    private static String name(Connection c, long id) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("SELECT value FROM auxprotect_uids WHERE id=?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static long count(Connection c, String sql) throws Exception {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private void check(String fixture, int kept, int extra, boolean garbage) throws Exception {
        File direct = LegacyFixtures.sqlite(fixture, MigrationFixtures.newDirectory());
        File ref = LegacyFixtures.sqlite(fixture + "-twohop", MigrationFixtures.newDirectory());
        List<String> log;
        LOG.clear();
        try (LoggingPlugin plugin = new LoggingPlugin(direct)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, plugin.getSqlManager().getVersion());
            log = new ArrayList<>(LOG);
        }
        try (Connection d = open(direct); Connection r = open(ref)) {
            // lasts key 4 (LEGACY_POSITIONS) is the wall-clock time of the run that created the table, so it can
            // only differ between two runs; blank it on both copies before comparing.
            for (Connection c : List.of(d, r)) {
                try (Statement st = c.createStatement()) {
                    st.execute("UPDATE auxprotect_lasts SET value=0 WHERE name=4");
                }
            }
            LegacyCompare.addLaterColumns(r);
            List<String> diffs = LegacyCompare.differences(d, r, "", kept, extra);
            assertEquals(String.join("\n", diffs), 0, diffs.size());

            // Rows left in main
            List<String> left = new ArrayList<>();
            try (Statement st = d.createStatement();
                 ResultSet rs = st.executeQuery("SELECT action_id, data FROM auxprotect_main WHERE action_id IN (8,9)")) {
                while (rs.next()) left.add(rs.getInt(1) + ":" + rs.getString(2));
            }
            List<String> expectedLeft = new ArrayList<>();
            expectedLeft.add("9:DS, $20, QTY: 2, bal: $80, stock: 14");
            if (garbage) expectedLeft.add("9:garbage that cannot be parsed");
            Collections.sort(left);
            Collections.sort(expectedLeft);
            assertEquals(expectedLeft, left);

            // The extra transaction
            try (Statement st = d.createStatement();
                 ResultSet rs = st.executeQuery("SELECT quantity, cost, balance, target_id2, target_id, data FROM auxprotect_transactions WHERE action_id=1503")) {
                int found = 0;
                while (rs.next()) {
                    if ("dirt".equals(name(d, rs.getLong("target_id")))) {
                        found++;
                        assertEquals(2, rs.getInt("quantity"));
                        assertEquals(5.0, rs.getDouble("cost"), 0.0005);
                        assertEquals(1000.0, rs.getDouble("balance"), 0.0005);
                        assertEquals(0, rs.getLong("target_id2"));
                        assertEquals("", rs.getString("data"));
                    }
                }
                assertEquals(1, found);
            }

            // ChestShop other party
            try (Statement st = d.createStatement();
                 ResultSet rs = st.executeQuery("SELECT action_id, quantity, cost, balance, target_id, target_id2 FROM auxprotect_transactions WHERE action_id IN (1506, 1507)")) {
                boolean buyer = false, owner = false;
                while (rs.next()) {
                    if (rs.getInt("action_id") == 1507 && rs.getDouble("cost") == 30.0
                            && "oak_log".equals(name(d, rs.getLong("target_id")))) {
                        buyer = true;
                        assertEquals(OMLIO, name(d, rs.getLong("target_id2")));
                    }
                    if (rs.getInt("action_id") == 1506 && rs.getInt("quantity") == 3 && rs.getDouble("cost") == 30.0
                            && rs.getDouble("balance") == 900.0) {
                        owner = true;
                        assertEquals(HELIOSARES, name(d, rs.getLong("target_id2")));
                    }
                }
                assertTrue("buyer row", buyer);
                assertTrue("owner row", owner);
            }

            if (fixture.equals("v6")) {
                assertEquals(0, count(d, "SELECT COUNT(*) FROM auxprotect_main WHERE action_id IN (10, 11)"));
                assertEquals(2, count(d, "SELECT COUNT(*) FROM auxprotect_inventory WHERE action_id=1158"));
                assertEquals(2, count(d, "SELECT COUNT(*) FROM auxprotect_inventory WHERE action_id=1159"));
                long linked = count(d, "SELECT COUNT(*) FROM auxprotect_inventory WHERE blobid IS NOT NULL");
                assertTrue(linked > 0);
                assertEquals(linked, count(d, "SELECT COUNT(*) FROM auxprotect_inventory i JOIN auxprotect_invblob b ON b.blobid=i.blobid"));
            } else {
                assertEquals(2, count(d, "SELECT COUNT(*) FROM auxprotect_main WHERE action_id=10"));
                assertEquals(2, count(d, "SELECT COUNT(*) FROM auxprotect_main WHERE action_id=11"));
            }
        }
        String unreadable = "Left 1 old shop entries in place because their text could not be read.";
        if (garbage) assertTrue(log.toString(), log.contains(unreadable));
        else assertTrue(log.toString(), log.stream().noneMatch(l -> l.contains("could not be read")));
    }

    @Test
    public void v6_upgradesLikeTheTwoHopRoute() throws Exception {
        check("v6", 1, 1, false);
    }

    @Test
    public void v12_upgradesLikeTheTwoHopRoute() throws Exception {
        check("v12", 2, 1, true);
    }

    @Test
    public void v13_upgradesLikeTheTwoHopRoute() throws Exception {
        check("v13", 2, 1, true);
    }

    @Test
    public void v14_upgradesLikeTheTwoHopRoute() throws Exception {
        check("v14", 2, 1, true);
    }
}
