package dev.heliosares.auxprotect.database;

import ch.vorburger.mariadb4j.DB;
import ch.vorburger.mariadb4j.DBConfigurationBuilder;
import dev.heliosares.auxprotect.core.Parameters;
import dev.heliosares.auxprotect.database.migrations.Step22InvDiffKey;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Runs schema step 22 against an embedded MariaDB server: the primary key it adds, the duplicates
 * it drops, the recovery of a half-finished rebuild and the plan a lookup produces there.
 */
public class TestStep22MariaDb {
    private static final String SCHEMA = "auxprotect_step22";
    private static final String USER = "root";
    private static final String PASS = "";
    private static final String OTHER = "auxprotect_other";
    private static final String INVDIFF = "auxprotect_invdiff";

    /** Every line the plugin logged, so a test can assert on the migration messages. */
    private static final List<String> LOG = Collections.synchronizedList(new ArrayList<>());

    private static DB db;
    private static String hostAndPort;

    @BeforeClass
    public static void startServer() throws Exception {
        DBConfigurationBuilder config = DBConfigurationBuilder.newBuilder();
        config.setPort(0); // auto-pick a free port
        config.addArg("--skip-grant-tables");       // skip auth overhead
        config.addArg("--skip-name-resolve");        // no DNS lookups
        config.addArg("--performance-schema=off");   // significant memory/time savings
        config.addArg("--skip-log-bin");             // no binary logging
        db = DB.newEmbeddedDB(config.build());
        db.start();
        hostAndPort = "localhost:" + config.getPort();
        System.out.println("Started embedded MariaDB on " + hostAndPort);
    }

    @AfterClass
    public static void stopServer() throws Exception {
        try {
            if (db != null) db.stop();
        } finally {
            db = null;
        }
    }

