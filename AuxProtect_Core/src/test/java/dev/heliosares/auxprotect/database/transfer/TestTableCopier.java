package dev.heliosares.auxprotect.database.transfer;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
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
 * schemas by hand and copy SQLite to SQLite with two different prefixes.
 */
public class TestTableCopier {
    private static final int MAIN_ROWS = 12000;
    private static final String UIDS_DDL = " (value VARCHAR(255) UNIQUE, id INTEGER PRIMARY KEY AUTOINCREMENT UNIQUE)";
    private static final String INV_BLOB_DDL = " (blobid BIGINT PRIMARY KEY, ablob MEDIUMBLOB, hash INT)";
    private static final String MAIN_DDL = " (time BIGINT PRIMARY KEY, uid INTEGER, data LONGTEXT)";
    private static final String FUTURE_DDL = " (a INTEGER)";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private Connection open(String name) throws SQLException {
        File file = new File(folder.getRoot(), name);
        return DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
    }

    private static void createTables(Connection connection, String prefix, boolean withFuture) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE " + prefix + "auxprotect_main" + MAIN_DDL);
            statement.execute("CREATE TABLE " + prefix + "auxprotect_invblob" + INV_BLOB_DDL);
            statement.execute("CREATE TABLE " + prefix + "auxprotect_uids" + UIDS_DDL);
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
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            statement.setString(1, name);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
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
             Connection middle = open("middle.db");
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
    public void copyAll_mysqlOrMariaDbSource_streamsRowsAndSQLiteUsesTheBatchSize() throws Exception {
        try (Connection source = open("fetch-source.db");
             Connection destination = open("fetch-destination.db")) {
            for (Connection connection : List.of(source, destination)) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE auxprotect_main (time BIGINT PRIMARY KEY, uid INTEGER)");
                }
            }
            try (Statement statement = source.createStatement()) {
                statement.execute("INSERT INTO auxprotect_main (time, uid) VALUES (1, 1)");
            }

            for (String product : List.of("MySQL", "MariaDB")) {
                List<String> events = new ArrayList<>();
                Connection streaming = sourceReporting(source, product, events);
                assertEquals(Map.of("auxprotect_main", 1L),
                        TableCopier.copyAll(streaming, "", destination, "", 512, null));
                assertTrue(product + ": a streaming source must be opened forward only: " + events,
                        events.contains("createStatement:forwardOnly"));
                assertTrue(product + ": a streaming source must request the streaming fetch size: " + events,
                        events.contains("fetchSize:" + Integer.MIN_VALUE));
            }

