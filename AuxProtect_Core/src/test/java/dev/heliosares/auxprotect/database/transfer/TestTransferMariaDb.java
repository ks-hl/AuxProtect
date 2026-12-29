package dev.heliosares.auxprotect.database.transfer;

import ch.vorburger.mariadb4j.DB;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EmbeddedMariaDb;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.transfer.TransferService.Status;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Imports a SQLite file into an embedded MariaDB server, where uid values compare case-insensitively.
 */
public class TestTransferMariaDb {
    private static final String USER = "root";
    private static final String PASS = "";

    private static final List<String> LOG = Collections.synchronizedList(new ArrayList<>());

    private static EmbeddedMariaDb.Handle handle;
    private static DB db;
    private static String hostAndPort;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @BeforeClass
    public static void startServer() throws Exception {
        handle = EmbeddedMariaDb.start();
        db = handle.db;
        hostAndPort = "localhost:" + handle.port;
    }

    @AfterClass
    public static void stopServer() throws Exception {
        try {
            EmbeddedMariaDb.stop(handle);
        } finally {
            db = null;
            handle = null;
        }
    }

    /**
     * Records every info line and printed exception so a test can assert on them.
     */
    private static final class LoggingPlugin extends TestPlugin {
        private final List<Throwable> printed = new CopyOnWriteArrayList<>();

        LoggingPlugin(String schema) throws Exception {
            super(hostAndPort, schema, null, null, USER, PASS);
        }

        @Override
        public void info(String msg) {
            LOG.add(msg);
            super.info(msg);
        }

        @Override
        public void print(Throwable t) {
            // Null while the TestPlugin constructor is still running.
            if (printed != null) {
                printed.add(t);
            }
            super.print(t);
        }
    }

    @Test
    public void import_uidsDifferingOnlyInCase_areMerged() throws Exception {
        String schema = "transfer_merge";
        File source = buildSource(connection -> {
            insertUid(connection, 5, "CANCELLED");
            insertUid(connection, 9, "cancelled");
            insertMain(connection, 1, 5, 5);
            insertMain(connection, 2, 9, 5);
            insertMain(connection, 3, 5, 9);
        });
        createSchema(schema);
        LOG.clear();
        try (LoggingPlugin plugin = new LoggingPlugin(schema)) {
            install(plugin, source, "in.db");

            TransferService.TransferResult result = new TransferService(plugin).importFile("in.db", true);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            assertEquals(1, result.getMerged());
            try (Connection connection = openSchema(schema)) {
                assertEquals(0, count(connection, "SELECT COUNT(*) FROM auxprotect_main WHERE uid=9 OR target_id=9"));
                assertEquals(3, count(connection, "SELECT COUNT(*) FROM auxprotect_main WHERE uid=5 OR target_id=5"));
                assertEquals(3, count(connection, "SELECT COUNT(*) FROM auxprotect_main WHERE uid=5"));
                assertEquals(3, count(connection, "SELECT COUNT(*) FROM auxprotect_main WHERE target_id=5"));
                assertEquals(Map.of(5, "CANCELLED"), uids(connection));
            }
            assertTrue(LOG.toString(), LOG.contains("Merged uid 9 'cancelled' into uid 5, kept as 'CANCELLED' (MySQL treats them as the same)."));
        }
    }

    @Test
    public void import_mergedUids_takeTheUsernameHistorySpelling() throws Exception {
        String schema = "transfer_spelling";
        File source = buildSource(connection -> {
            insertUid(connection, 5, "heliosares");
            insertUid(connection, 9, "Heliosares");
            insertUid(connection, 12, "$22222222-2222-2222-2222-222222222222");
            insertMain(connection, 1, 5, 5, 133);
            insertMain(connection, 2, 5, 5, 133);
            insertLongterm(connection, 50, 12, 9);
        });
        createSchema(schema);
        LOG.clear();
        try (LoggingPlugin plugin = new LoggingPlugin(schema)) {
            install(plugin, source, "in.db");

            TransferService.TransferResult result = new TransferService(plugin).importFile("in.db", true);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            try (Connection connection = openSchema(schema)) {
                assertEquals(Map.of(5, "Heliosares", 12, "$22222222-2222-2222-2222-222222222222"), uids(connection));
                assertEquals(2, count(connection, "SELECT COUNT(*) FROM auxprotect_main WHERE uid=5 AND action_id=133"));
                assertEquals(1, count(connection, "SELECT COUNT(*) FROM auxprotect_longterm WHERE target_id=5"));
            }
            assertTrue(LOG.toString(), LOG.contains("Merged uid 9 'Heliosares' into uid 5, kept as 'Heliosares' (MySQL treats them as the same)."));
        }
    }

