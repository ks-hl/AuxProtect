package dev.heliosares.auxprotect.database.transfer;

import dev.heliosares.auxprotect.database.EmbeddedMariaDb;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * The copier works on raw JDBC connections and discovers the table list, so the tests build the
 * schemas by hand. As in a real transfer, the prefixed side is a MariaDB schema and the unprefixed side a
 * SQLite file.
 */
public class TestTableCopier {
    private static final int MAIN_ROWS = 12000;
    private static final String INV_BLOB_DDL = " (blobid BIGINT PRIMARY KEY, ablob MEDIUMBLOB, hash INT)";
    private static final String MAIN_DDL = " (time BIGINT PRIMARY KEY, uid INTEGER, data LONGTEXT)";
    private static final String FUTURE_DDL = " (a INTEGER)";

    private static EmbeddedMariaDb.Handle server;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @BeforeClass
    public static void startServer() throws Exception {
        server = EmbeddedMariaDb.start();
    }

    @AfterClass
    public static void stopServer() {
        EmbeddedMariaDb.stop(server);
        server = null;
    }

    private static Connection openMariaDb(String schema) throws SQLException {
        return server.open(server.freshSchema(schema));
    }

    /**
     * Connector/J reports MariaDB as "MySQL", so anything that is not SQLite is the server.
     */
    private static boolean isMariaDb(Connection connection) throws SQLException {
        return !"SQLite".equals(connection.getMetaData().getDatabaseProductName());
    }

    private Connection open(String name) throws SQLException {
        File file = new File(folder.getRoot(), name);
        org.sqlite.SQLiteConfig config = new org.sqlite.SQLiteConfig();
        config.setSynchronous(org.sqlite.SQLiteConfig.SynchronousMode.OFF);
        return config.createConnection("jdbc:sqlite:" + file.getAbsolutePath());
    }