            List<String> events = new ArrayList<>();
            Connection plain = sourceReporting(source, "SQLite", events);
            assertEquals(Map.of("auxprotect_main", 1L),
                    TableCopier.copyAll(plain, "", destination, "", 512, null));
            assertTrue("an ordinary source keeps the plain statement: " + events,
                    events.contains("createStatement:plain"));
            assertTrue("an ordinary source must request the batch size: " + events,
                    events.contains("fetchSize:512"));
        }
    }

    @Test
    public void copyAll_mysqlSource_raisesAndRestoresNetWriteTimeout() throws Exception {
        try (Connection source = open("timeout-source.db");
             Connection destination = open("timeout-destination.db")) {
            for (Connection connection : List.of(source, destination)) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE auxprotect_main (time BIGINT PRIMARY KEY, uid INTEGER)");
                }
            }
            try (Statement statement = source.createStatement()) {
                statement.execute("INSERT INTO auxprotect_main (time, uid) VALUES (1, 1)");
            }

            List<String> executed = new ArrayList<>();
            assertEquals(Map.of("auxprotect_main", 1L),
                    TableCopier.copyAll(timeoutRecordingSource(source, "MySQL", executed, 60), "", destination, "", 512, null));
            assertEquals(List.of(
                    "SELECT @@SESSION.net_write_timeout",
                    "SET SESSION net_write_timeout = 3600",
                    "SELECT * FROM auxprotect_main",
                    "SET SESSION net_write_timeout = 60"), executed);

            executed.clear();
            assertEquals(Map.of("auxprotect_main", 1L),
                    TableCopier.copyAll(timeoutRecordingSource(source, "SQLite", executed, 60), "", destination, "", 512, null));
            assertFalse("an SQLite source must run neither the read nor the SET: " + executed,
                    executed.stream().anyMatch(sql -> sql.contains("net_write_timeout")));
        }
    }

    @Test
    public void copyAll_nullNetWriteTimeout_readsButNeverSets() throws Exception {
        try (Connection source = open("null-timeout-source.db");
             Connection destination = open("null-timeout-destination.db")) {
            for (Connection connection : List.of(source, destination)) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE auxprotect_main (time BIGINT PRIMARY KEY, uid INTEGER)");
                }
            }
            try (Statement statement = source.createStatement()) {
                statement.execute("INSERT INTO auxprotect_main (time, uid) VALUES (1, 1)");
            }

            List<String> executed = new ArrayList<>();
            assertEquals(Map.of("auxprotect_main", 1L),
                    TableCopier.copyAll(timeoutRecordingSource(source, "MySQL", executed, null), "", destination, "", 512, null));
            assertTrue("the read must still run: " + executed,
                    executed.contains("SELECT @@SESSION.net_write_timeout"));
            assertEquals("a NULL read leaves nothing to restore, so nothing may be set",
                    List.of("SELECT @@SESSION.net_write_timeout", "SELECT * FROM auxprotect_main"), executed);
        }
    }

    /**
     * Wraps a real connection so it reports {@code product}, recording every statement that runs on
     * it and answering the net_write_timeout read with {@code netWriteTimeout}; a null value makes
     * the read return a NULL row.
     */
    private static Connection timeoutRecordingSource(Connection real, String product, List<String> executed,
                                                     Integer netWriteTimeout) throws SQLException {
        DatabaseMetaData realMeta = real.getMetaData();
        DatabaseMetaData meta = (DatabaseMetaData) Proxy.newProxyInstance(
                TestTableCopier.class.getClassLoader(), new Class<?>[]{DatabaseMetaData.class},
                (proxy, method, args) -> "getDatabaseProductName".equals(method.getName())
                        ? product : invoke(realMeta, method, args));
        return (Connection) Proxy.newProxyInstance(
                TestTableCopier.class.getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if ("getMetaData".equals(method.getName())) {
                        return meta;
                    }
                    if ("createStatement".equals(method.getName())) {
                        Statement statement = args != null && args.length == 2
                                ? real.createStatement((Integer) args[0], (Integer) args[1])
                                : real.createStatement();
                        return executingStatement(statement, executed, netWriteTimeout);
                    }
                    return invoke(real, method, args);
                });
    }

    private static Statement executingStatement(Statement real, List<String> executed, Integer netWriteTimeout) {
        return (Statement) Proxy.newProxyInstance(
                TestTableCopier.class.getClassLoader(), new Class<?>[]{Statement.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "setFetchSize":
                            return null;
                        case "executeQuery": {
                            String sql = (String) args[0];
                            executed.add(sql);
                            if (sql.contains("@@SESSION.net_write_timeout")) {
                                return netWriteTimeout == null ? nullIntResultSet() : singleIntResultSet(netWriteTimeout);
                            }
                            return invoke(real, method, args);
                        }
                        case "execute": {
                            executed.add((String) args[0]);
                            return true;
                        }
                        default:
                            return invoke(real, method, args);
                    }
                });
    }

    /** One row whose only column reads as NULL. */
    private static ResultSet nullIntResultSet() {
        boolean[] pending = {true};
        return (ResultSet) Proxy.newProxyInstance(
                TestTableCopier.class.getClassLoader(), new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "next": {
                            boolean more = pending[0];
                            pending[0] = false;
                            return more;
                        }
                        case "getInt":
                            return 0;
                        case "wasNull":
                            return true;
                        case "close":
                            return null;
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }

    private static ResultSet singleIntResultSet(int value) {
        boolean[] pending = {true};
        return (ResultSet) Proxy.newProxyInstance(
                TestTableCopier.class.getClassLoader(), new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "next": {
                            boolean more = pending[0];
                            pending[0] = false;
                            return more;
                        }
                        case "getInt":
                            return value;
                        case "wasNull":
                            return false;
                        case "close":
                            return null;
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }

    /**
     * Wraps a real connection so it reports {@code product} as its product name, recording which
     * statement overload and fetch size the copier asks for.
     */
    private static Connection sourceReporting(Connection real, String product, List<String> events) throws SQLException {
        DatabaseMetaData realMeta = real.getMetaData();
        DatabaseMetaData meta = (DatabaseMetaData) Proxy.newProxyInstance(
                TestTableCopier.class.getClassLoader(), new Class<?>[]{DatabaseMetaData.class},
                (proxy, method, args) -> "getDatabaseProductName".equals(method.getName())
                        ? product : invoke(realMeta, method, args));
        return (Connection) Proxy.newProxyInstance(
                TestTableCopier.class.getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if ("getMetaData".equals(method.getName())) {
                        return meta;
                    }
                    if ("createStatement".equals(method.getName())) {
                        events.add(args != null && args.length == 2 ? "createStatement:forwardOnly" : "createStatement:plain");
                        return recordingStatement(real.createStatement(), events);
                    }
                    return invoke(real, method, args);
                });
    }

    private static Statement recordingStatement(Statement real, List<String> events) {
        return (Statement) Proxy.newProxyInstance(
                TestTableCopier.class.getClassLoader(), new Class<?>[]{Statement.class},
                (proxy, method, args) -> {
                    if ("setFetchSize".equals(method.getName())) {
                        events.add("fetchSize:" + args[0]);
                        return null;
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
        try (Connection connection = open("drop.db")) {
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
             Connection destination = open("skip-destination.db")) {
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
             Connection destination = open("missing-column-destination.db")) {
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
             Connection destination = open("rollback-destination.db")) {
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
             Connection destination = open("large-blob-destination.db")) {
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
             Connection destination = open("small-batch-destination.db")) {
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
