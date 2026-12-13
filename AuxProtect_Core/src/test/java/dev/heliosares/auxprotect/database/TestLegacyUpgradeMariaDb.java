package dev.heliosares.auxprotect.database;

import ch.vorburger.mariadb4j.DB;
import ch.vorburger.mariadb4j.DBConfigurationBuilder;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Upgrades the real old-layout MariaDB fixtures (schema 6, 12, 14) directly and compares them with the
 * two-hop reference results.
 */
public class TestLegacyUpgradeMariaDb {
    private static final String SCHEMA = "auxprotect_legacy";
    private static final String REF = "auxprotect_legacy_ref";
    private static final String USER = "root";
    private static final String PASS = "";

    private static DB db;
    private static String hostAndPort;

    @BeforeClass
    public static void startServer() throws Exception {
        DBConfigurationBuilder config = DBConfigurationBuilder.newBuilder();
        config.setPort(0);
        config.addArg("--skip-grant-tables");
        config.addArg("--skip-name-resolve");
        config.addArg("--performance-schema=off");
        config.addArg("--skip-log-bin");
        db = DB.newEmbeddedDB(config.build());
        db.start();
        hostAndPort = "localhost:" + config.getPort();
    }

    @AfterClass
    public static void stopServer() throws Exception {
        try {
            if (db != null) db.stop();
        } finally {
            db = null;
        }
    }

    @Before
    public void resetSchemas() throws Exception {
        try (Connection c = connection(""); Statement st = c.createStatement()) {
            for (String s : List.of(SCHEMA, REF)) {
                st.execute("DROP DATABASE IF EXISTS " + s);
                st.execute("CREATE DATABASE " + s);
            }
        }
    }

    private static Connection connection(String schema) throws SQLException {
        return DriverManager.getConnection("jdbc:mysql://" + hostAndPort + "/" + schema, USER, PASS);
    }

    private static void load(String schema, List<String> lines) throws SQLException {
        try (Connection c = connection(schema); Statement st = c.createStatement()) {
            for (String line : lines) st.execute(line);
        }
    }

    private static long count(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static List<String> columns(Connection c, String table) throws SQLException {
        List<String> out = new ArrayList<>();
        try (ResultSet rs = c.getMetaData().getColumns(SCHEMA, null, table, null)) {
            while (rs.next()) out.add(rs.getString("COLUMN_NAME").toLowerCase());
        }
        return out;
    }

    private void check(String name) throws Exception {
        load(SCHEMA, LegacyFixtures.mysql(name));
        load(REF, LegacyFixtures.mysql(name + "-twohop"));
        upgradeAndCompare(name);
    }

    private void upgradeAndCompare(String name) throws Exception {
        try (TestPlugin plugin = new TestPlugin(hostAndPort, SCHEMA, null, null, USER, PASS)) {
            assertEquals(22, plugin.getSqlManager().getVersion());
        }
        try (Connection d = connection(SCHEMA); Connection r = connection(REF)) {
            // lasts key 4 is the wall-clock time of the run that created it; blank it on both sides.
            for (Connection c : List.of(d, r)) {
                try (Statement st = c.createStatement()) {
                    st.execute("UPDATE auxprotect_lasts SET value=0 WHERE name=4");
                }
            }
            List<String> diffs = LegacyCompare.differences(d, r, "", 2, 0);
            assertEquals(String.join("\n", diffs), 0, diffs.size());

            List<String> tables = new ArrayList<>(List.of("auxprotect_main", "auxprotect_spam", "auxprotect_longterm",
                    "auxprotect_inventory", "auxprotect_commands"));
            if (!name.equals("v6")) tables.add("auxprotect_chat");
            for (String t : tables) {
                try (PreparedStatement ps = d.prepareStatement("SELECT TABLE_COLLATION FROM information_schema.TABLES "
                        + "WHERE TABLE_SCHEMA='" + SCHEMA + "' AND TABLE_NAME=?")) {
                    ps.setString(1, t);
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(t, rs.next());
                        assertTrue(t + " is " + rs.getString(1), rs.getString(1).startsWith("utf8mb4"));
                    }
                }
            }
            assertEquals(-1, count(d, "SELECT target_id2 FROM auxprotect_transactions WHERE action_id=1507"));
            if (name.equals("v6")) {
                List<String> cols = columns(d, "auxprotect_invblob");
                assertTrue(cols.toString(), cols.containsAll(List.of("blobid", "ablob", "hash")));
                assertTrue(cols.toString(), !cols.contains("time") && !cols.contains("blob"));
                assertEquals(0, count(d, "SELECT COUNT(*) FROM auxprotect_main WHERE action_id IN (10, 11)"));
                assertEquals(1, count(d, "SELECT COUNT(*) FROM auxprotect_inventory WHERE action_id=1158"));
                assertEquals(1, count(d, "SELECT COUNT(*) FROM auxprotect_inventory WHERE action_id=1159"));
            }
            assertEquals(0, count(d, "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='" + SCHEMA
                    + "' AND TABLE_NAME='auxprotect_dedupe_plan'"));
            assertEquals(0, count(d, "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='" + SCHEMA
                    + "' AND COLUMN_NAME='ap_migration_row'"));
        }
    }

    @After
    public void clearFailureHook() {
        MigrationManager.failureHook = null;
    }

    @Test
    public void v6_restartAfterALateFailureStillConvertsShopRows() throws Exception {
        load(SCHEMA, LegacyFixtures.mysql("v6"));
        load(REF, LegacyFixtures.mysql("v6-twohop"));
        MigrationManager.failureHook = () -> {
            throw new SQLException("boom");
        };
        try {
            assertThrows(Exception.class, () -> new TestPlugin(hostAndPort, SCHEMA, null, null, USER, PASS).close());
        } finally {
            MigrationManager.failureHook = null;
        }
        upgradeAndCompare("v6");
    }

    @Test
    public void v6_upgradesLikeTheTwoHopRoute() throws Exception {
        check("v6");
    }

    @Test
    public void v12_upgradesLikeTheTwoHopRoute() throws Exception {
        check("v12");
    }

    @Test
    public void v14_upgradesLikeTheTwoHopRoute() throws Exception {
        check("v14");
    }
}