    @Test
    public void import_mergedUids_newestUsernameWins() throws Exception {
        Map<Integer, String> newerOnHigher = importAndReadUids("transfer_newest_a", connection -> {
            insertUid(connection, 5, "Heliosares");
            insertUid(connection, 9, "HelioSares");
            insertUid(connection, 12, "$22222222-2222-2222-2222-222222222222");
            insertLongterm(connection, 10, 12, 5);
            insertLongterm(connection, 20, 12, 9);
        }, 1);
        assertEquals("HelioSares", newerOnHigher.get(5));
        assertEquals(null, newerOnHigher.get(9));

        Map<Integer, String> newerOnLower = importAndReadUids("transfer_newest_b", connection -> {
            insertUid(connection, 5, "Heliosares");
            insertUid(connection, 9, "HelioSares");
            insertUid(connection, 12, "$22222222-2222-2222-2222-222222222222");
            insertLongterm(connection, 20, 12, 5);
            insertLongterm(connection, 10, 12, 9);
        }, 1);
        assertEquals("Heliosares", newerOnLower.get(5));
        assertEquals(null, newerOnLower.get(9));
    }

    @Test
    public void import_mergedUidsWithoutUsernameHistory_keepTheOlderSpelling() throws Exception {
        Map<Integer, String> result = importAndReadUids("transfer_nohistory", connection -> {
            insertUid(connection, 5, "CANCELLED");
            insertUid(connection, 9, "cancelled");
        }, 1);
        assertEquals(Map.of(5, "CANCELLED"), result);
    }

    @Test
    public void import_manyMerges_listsTwentyLines() throws Exception {
        Map<Integer, String> result = importAndReadUids("transfer_many", connection -> {
            for (int i = 0; i < 25; i++) {
                String name = "name" + (char) ('a' + i);
                insertUid(connection, 100 + i, name);
                insertUid(connection, 200 + i, "N" + name.substring(1));
            }
        }, 25);
        assertEquals(25, result.size());
        assertEquals(20, mergeLines());
        assertTrue(LOG.toString(), LOG.contains("... and 5 more merged uids not listed."));
    }

    @Test
    public void import_uidTooLongForMySql_failsBeforeDroppingAnything() throws Exception {
        String schema = "transfer_toolong";
        File source = buildSource(connection -> {
            insertUid(connection, 5, "a".repeat(250));
            insertMain(connection, 1, 5, 5);
        });
        createSchema(schema);
        try (LoggingPlugin plugin = new LoggingPlugin(schema)) {
            plugin.add(new DbEntry("$11111111-1111-1111-1111-111111111111", EntryAction.SESSION, false, "target", "hello"));
            plugin.drain();
            install(plugin, source, "in.db");
            int mainBefore;
            Map<Integer, String> uidsBefore;
            try (Connection connection = openSchema(schema)) {
                mainBefore = count(connection, "SELECT COUNT(*) FROM auxprotect_main");
                uidsBefore = uids(connection);
            }
            assertTrue("the existing data must exist", mainBefore > 0 && !uidsBefore.isEmpty());

            TransferService.TransferResult result = new TransferService(plugin).importFile("in.db", true);

            assertEquals(Status.FAILED, result.getStatus());
            assertTrue(String.valueOf(result.getDetail()), result.getDetail() != null
                    && result.getDetail().toLowerCase().contains("too long"));
            assertEquals("the failure has to be printed exactly once: " + plugin.printed, 1, plugin.printed.size());
            assertEquals(result.getDetail(), plugin.printed.get(0).getMessage());
            try (Connection connection = openSchema(schema)) {
                assertEquals(mainBefore, count(connection, "SELECT COUNT(*) FROM auxprotect_main"));
                assertEquals(uidsBefore, uids(connection));
            }
        }
    }

    @Test
    public void import_withoutCollisions_copiesUidsWithTheirIds() throws Exception {
        String schema = "transfer_plain";
        File source = buildSource(connection -> {
            insertUid(connection, 4, "Heliosares");
            insertUid(connection, 7, "Other");
            insertMain(connection, 1, 4, 7);
        });
        createSchema(schema);
        try (LoggingPlugin plugin = new LoggingPlugin(schema)) {
            install(plugin, source, "in.db");
            LOG.clear();

            TransferService.TransferResult result = new TransferService(plugin).importFile("in.db", true);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            assertTrue(LOG.toString(), LOG.contains("[DEBUG] Transferred 2 rows of auxprotect_uids"));
            assertEquals(0, result.getMerged());
            try (Connection connection = openSchema(schema)) {
                assertEquals(Map.of(4, "Heliosares", 7, "Other"), uids(connection));
                assertEquals(1, count(connection, "SELECT COUNT(*) FROM auxprotect_main WHERE uid=4 AND target_id=7"));
            }
        }
    }