    private static void createTables(Connection connection, String prefix, boolean withFuture) throws SQLException {
        boolean mariaDb = isMariaDb(connection);
        createMain(connection, prefix);
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE " + prefix + "auxprotect_invblob" + INV_BLOB_DDL);
            statement.execute("CREATE TABLE " + prefix + "auxprotect_uids (value VARCHAR(255) UNIQUE, id INTEGER PRIMARY KEY "
                    + (mariaDb ? "AUTO_INCREMENT" : "AUTOINCREMENT") + " UNIQUE)");
            statement.execute("CREATE TABLE " + prefix + "otherplugin_x (a INTEGER)");
            statement.execute("CREATE TABLE " + prefix + "auxprotect_migration_lock"
                    + " (name varchar(64) PRIMARY KEY, acquired BIGINT)");
            statement.execute("CREATE TABLE " + prefix + "auxprotect_version (time BIGINT, version INTEGER)");
            statement.execute("CREATE TABLE " + prefix + "auxprotect_lasts (name SMALLINT PRIMARY KEY, value BIGINT)");
            if (withFuture) {
                statement.execute("CREATE TABLE " + prefix + "auxprotect_future_table" + FUTURE_DDL);
            }
        }
    }

    private static void createMain(Connection connection, String prefix) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE " + prefix + "auxprotect_main" + MAIN_DDL
                    + (isMariaDb(connection) ? " CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci" : ""));
        }
    }

    private static void populate(Connection connection, String prefix) throws SQLException {
        // One transaction for the fixture: a batch per 1000 rows still costs a journal sync each
        // on a slow filesystem, which would dominate the test.
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO " + prefix + "auxprotect_main (time, uid, data) VALUES (?,?,?)")) {
                for (int i = 0; i < MAIN_ROWS; i++) {
                    insert.setLong(1, i + 1L);
                    insert.setInt(2, i % 100);
                    String data;
                    switch (i % 7) {
                        case 0 -> data = null;
                        case 1 -> data = "";
                        case 2 -> data = "unicode \u00e9\u00fc\u00f1 \u4f60\u597d \u20ac";
                        case 3 -> data = "line\nbreak\ttab";
                        default -> data = "row-" + i;
                    }
                    if (data == null) {
                        insert.setNull(3, Types.VARCHAR);
                    } else {
                        insert.setString(3, data);
                    }
                    insert.addBatch();
                    if ((i + 1) % 4000 == 0) {
                        insert.executeBatch();
                    }
                }
                insert.executeBatch();
            }

            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO " + prefix + "auxprotect_invblob (blobid, ablob, hash) VALUES (?,?,?)")) {
                insert.setLong(1, 1);
                insert.setBytes(2, new byte[0]);
                insert.setInt(3, 1);
                insert.addBatch();

                insert.setLong(1, 2);
                insert.setBytes(2, allByteValues(100 * 1024));
                insert.setInt(3, 2);
                insert.addBatch();

                insert.setLong(1, 3);
                insert.setNull(2, Types.BLOB);
                insert.setInt(3, 3);
                insert.addBatch();
                insert.executeBatch();
            }

            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO " + prefix + "auxprotect_uids (value, id) VALUES (?,?)")) {
                insert.setString(1, "$a5c3f1e0-0000-0000-0000-000000000001");
                insert.setInt(2, 1);
                insert.addBatch();
                insert.setString(1, "\u00dcser Name");
                insert.setInt(2, 2);
                insert.addBatch();
                insert.executeBatch();
            }

            if (hasTable(connection, prefix + "auxprotect_future_table")) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("INSERT INTO " + prefix + "auxprotect_future_table (a) VALUES (7)");
                }
            }
            connection.commit();
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }

    private static byte[] allByteValues(int length) {
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            bytes[i] = (byte) (i % 256);
        }
        return bytes;
    }

    private static boolean hasTable(Connection connection, String name) throws SQLException {
        try (ResultSet rs = connection.getMetaData().getTables(connection.getCatalog(), null, name,
                new String[]{"TABLE"})) {
            while (rs.next()) {
                // The name is a LIKE pattern to the driver, and its underscores match anything.
                if (name.equalsIgnoreCase(rs.getString("TABLE_NAME"))) {
                    return true;
                }
            }
            return false;
        }
    }

    private static void compareTables(Connection expected, String expectedTable, Connection actual, String actualTable)
            throws SQLException {
        try (Statement left = expected.createStatement(); Statement right = actual.createStatement();
             ResultSet expectedRs = left.executeQuery("SELECT * FROM " + expectedTable + " ORDER BY 1");
             ResultSet actualRs = right.executeQuery("SELECT * FROM " + actualTable + " ORDER BY 1")) {
            ResultSetMetaData expectedMeta = expectedRs.getMetaData();
            ResultSetMetaData actualMeta = actualRs.getMetaData();
            assertEquals(actualTable + ": column count", expectedMeta.getColumnCount(), actualMeta.getColumnCount());
            for (int i = 1; i <= expectedMeta.getColumnCount(); i++) {
                assertEquals(actualTable + ": column " + i, expectedMeta.getColumnLabel(i).toLowerCase(),
                        actualMeta.getColumnLabel(i).toLowerCase());
            }
            long row = 0;
            while (expectedRs.next()) {
                assertTrue(actualTable + ": missing row " + row, actualRs.next());
                row++;
                for (int i = 1; i <= expectedMeta.getColumnCount(); i++) {
                    Object expectedValue = expectedRs.getObject(i);
                    Object actualValue = actualRs.getObject(i);
                    if (expectedValue instanceof byte[] expectedBytes) {
                        assertNotNull(actualTable + ": row " + row + " column " + i, actualValue);
                        assertArrayEquals(actualTable + ": row " + row + " column " + i,
                                expectedBytes, (byte[]) actualValue);
                    } else if (expectedValue instanceof Number expectedNumber
                            && actualValue instanceof Number actualNumber) {
                        // The two drivers return different number types for the same value.
                        assertEquals(actualTable + ": row " + row + " column " + i,
                                expectedNumber.longValue(), actualNumber.longValue());
                    } else {
                        assertEquals(actualTable + ": row " + row + " column " + i, expectedValue, actualValue);
                    }
                }
            }
            assertFalse(actualTable + ": extra rows", actualRs.next());
        }
    }

    @Test
    public void copyAll_withHandBuiltSchemas_roundTripsEveryTable() throws Exception {
        try (Connection source = open("source.db");
             Connection middle = openMariaDb("copier_roundtrip");
             Connection back = open("back.db")) {
            createTables(source, "", true);
            createTables(middle, "srv_", true);
            createTables(back, "", true);
            populate(source, "");

            List<String> skipped = new ArrayList<>();
            Map<String, Long> batchProgress = new LinkedHashMap<>();
            TableCopier.ProgressListener listener = new TableCopier.ProgressListener() {
                @Override
                public void table(String baseName, long rows) {
                    batchProgress.put(baseName, rows);
                }

                @Override
                public void skipped(String baseName) {
                    skipped.add(baseName);
                }
            };

            Map<String, Long> copied = TableCopier.copyAll(source, "", middle, "srv_", 5000, listener);
            assertTrue(skipped.isEmpty());
            assertEquals(MAIN_ROWS, (long) copied.get("auxprotect_main"));
            assertEquals(3L, (long) copied.get("auxprotect_invblob"));
            assertEquals(2L, (long) copied.get("auxprotect_uids"));
            assertEquals(1L, (long) copied.get("auxprotect_future_table"));
            assertFalse("the lock table must never be copied", copied.containsKey("auxprotect_migration_lock"));
            assertEquals("two batch callbacks plus one at the end of the table", MAIN_ROWS, (long) batchProgress.get("auxprotect_main"));

            Map<String, Long> backCopy = TableCopier.copyAll(middle, "srv_", back, "", 5000, null);
            assertEquals(copied, backCopy);

            for (String table : List.of("auxprotect_main", "auxprotect_invblob", "auxprotect_uids",
                    "auxprotect_future_table")) {
                compareTables(source, table, back, table);
                compareTables(source, table, middle, "srv_" + table);
            }
        }
    }

    @Test
    public void copyAll_mariaDbSource_streamsRowsAndRestoresTheWriteTimeout() throws Exception {
        try (Connection source = openMariaDb("copier_streaming");
             Connection destination = open("streaming-destination.db")) {
            createMain(source, "");
            createMain(destination, "");
            insertRows(source, 1200);

            List<String> events = new ArrayList<>();
            assertEquals(Map.of("auxprotect_main", 1200L),
                    TableCopier.copyAll(recording(source, events), "", destination, "", 512, null));

            compareTables(source, "auxprotect_main", destination, "auxprotect_main");
            int raised = events.indexOf("plain: SET SESSION net_write_timeout = 3600");
            int fetchSize = events.indexOf("forward only: fetchSize " + Integer.MIN_VALUE);
            int select = events.indexOf("forward only: SELECT time, uid, data FROM auxprotect_main");
            assertTrue("the write timeout has to be raised before the rows are read: " + events,
                    raised >= 0 && raised < select);
            assertTrue("the rows have to be streamed from a forward only statement: " + events,
                    fetchSize >= 0 && fetchSize < select);
            try (Statement statement = source.createStatement();
                 ResultSet rs = statement.executeQuery(
                         "SELECT @@SESSION.net_write_timeout, @@GLOBAL.net_write_timeout")) {
                assertTrue(rs.next());
                assertTrue("setup: the server's own value must differ from the raised one", rs.getInt(2) != 3600);
                assertEquals("the session has to be back at the server's value", rs.getInt(2), rs.getInt(1));
            }
        }
    }

    @Test
    public void copyAll_sqliteSource_usesAPlainStatementWithTheBatchSize() throws Exception {
        try (Connection source = open("plain-source.db");
             Connection destination = openMariaDb("copier_plain")) {
            createMain(source, "");
            createMain(destination, "srv_");
            insertRows(source, 1200);

            List<String> events = new ArrayList<>();
            assertEquals(Map.of("auxprotect_main", 1200L),
                    TableCopier.copyAll(recording(source, events), "", destination, "srv_", 512, null));

            compareTables(source, "auxprotect_main", destination, "srv_auxprotect_main");
            int fetchSize = events.indexOf("plain: fetchSize 512");
            int select = events.indexOf("plain: SELECT time, uid, data FROM auxprotect_main");
            assertTrue("an SQLite source is read by a plain statement with the batch size: " + events,
                    fetchSize >= 0 && fetchSize < select);
            assertFalse("an SQLite source has no write timeout to raise: " + events,
                    events.stream().anyMatch(event -> event.contains("net_write_timeout")));
        }
    }

    private static void insertRows(Connection connection, int rows) throws SQLException {
        connection.setAutoCommit(false);
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO auxprotect_main (time, uid, data) VALUES (?,?,?)")) {
            for (int i = 1; i <= rows; i++) {
                insert.setLong(1, i);
                insert.setInt(2, i % 10);
                insert.setString(3, i % 3 == 0 ? null : "row \u00e9 " + i);
                insert.addBatch();
            }
            insert.executeBatch();
            connection.commit();
        } finally {
            connection.setAutoCommit(true);
        }
    }

    /**
     * Passes every call through to the real connection and records what its statements are asked to do.
     */
    private static Connection recording(Connection real, List<String> events) {
        return (Connection) Proxy.newProxyInstance(
                TestTableCopier.class.getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    Object result = invoke(real, method, args);
                    if (!"createStatement".equals(method.getName())) {
                        return result;
                    }
                    String kind = args == null ? "plain"
                            : args[0].equals(ResultSet.TYPE_FORWARD_ONLY)
                            && args[1].equals(ResultSet.CONCUR_READ_ONLY) ? "forward only" : "other";
                    return recordingStatement((Statement) result, kind, events);
                });
    }

    private static Statement recordingStatement(Statement real, String kind, List<String> events) {
        return (Statement) Proxy.newProxyInstance(
                TestTableCopier.class.getClassLoader(), new Class<?>[]{Statement.class},
                (proxy, method, args) -> {
                    if ("setFetchSize".equals(method.getName())) {
                        events.add(kind + ": fetchSize " + args[0]);
                    } else if (method.getName().startsWith("execute") && args != null) {
                        events.add(kind + ": " + args[0]);
                    }
                    return invoke(real, method, args);
                });
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    @Test
    public void listTables_filtersLockTempAndForeignTables() throws Exception {
        try (Connection source = open("list.db")) {
            createTables(source, "", true);
            try (Statement statement = source.createStatement()) {
                statement.execute("CREATE TABLE auxprotect_uids_aptemp (value VARCHAR(255))");
            }
            assertEquals(List.of("auxprotect_future_table", "auxprotect_invblob", "auxprotect_lasts", "auxprotect_main",
                            "auxprotect_uids", "auxprotect_version"),
                    TableCopier.listTables(source, ""));
            assertEquals(List.of(), TableCopier.listTables(source, "srv_"));
        }
    }

    @Test
    public void hasData_emptyTables_falseAndOneRow_true() throws Exception {
        try (Connection connection = open("data.db")) {
            assertHasDataOnlyWithARow(connection);
        }
    }

    @Test
    public void hasData_onMariaDb_emptyTables_falseAndOneRow_true() throws Exception {
        try (Connection connection = openMariaDb("copier_has_data")) {
            assertHasDataOnlyWithARow(connection);
        }
    }

    private static void assertHasDataOnlyWithARow(Connection connection) throws SQLException {
        createTables(connection, "", true);
        assertFalse("a table with only the lock table filled is still empty",
                fillLockAndForeign(connection));
        assertFalse("the version and last-key rows a fresh install writes are not data",
                fillBookkeeping(connection));
        try (Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO auxprotect_future_table (a) VALUES (1)");
        }
        assertTrue(TableCopier.hasData(connection, ""));
    }

    private static boolean fillBookkeeping(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO auxprotect_version (time, version) VALUES (1, 20)");
            statement.execute("INSERT INTO auxprotect_lasts (name, value) VALUES (1, 2)");
        }
        return TableCopier.hasData(connection, "");
    }

    private static boolean fillLockAndForeign(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO auxprotect_migration_lock (name, acquired) VALUES ('migration', 1)");
            statement.execute("INSERT INTO otherplugin_x (a) VALUES (1)");
        }
        return TableCopier.hasData(connection, "");
    }

    @Test
    public void dropAll_prefixedDatabase_dropsOnlyAuxProtectTables() throws Exception {
        try (Connection connection = openMariaDb("copier_drop_all")) {
            createTables(connection, "srv_", true);
            TableCopier.dropAll(connection, "srv_");
            assertEquals(List.of(), TableCopier.listTables(connection, "srv_"));
            assertTrue(hasTable(connection, "srv_otherplugin_x"));
            assertTrue("the migration lock table must survive", hasTable(connection, "srv_auxprotect_migration_lock"));
        }
    }

    @Test
    public void copyAll_destinationMissingTable_reportsSkippedNotFailure() throws Exception {
        try (Connection source = open("skip-source.db");
             Connection destination = openMariaDb("copier_skipped")) {
            createTables(source, "", true);
            createTables(destination, "srv_", false);
            populate(source, "");

            List<String> skipped = new ArrayList<>();
            Map<String, Long> copied = TableCopier.copyAll(source, "", destination, "srv_", 5000,
                    new TableCopier.ProgressListener() {
                        @Override
                        public void table(String baseName, long rows) {
                        }

                        @Override
                        public void skipped(String baseName) {
                            skipped.add(baseName);
                        }
                    });
            assertEquals(List.of("auxprotect_future_table"), skipped);
            assertFalse(copied.containsKey("auxprotect_future_table"));
            assertFalse(hasTable(destination, "srv_auxprotect_future_table"));
            assertEquals(MAIN_ROWS, (long) copied.get("auxprotect_main"));
        }
    }

    @Test
    public void copyAll_destinationMissingColumn_throwsAndKeepsDestinationRows() throws Exception {
        try (Connection source = open("missing-column-source.db");
             Connection destination = openMariaDb("copier_missing_column")) {
            createTables(source, "", false);
            populate(source, "");
            try (Statement statement = destination.createStatement()) {
                statement.execute("CREATE TABLE srv_auxprotect_main (time BIGINT PRIMARY KEY, uid INTEGER)");
                statement.execute("INSERT INTO srv_auxprotect_main (time, uid) VALUES (1, 1)");
            }

            SQLException e = assertThrows(SQLException.class,
                    () -> TableCopier.copyAll(source, "", destination, "srv_", 5000, null));
            assertEquals("Column data of auxprotect_main does not exist in the destination.", e.getMessage());

            try (Statement statement = destination.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM srv_auxprotect_main")) {
                assertTrue(rs.next());
                assertEquals("the destination's own rows must survive a refused copy", 1, rs.getInt(1));
            }
        }
    }

    @Test
    public void copyAll_failureMidTable_rollsBackDestinationTable() throws Exception {
        try (Connection source = open("rollback-source.db");
             Connection destination = openMariaDb("copier_rollback")) {
            createTables(source, "", false);
            populate(source, "");
            try (Statement statement = destination.createStatement()) {
                statement.execute("CREATE TABLE srv_auxprotect_main"
                        + " (time BIGINT PRIMARY KEY, uid INTEGER, data LONGTEXT NOT NULL)");
                statement.execute("INSERT INTO srv_auxprotect_main (time, uid, data) VALUES (-1, -1, 'keep me')");
            }

            assertThrows(SQLException.class,
                    () -> TableCopier.copyAll(source, "", destination, "srv_", 500, null));

            try (Statement statement = destination.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT time, data FROM srv_auxprotect_main")) {
                assertTrue(rs.next());
                assertEquals("only the pre-existing row may remain after the rollback", -1L, rs.getLong(1));
                assertEquals("keep me", rs.getString(2));
                assertFalse(rs.next());
            }
        }
    }

    @Test
    public void copyAll_200KilobyteBlob_bytesAreUnchanged() throws Exception {
        byte[] blob = new byte[200_000];
        for (int i = 0; i < blob.length; i++) {
            blob[i] = (byte) (i * 31);
        }

        try (Connection source = open("large-blob-source.db");
             Connection destination = openMariaDb("copier_large_blob")) {
            createTables(source, "", false);
            createTables(destination, "srv_", false);
            try (PreparedStatement insert = source.prepareStatement(
                    "INSERT INTO auxprotect_invblob (blobid, ablob, hash) VALUES (?,?,?)")) {
                insert.setLong(1, 1);
                insert.setBytes(2, blob);
                insert.setInt(3, 1);
                insert.executeUpdate();
            }

            Map<String, Long> copied = TableCopier.copyAll(source, "", destination, "srv_", 5000, null);
            assertEquals(1L, (long) copied.get("auxprotect_invblob"));

            try (Statement statement = destination.createStatement();
                 ResultSet rs = statement.executeQuery(
                         "SELECT ablob FROM srv_auxprotect_invblob WHERE blobid=1")) {
                assertTrue(rs.next());
                byte[] copiedBlob = rs.getBytes(1);
                assertNotNull(copiedBlob);
                assertEquals("the copied value must keep its length", 200_000, copiedBlob.length);
                assertArrayEquals("the copied value must be byte for byte identical", blob, copiedBlob);
            }
        }
    }

    @Test
    public void copyAll_batchSizeOne_flushesEveryRow() throws Exception {
        try (Connection source = open("small-batch-source.db");
             Connection destination = openMariaDb("copier_small_batch")) {
            createTables(source, "", false);
            createTables(destination, "srv_", false);
            try (Statement statement = source.createStatement()) {
                statement.execute("INSERT INTO auxprotect_main (time, uid, data) VALUES (1, 1, 'a')");
                statement.execute("INSERT INTO auxprotect_main (time, uid, data) VALUES (2, 2, NULL)");
            }
            List<Long> calls = new ArrayList<>();
            TableCopier.copyAll(source, "", destination, "srv_", 1, new TableCopier.ProgressListener() {
                @Override
                public void table(String baseName, long rows) {
                    if (baseName.equals("auxprotect_main")) {
                        calls.add(rows);
                    }
                }

                @Override
                public void skipped(String baseName) {
                }
            });
            assertEquals(Arrays.asList(1L, 2L, 2L), calls);
            try (Statement statement = destination.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM srv_auxprotect_main")) {
                assertTrue(rs.next());
                assertEquals(2, rs.getInt(1));
            }
        }
    }
}