    /** Drops and recreates the schema, then builds the v21 shape step 22 starts from. */
    @Before
    public void resetSchema() throws Exception {
        LOG.clear();
        try (Connection connection = openServerConnection(); Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + SCHEMA);
            statement.execute("CREATE DATABASE " + SCHEMA);
        }
        try (Connection connection = openSchemaConnection()) {
            execute(connection, "CREATE TABLE auxprotect_version (time BIGINT, version INTEGER)");
            execute(connection, "INSERT INTO auxprotect_version (time, version) VALUES (?, 21)",
                    System.currentTimeMillis());
            execute(connection, "CREATE TABLE " + INVDIFF
                    + " (time BIGINT, uid INT, slot INT, qty INT, blobid BIGINT, damage INT)");
            execute(connection, "CREATE INDEX idx_auxprotect_invdiff_time_uid ON " + INVDIFF + " (time, uid)");
        }
    }

    @Test
    public void v21WithoutDuplicates_keysTheTableAndKeepsTheRows() throws Exception {
        long time = System.currentTimeMillis() - 1000;
        try (Connection connection = openSchemaConnection()) {
            for (int slot = 0; slot < 3; slot++) {
                insertInvdiff(connection, time, 1, slot, 64 + slot);
            }
        }

        try (TestPlugin plugin = open()) {
            assertEquals(22, plugin.getSqlManager().getVersion());
        }

        try (Connection connection = openSchemaConnection()) {
            assertEquals("the rows must survive the ALTER", 3, count(connection, "SELECT COUNT(*) FROM " + INVDIFF));
            assertEquals(List.of("uid", "time", "slot"), primaryKeyColumns(connection));
            assertEquals("the purge index must survive the ALTER", List.of("time", "uid"),
                    indexColumns(connection, "idx_auxprotect_invdiff_time_uid"));
            assertEquals("the row contents must be unchanged", List.of(64, 65, 66), quantities(connection));
        }

        String keyed = loggedLine("Keyed " + INVDIFF + " by (uid, time, slot)");
        assertFalse("a keyed table with no duplicates must not report drops: " + keyed, keyed.contains("dropped"));
        assertEquals("no rebuild is needed without duplicates", 0, tempTables());
    }

    @Test
    public void v21WithOneDuplicate_dropsOneOfThePair() throws Exception {
        long time = System.currentTimeMillis() - 1000;
        try (Connection connection = openSchemaConnection()) {
            insertInvdiff(connection, time, 1, 0, 64);
            insertInvdiff(connection, time, 1, 0, 64);
            insertInvdiff(connection, time, 1, 1, 64);
        }

        try (TestPlugin plugin = open()) {
            assertEquals(22, plugin.getSqlManager().getVersion());
        }

        try (Connection connection = openSchemaConnection()) {
            assertEquals("one of the duplicate pair must be dropped", 2,
                    count(connection, "SELECT COUNT(*) FROM " + INVDIFF));
            assertEquals(List.of("uid", "time", "slot"), primaryKeyColumns(connection));
            assertEquals("the purge index must survive the rebuild", List.of("time", "uid"),
                    indexColumns(connection, "idx_auxprotect_invdiff_time_uid"));
        }
        String keyed = loggedLine("Keyed " + INVDIFF + " by (uid, time, slot)");
        assertTrue("the drop must be counted: " + keyed, keyed.contains("dropped 1 duplicate rows"));
        assertEquals("the swap must leave no temporary or replaced table", 0, tempTables());
    }

    @Test
    public void leftoverApoldOnAKeyedTable_isDropped() throws Exception {
        long time = System.currentTimeMillis() - 1000;
        try (Connection connection = openSchemaConnection()) {
            insertInvdiff(connection, time, 1, 0, 64);
            insertInvdiff(connection, time, 1, 1, 65);
            execute(connection, "ALTER TABLE " + INVDIFF + " ADD PRIMARY KEY (uid, time, slot)");
            execute(connection, Step22InvDiffKey.createStatement(INVDIFF + "_apold"));
            insertInvdiff(connection, INVDIFF + "_apold", time, 9, 9, 99);
        }

        try (TestPlugin plugin = open()) {
            assertEquals(22, plugin.getSqlManager().getVersion());
        }

        try (Connection connection = openSchemaConnection()) {
            assertEquals("the leftover replaced copy must be gone", 0, tempTables());
            assertEquals("the keyed rows must be untouched", 2,
                    count(connection, "SELECT COUNT(*) FROM " + INVDIFF));
            assertEquals(List.of("uid", "time", "slot"), primaryKeyColumns(connection));
            assertEquals("the purge index must survive", List.of("time", "uid"),
                    indexColumns(connection, "idx_auxprotect_invdiff_time_uid"));
        }
        assertTrue("dropping the leftover must be logged: " + LOG,
                loggedLine("Dropped the leftover " + INVDIFF + "_apold") != null);
    }

    @Test
    public void secondStartOnTheMigratedDatabase_changesNothing() throws Exception {
        long time = System.currentTimeMillis() - 1000;
        try (Connection connection = openSchemaConnection()) {
            for (int slot = 0; slot < 3; slot++) {
                insertInvdiff(connection, time, 1, slot, 64);
            }
        }
        try (TestPlugin plugin = open()) {
            assertEquals(22, plugin.getSqlManager().getVersion());
        }

        LOG.clear();
        try (TestPlugin plugin = open()) {
            assertEquals(22, plugin.getSqlManager().getVersion());
        }
        try (Connection connection = openSchemaConnection()) {
            assertEquals(3, count(connection, "SELECT COUNT(*) FROM " + INVDIFF));
            assertEquals(List.of("uid", "time", "slot"), primaryKeyColumns(connection));
        }
        assertTrue("a migrated database must not run step 22 again: " + LOG,
                loggedLine("Keyed " + INVDIFF) == null);
    }

    @Test
    public void explain_onMigratedDatabase_returnsAPlan() throws Exception {
        long time = System.currentTimeMillis() - 1000;
        try (Connection connection = openSchemaConnection()) {
            insertInvdiff(connection, time, 1, 0, 64);
        }
        try (TestPlugin plugin = open()) {
            assertEquals(22, plugin.getSqlManager().getVersion());
            TestPlugin.TestSender sender = new TestPlugin.TestSender(true, null, Set.of("auxprotect.*"));
            Parameters params = Parameters.parse(sender, new String[]{"ap", "t:1d"});
            String plan = plugin.getSqlManager().getLookupManager().explain(params, false);
            assertTrue(plan, plan.matches(".*table=.* type=.* key=.* rows=.*"));
        }
    }

    @Test
    public void freshInstallIntoSecondSchema_whileFirstHoldsTables_succeeds() throws Exception {
        try {
            recreateOther();
            try (TestPlugin ignored = new LoggingPlugin(hostAndPort, OTHER)) {
                // a full install into the second schema
            }
            try (Connection connection = openServerConnection(); Statement statement = connection.createStatement()) {
                statement.execute("DROP DATABASE " + SCHEMA);
                statement.execute("CREATE DATABASE " + SCHEMA);
            }
            try (TestPlugin ignored = open()) {
                // installs into the now empty first schema while OTHER holds tables
            }
            try (Connection connection = openSchemaConnection()) {
                assertEquals(MigrationManager.TARGET_DB_VERSION,
                        count(connection, "SELECT MAX(version) FROM auxprotect_version"));
                assertEquals(1, count(connection, "SELECT COUNT(*) FROM information_schema.tables"
                        + " WHERE table_schema = '" + SCHEMA + "' AND table_name = 'auxprotect_main'"));
            }
        } finally {
            dropOther();
        }
    }

    @Test
    public void existenceChecks_doNotSeeTheOtherSchema() throws Exception {
        try {
            recreateOther();
            try (Connection connection = openOtherConnection()) {
                execute(connection, "CREATE TABLE only_other (id INT PRIMARY KEY, v INT, UNIQUE(v))");
                execute(connection, "CREATE TABLE auxprotect_invdiff (time BIGINT, uid INT, slot INT, only_other_col INT)");
            }
            try (TestPlugin plugin = open(); Connection conn = openSchemaConnection()) {
                SQLManager sql = plugin.getSqlManager();
                assertFalse(sql.tableExists(conn, "only_other"));
                assertFalse(sql.columnExists(conn, "auxprotect_invdiff", "only_other_col"));
                assertFalse(sql.primaryKeyExists(conn, "only_other"));
                assertFalse(sql.uniqueConstraintExists(conn, "only_other", "v"));
                assertTrue(sql.tableExists(conn, "auxprotect_invdiff"));
                assertTrue(sql.columnExists(conn, "auxprotect_invdiff", "slot"));
            }
        } finally {
            dropOther();
        }
    }

    @Test
    public void upgradeSecondSchema_whileFirstIsCurrent_succeeds() throws Exception {
        try {
            recreateOther();
            try (TestPlugin ignored = new LoggingPlugin(hostAndPort, OTHER)) {
                // OTHER is now at the current version
            }
            long time = System.currentTimeMillis() - 1000;
            try (Connection connection = openSchemaConnection()) {
                insertInvdiff(connection, time, 1, 0, 64);
            }
            try (TestPlugin ignored = open()) {
                // upgrades the v21 schema
            }
            try (Connection connection = openSchemaConnection()) {
                assertEquals(MigrationManager.TARGET_DB_VERSION,
                        count(connection, "SELECT MAX(version) FROM auxprotect_version"));
                assertEquals(List.of("uid", "time", "slot"), primaryKeyColumns(connection));
                assertEquals(1, count(connection, "SELECT COUNT(*) FROM " + INVDIFF));
            }
        } finally {
            dropOther();
        }
    }

    private static void recreateOther() throws SQLException {
        try (Connection connection = openServerConnection(); Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + OTHER);
            statement.execute("CREATE DATABASE " + OTHER);
        }
    }

    private static void dropOther() throws SQLException {
        try (Connection connection = openServerConnection(); Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + OTHER);
        }
    }

    private static Connection openOtherConnection() throws SQLException {
        return DriverManager.getConnection("jdbc:mysql://" + hostAndPort + "/" + OTHER, USER, PASS);
    }

    private static TestPlugin open() throws Exception {
        return new LoggingPlugin(hostAndPort, SCHEMA);
    }

    private static TestPlugin open(String extraConfig) throws Exception {
        return new LoggingPlugin(hostAndPort, SCHEMA, extraConfig);
    }

    // Lives in this class so it reuses the embedded MariaDB server started above (starting one is slow).
    @Test
    public void startup_withAutoPurgeOn_deletesOldRowsOnMariaDb() throws Exception {
        long old = TestAutoPurge.oldTime();
        long recent = TestAutoPurge.recentTime();
        try (TestPlugin plugin = open()) {
        }
        try (Connection connection = openSchemaConnection();
             java.sql.PreparedStatement stmt = connection.prepareStatement(
                     "INSERT INTO auxprotect_main (time, uid, action_id) VALUES (?, 1, 128)")) {
            for (long time : new long[]{old, recent}) {
                stmt.setLong(1, time);
                stmt.executeUpdate();
            }
        }
        SQLManager.clearLastCacheForTests();
        try (TestPlugin plugin = open(TestAutoPurge.CONFIG)) {
            try (Connection connection = openSchemaConnection()) {
                assertEquals("old row purged", 0, count(connection, "SELECT COUNT(*) FROM auxprotect_main WHERE time = " + old));
                assertEquals("recent row kept", 1, count(connection, "SELECT COUNT(*) FROM auxprotect_main WHERE time = " + recent));
                assertTrue("auto-purge time recorded",
                        count(connection, "SELECT COUNT(*) FROM auxprotect_lasts WHERE name=1 AND value > 0") == 1);
            }
        } finally {
            for (Table table : Table.values()) {
                if (table.canPurge()) table.setAutoPurgeInterval(0);
            }
            SQLManager.clearLastCacheForTests();
        }
    }

    /** Records every info line so a test can assert on the migration messages. */
    private static final class LoggingPlugin extends TestPlugin {
        LoggingPlugin(String hostAndPort, String database) throws Exception {
            super(hostAndPort, database, null, null, USER, PASS);
        }

        LoggingPlugin(String hostAndPort, String database, String extraConfig) throws Exception {
            super(hostAndPort, database, null, null, USER, PASS, extraConfig);
        }

        @Override
        public void info(String msg) {
            LOG.add(msg);
            super.info(msg);
        }
    }

    private static Connection openServerConnection() throws SQLException {
        return DriverManager.getConnection("jdbc:mysql://" + hostAndPort + "/", USER, PASS);
    }

    private static Connection openSchemaConnection() throws SQLException {
        return DriverManager.getConnection("jdbc:mysql://" + hostAndPort + "/" + SCHEMA, USER, PASS);
    }

    private static void insertInvdiff(Connection connection, long time, int uid, int slot, int qty)
            throws SQLException {
        insertInvdiff(connection, INVDIFF, time, uid, slot, qty);
    }

    private static void insertInvdiff(Connection connection, String table, long time, int uid, int slot, int qty)
            throws SQLException {
        execute(connection, "INSERT INTO " + table + " (time, uid, slot, qty, blobid, damage)"
                + " VALUES (?, ?, ?, ?, NULL, NULL)", time, uid, slot, qty);
    }

    private static void execute(Connection connection, String sql, Object... args) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                if (args[i] == null) {
                    statement.setNull(i + 1, Types.NULL);
                } else {
                    statement.setObject(i + 1, args[i]);
                }
            }
            statement.executeUpdate();
        }
    }

    private static int count(Connection connection, String sql, Object... args) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? rs.getInt(1) : -1;
            }
        }
    }

    /** The primary key columns of the invdiff table, in key order. */
    private static List<String> primaryKeyColumns(Connection connection) throws SQLException {
        Map<Integer, String> byPosition = new TreeMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SHOW KEYS FROM " + INVDIFF + " WHERE Key_name='PRIMARY'")) {
            while (rs.next()) {
                byPosition.put(rs.getInt("Seq_in_index"), rs.getString("Column_name"));
            }
        }
        return new ArrayList<>(byPosition.values());
    }

    /** The columns of one index on the invdiff table, in key order. */
    private static List<String> indexColumns(Connection connection, String index) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (var statement = connection.prepareStatement(
                "SELECT column_name FROM information_schema.statistics WHERE table_schema=? AND table_name=?"
                        + " AND index_name=? ORDER BY seq_in_index")) {
            statement.setString(1, SCHEMA);
            statement.setString(2, INVDIFF);
            statement.setString(3, index);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    columns.add(rs.getString(1));
                }
            }
        }
        return columns;
    }

    /** The qty of every invdiff row, in slot order. */
    private static List<Integer> quantities(Connection connection) throws SQLException {
        List<Integer> quantities = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT qty FROM " + INVDIFF + " ORDER BY slot")) {
            while (rs.next()) {
                quantities.add(rs.getInt(1));
            }
        }
        return quantities;
    }

    /** The temporary and replaced invdiff tables the step may have left behind. */
    private static int tempTables() throws SQLException {
        try (Connection connection = openSchemaConnection()) {
            return count(connection, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=?"
                            + " AND table_name IN ('" + INVDIFF + "_aptemp', '" + INVDIFF + "_apold')",
                    SCHEMA);
        }
    }

    /** The one logged line containing {@code fragment}, or null when nothing was logged. */
    private static String loggedLine(String fragment) {
        synchronized (LOG) {
            for (String line : LOG) {
                if (line.contains(fragment)) return line;
            }
        }
        return null;
    }
}