    @Test
    public void import_mergedUidsPendingInventory_keepsTheNewerRow() throws Exception {
        String schema = "transfer_pendinv";
        File source = buildSource(connection -> {
            insertUid(connection, 3, "Heliosares");
            insertUid(connection, 8, "heliosares");
            insertPendinv(connection, 100, 3);
            insertPendinv(connection, 200, 8);
        });
        createSchema(schema);
        try (LoggingPlugin plugin = new LoggingPlugin(schema)) {
            install(plugin, source, "in.db");

            TransferService.TransferResult result = new TransferService(plugin).importFile("in.db", true);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            try (Connection connection = openSchema(schema)) {
                assertEquals(1, count(connection, "SELECT COUNT(*) FROM auxprotect_userdata_pendinv"));
                assertEquals(200, count(connection, "SELECT time FROM auxprotect_userdata_pendinv WHERE uid=3"));
            }
        }
    }

    @Test
    public void import_mergedUidsPendingInventoryOlderMerged_keepsTheSurvivorsRow() throws Exception {
        String schema = "transfer_pendinv_old";
        File source = buildSource(connection -> {
            insertUid(connection, 3, "Heliosares");
            insertUid(connection, 8, "heliosares");
            insertPendinv(connection, 300, 3);
            insertPendinv(connection, 200, 8);
        });
        createSchema(schema);
        try (LoggingPlugin plugin = new LoggingPlugin(schema)) {
            install(plugin, source, "in.db");

            TransferService.TransferResult result = new TransferService(plugin).importFile("in.db", true);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            try (Connection connection = openSchema(schema)) {
                assertEquals(1, count(connection, "SELECT COUNT(*) FROM auxprotect_userdata_pendinv"));
                assertEquals(300, count(connection, "SELECT time FROM auxprotect_userdata_pendinv WHERE uid=3"));
            }
        }
    }

    @Test
    public void import_mergedUidsInvDiffClash_keepsTheSurvivorsRow() throws Exception {
        String schema = "transfer_invdiff";
        File source = buildSource(connection -> {
            insertUid(connection, 3, "Heliosares");
            insertUid(connection, 8, "heliosares");
            insertInvdiff(connection, 500, 3, 4, 11);
            insertInvdiff(connection, 500, 8, 4, 22);
            insertInvdiff(connection, 600, 8, 4, 33);
        });
        createSchema(schema);
        try (LoggingPlugin plugin = new LoggingPlugin(schema)) {
            install(plugin, source, "in.db");

            TransferService.TransferResult result = new TransferService(plugin).importFile("in.db", true);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            try (Connection connection = openSchema(schema)) {
                assertEquals(2, count(connection, "SELECT COUNT(*) FROM auxprotect_invdiff"));
                assertEquals(1, count(connection, "SELECT COUNT(*) FROM auxprotect_invdiff WHERE time=500 AND slot=4"));
                assertEquals(11, count(connection, "SELECT qty FROM auxprotect_invdiff WHERE time=500 AND slot=4 AND uid=3"));
                assertEquals(33, count(connection, "SELECT qty FROM auxprotect_invdiff WHERE time=600 AND slot=4 AND uid=3"));
            }
        }
    }

    @Test
    public void import_mergedUidsSettingsClash_keepsTheSurvivorsValue() throws Exception {
        String schema = "transfer_settings";
        File source = buildSource(connection -> {
            insertUid(connection, 3, "Heliosares");
            insertUid(connection, 8, "heliosares");
            insertSetting(connection, 3, "update.dismissed", "2.1");
            insertSetting(connection, 8, "update.dismissed", "2.2");
            insertSetting(connection, 8, "other", "x");
        });
        createSchema(schema);
        try (LoggingPlugin plugin = new LoggingPlugin(schema)) {
            install(plugin, source, "in.db");

            TransferService.TransferResult result = new TransferService(plugin).importFile("in.db", true);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            try (Connection connection = openSchema(schema)) {
                assertEquals(2, count(connection, "SELECT COUNT(*) FROM auxprotect_userdata_settings"));
                assertEquals(1, count(connection, "SELECT COUNT(*) FROM auxprotect_userdata_settings "
                        + "WHERE uid=3 AND name='update.dismissed' AND value='2.1'"));
                assertEquals(1, count(connection, "SELECT COUNT(*) FROM auxprotect_userdata_settings "
                        + "WHERE uid=3 AND name='other' AND value='x'"));
            }
        }
    }

    // ---- helpers ----

    private static void insertSetting(Connection connection, int uid, String name, String value) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO auxprotect_userdata_settings (uid, name, value) VALUES (?, ?, ?)")) {
            statement.setInt(1, uid);
            statement.setString(2, name);
            statement.setString(3, value);
            statement.executeUpdate();
        }
    }

    private static void insertPendinv(Connection connection, long time, int uid) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO auxprotect_userdata_pendinv (time, uid, pending) VALUES (?, ?, ?)")) {
            statement.setLong(1, time);
            statement.setInt(2, uid);
            statement.setBytes(3, new byte[]{1, 2, 3});
            statement.executeUpdate();
        }
    }

    private static void insertInvdiff(Connection connection, long time, int uid, int slot, int qty)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO auxprotect_invdiff (time, uid, slot, qty) VALUES (?, ?, ?, ?)")) {
            statement.setLong(1, time);
            statement.setInt(2, uid);
            statement.setInt(3, slot);
            statement.setInt(4, qty);
            statement.executeUpdate();
        }
    }

    private interface SourceEdit {
        void edit(Connection connection) throws SQLException;
    }

    /**
     * A SQLite AuxProtect file with empty uids, then edited with plain JDBC.
     */
    private File buildSource(SourceEdit edit) throws Exception {
        File file = new File(folder.newFolder().getAbsolutePath(), "source.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.drain();
        }
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath())) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("DELETE FROM auxprotect_uids");
                statement.execute("DELETE FROM auxprotect_main");
                statement.execute("DELETE FROM auxprotect_longterm");
            }
            edit.edit(connection);
        }
        return file;
    }

    private static void insertUid(Connection connection, int id, String value) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO auxprotect_uids (value, id) VALUES (?, ?)")) {
            statement.setString(1, value);
            statement.setInt(2, id);
            statement.executeUpdate();
        }
    }

    private static void insertMain(Connection connection, long time, int uid, int targetId) throws SQLException {
        insertMain(connection, time, uid, targetId, 1);
    }

    private static void insertMain(Connection connection, long time, int uid, int targetId, int actionId)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO auxprotect_main (time, uid, action_id, target_id) VALUES (?, ?, ?, ?)")) {
            statement.setLong(1, time);
            statement.setInt(2, uid);
            statement.setInt(3, actionId);
            statement.setInt(4, targetId);
            statement.executeUpdate();
        }
    }

    private static void insertLongterm(Connection connection, long time, int uid, int targetId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO auxprotect_longterm (time, uid, action_id, target_id) VALUES (?, ?, 769, ?)")) {
            statement.setLong(1, time);
            statement.setInt(2, uid);
            statement.setInt(3, targetId);
            statement.executeUpdate();
        }
    }

    /**
     * Imports a source with the given edit into a fresh schema and returns the uids table, logging into LOG.
     */
    private Map<Integer, String> importAndReadUids(String schema, SourceEdit edit, int expectedMerged)
            throws Exception {
        File source = buildSource(edit);
        createSchema(schema);
        LOG.clear();
        try (LoggingPlugin plugin = new LoggingPlugin(schema)) {
            install(plugin, source, "in.db");
            TransferService.TransferResult result = new TransferService(plugin).importFile("in.db", true);
            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            assertEquals(expectedMerged, result.getMerged());
            try (Connection connection = openSchema(schema)) {
                return uids(connection);
            }
        }
    }

    private static long mergeLines() {
        synchronized (LOG) {
            return LOG.stream().filter(line -> line.startsWith("Merged uid ")).count();
        }
    }

    private static void install(TestPlugin plugin, File sample, String name) throws IOException {
        File directory = new File(plugin.getDataFolder(), "database");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("Unable to create " + directory);
        }
        Files.copy(sample.toPath(), new File(directory, name).toPath());
    }

    private static void createSchema(String schema) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:mysql://" + hostAndPort + "/", USER, PASS);
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + schema);
            statement.execute("CREATE DATABASE " + schema);
        }
    }

    private static Connection openSchema(String schema) throws SQLException {
        return DriverManager.getConnection("jdbc:mysql://" + hostAndPort + "/" + schema, USER, PASS);
    }

    private static int count(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            return rs.next() ? rs.getInt(1) : -1;
        }
    }

    private static Map<Integer, String> uids(Connection connection) throws SQLException {
        Map<Integer, String> out = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT id, value FROM auxprotect_uids ORDER BY id")) {
            while (rs.next()) {
                out.put(rs.getInt(1), rs.getString(2));
            }
        }
        return out;
    }
}
