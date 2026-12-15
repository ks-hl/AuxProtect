package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.PlatformType;
import dev.heliosares.auxprotect.utils.TestPlugin;
import dev.kshl.kshlib.function.ConnectionFunction;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.sql.Blob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * The table prefix must be in place before {@code SQLManager.instance} is published, because every
 * {@code Table.toString()} taken during construction resolves through that singleton. The vacuum
 * must point SQLite's temporary directory at the data folder and must never fail startup.
 */
public class TestSQLManager {

    @Test
    public void runWhenReady_notReady_taskIsNotHandedOverUntilReadyCompletes() {
        CompletableFuture<Void> ready = new CompletableFuture<>();
        List<Runnable> async = new ArrayList<>();
        AtomicInteger runs = new AtomicInteger();
        SQLManager.runWhenReady(ready, () -> true, async::add, runs::incrementAndGet);
        assertTrue(async.isEmpty());
        ready.complete(null);
        assertEquals(1, async.size());
        async.get(0).run();
        assertEquals(1, runs.get());
    }

    @Test
    public void runWhenReady_alreadyReady_taskIsHandedOverImmediately() {
        List<Runnable> async = new ArrayList<>();
        SQLManager.runWhenReady(CompletableFuture.completedFuture(null), () -> true, async::add, () -> {
        });
        assertEquals(1, async.size());
    }

    @Test
    public void runWhenReady_disabledWhenReady_taskIsDropped() {
        CompletableFuture<Void> ready = new CompletableFuture<>();
        List<Runnable> async = new ArrayList<>();
        SQLManager.runWhenReady(ready, () -> false, async::add, () -> {
        });
        ready.complete(null);
        assertTrue(async.isEmpty());
    }

    @Test
    public void runWhenReady_neverReady_taskNeverRuns() {
        CompletableFuture<Void> ready = new CompletableFuture<>();
        List<Runnable> async = new ArrayList<>();
        SQLManager.runWhenReady(ready, () -> true, async::add, () -> {
        });
        assertTrue(async.isEmpty());
    }

    @Test
    public void runWhenReady_failedReady_taskNeverRuns() {
        CompletableFuture<Void> ready = new CompletableFuture<>();
        List<Runnable> async = new ArrayList<>();
        SQLManager.runWhenReady(ready, () -> true, async::add, () -> {
        });
        ready.completeExceptionally(new SQLException("x"));
        assertTrue(async.isEmpty());
    }

    @Test
    public void runWhenReady_asyncThrows_doesNotEscape() {
        CompletableFuture<Void> ready = new CompletableFuture<>();
        SQLManager.runWhenReady(ready, () -> true, r -> {
            throw new IllegalStateException("boom");
        }, () -> {
        });
        ready.complete(null);
    }

    @Test
    public void tickBeforeTheManagerIsReadyDoesNothing() throws Exception {
        var field = SQLManager.class.getDeclaredField("instance");
        field.setAccessible(true);
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            Object previous = field.get(null);
            File directory = MigrationFixtures.newDirectory();
            File file = new File(directory, "second.db");
            SQLManager second = null;
            Connection connection = null;
            try {
                second = new SQLManager(plugin, null, null, null, file, null, null);
                connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
                second.init(connection);
                assertFalse("KshLib is not ready until its init transaction commits", second.isReady());
                assertTrue(second.isConnectedAndInitDone());
                second.tick(true);
            } finally {
                if (connection != null) connection.close();
                if (second != null) second.close();
                field.set(null, previous);
            }
        }
    }

    @Test
    public void SQLManager_constructWithPrefix_uidTableNameIsPrefixed() throws Exception {
        File directory = MigrationFixtures.newDirectory();
        SQLManager prefixed = null;
        SQLManager unprefixed = null;
        try {
            prefixed = new SQLManager(stubPlugin(directory), null, null, "ap", new File(directory, "prefixed.db"), null, null);
            assertTrue("uid table must carry the prefix during construction",
                    prefixed.getUidManager().getTableName().startsWith("ap_"));

            unprefixed = new SQLManager(stubPlugin(directory), null, null, null, new File(directory, "plain.db"), null, null);
            assertFalse("an empty prefix must leave the uid table bare",
                    unprefixed.getUidManager().getTableName().startsWith("ap_"));
            assertTrue("an empty prefix must leave the uid table bare",
                    unprefixed.getUidManager().getTableName().startsWith("auxprotect"));
        } finally {
            if (prefixed != null) prefixed.close();
            if (unprefixed != null) unprefixed.close();
            var field = SQLManager.class.getDeclaredField("instance");
            field.setAccessible(true);
            field.set(null, null);
        }
    }

    @Test
    public void serverVersion_sqlite_isAThreePointVersion() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "server-version.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            String version = plugin.getSqlManager().getServerVersion();
            assertNotNull("version must be read", version);
            assertTrue("version was " + version, version.matches("^3\\.\\d+.*"));
        }
    }

    @Test
    public void backup_rowWrittenJustBefore_isInTheBackupFileWithoutACheckpoint() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "backup-source.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            SQLManager sql = plugin.getSqlManager();
            String lasts = Table.AUXPROTECT_LASTS.toString();
            sql.execute((ConnectionFunction<Boolean>) c -> {
                sql.execute(c, "INSERT INTO " + lasts + " (name, value) VALUES (?, ?)", 31, 424242L);
                return true;
            }, 3000L);

            String path = sql.execute((ConnectionFunction<String>) c -> sql.backup(c), 3000L);
            assertNotNull("a successful backup returns its path", path);
            assertTrue(new File(path).isFile());
            assertTrue(new File(path).getName(), new File(path).getName().matches("^backup-v22-\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}(-\\d+)?\\.db$"));
            try (Connection c = TestMigration.openConnection(new File(path))) {
                assertEquals("the row must be in the backup", 1,
                        TestMigration.count(c, "SELECT COUNT(*) FROM " + lasts + " WHERE name = 31 AND value = 424242"));
            }
        }
    }

    @Test
    public void backup_twiceBackToBack_makesTwoDifferentFiles() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "backup-twice.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            SQLManager sql = plugin.getSqlManager();
            String first = sql.execute((ConnectionFunction<String>) c -> sql.backup(c), 3000L);
            String second = sql.execute((ConnectionFunction<String>) c -> sql.backup(c), 3000L);
            assertNotNull(first);
            assertNotNull(second);
            assertTrue(!first.equals(second));
            assertTrue(new File(first).isFile());
            assertTrue(new File(second).isFile());
        }
    }

    @Test
    public void measureLatency_sqlite_returnsTenSamples() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "latency.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            long[] samples = plugin.getSqlManager().measureLatency(10, 3000);
            assertEquals(10, samples.length);
            for (long sample : samples) {
                assertTrue(sample >= 0);
            }
            String report = java.nio.file.Files.readString(new File(
                    dev.heliosares.auxprotect.core.commands.DumpCommand.dump(plugin, false, false, false, false)).toPath());
            for (String line : report.split("\n")) {
                assertFalse(line, line.startsWith("Latency:"));
            }
        }
    }

    @Test
    public void applyTempStoreDirectory_setsPragmaToDataFolder() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "tempstore.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            assertEquals("init() has to point SQLite at the plugin data folder",
                    plugin.getDataFolder().getAbsolutePath(), readTempStoreDirectory(file));

            File other = new File(MigrationFixtures.newDirectory(), "elsewhere");
            try (Connection connection = TestMigration.openConnection(file)) {
                plugin.getSqlManager().applyTempStoreDirectory(connection, other);
            }

            assertEquals("the pragma has to take the folder it is given",
                    other.getAbsolutePath(), readTempStoreDirectory(file));
        }
    }

    @Test
    public void applyTempStoreDirectory_uncreatableFolder_doesNotThrow() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "tempstore-bad.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            File before = new File(readTempStoreDirectory(file));
            try (Connection connection = TestMigration.openConnection(file)) {
                plugin.getSqlManager().applyTempStoreDirectory(connection, new File("/dev/null/not-a-dir"));
            }
            assertEquals("a folder that cannot be created must leave the previous setting alone",
                    before.getAbsolutePath(), new File(readTempStoreDirectory(file)).getAbsolutePath());
        }
    }

    @Test
    public void vacuum_sqliteFull_doesNotThrowAndDoesNotStamp() throws Exception {
        assertVacuumFailureIsSkipped(new SQLException("disk full", "SQLITE_FULL", 13));
    }

    @Test
    public void vacuum_otherSqlError_doesNotThrowAndDoesNotStamp() throws Exception {
        assertVacuumFailureIsSkipped(new SQLException("unable to open database file", "SQLITE_IOERR", 10));
    }

    private void assertVacuumFailureIsSkipped(SQLException failure) throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "vacuum-" + failure.getErrorCode() + ".db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null);
             Connection connection = TestMigration.openConnection(file)) {
            SQLManager sql = plugin.getSqlManager();
            long before = sql.getLast(connection, SQLManager.LastKeys.VACUUM);
            boolean[] fired = new boolean[1];
            SQLManager.vacuumStatementHook = () -> {
                fired[0] = true;
                throw failure;
            };
            try {
                sql.vacuum(connection);
            } finally {
                SQLManager.vacuumStatementHook = null;
            }
            assertTrue("the vacuum must reach the statement, not return early", fired[0]);
            long after = sql.getLast(connection, SQLManager.LastKeys.VACUUM);
            assertTrue("a skipped vacuum must not be stamped, was " + after, after <= 0);
            assertEquals("a skipped vacuum must not change the stored time", before, after);
        }
    }

    private static final long NULL_ROW = 1_700_000_000_001L * Snowflake.COUNTER_FACTOR;
    private static final long EMPTY_ROW = 1_700_000_000_002L * Snowflake.COUNTER_FACTOR;
    private static final long BINARY_ROW = 1_700_000_000_003L * Snowflake.COUNTER_FACTOR;
    private static final long MISSING_ROW = 1_700_000_000_004L * Snowflake.COUNTER_FACTOR;
    private static final byte[] BINARY = {0x00, 0x7f, (byte) 0xff};

    @Test
    public void readInlineBlob_mysqlNullBlob_returnsNullWithoutOpeningStream() throws Exception {
        AtomicInteger reads = new AtomicInteger();
        assertNull(SQLManager.readInlineBlob(mysqlRow(null, reads), true));
        assertEquals("the MySQL blob must be read exactly once", 1, reads.get());
    }

    @Test
    public void readInlineBlob_mysqlZeroLengthBlob_returnsEmptyArray() throws Exception {
        assertArrayEquals(new byte[0], SQLManager.readInlineBlob(mysqlRow(blobOf(new byte[0], null, null), null), true));
    }

    @Test
    public void readInlineBlob_mysqlBinaryBlob_returnsExactBytes() throws Exception {
        assertArrayEquals(BINARY, SQLManager.readInlineBlob(mysqlRow(blobOf(BINARY, null, null), null), true));
    }

    @Test
    public void readInlineBlob_mysqlNonNullBlob_opensAndClosesStreamOnce() throws Exception {
        AtomicInteger opened = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        byte[] read = SQLManager.readInlineBlob(mysqlRow(blobOf(BINARY, opened, closed), null), true);
        assertArrayEquals(BINARY, read);
        assertEquals("one stream must be opened", 1, opened.get());
        assertEquals("the stream must be closed", 1, closed.get());
    }

    @Test
    public void readInlineBlob_mysqlStreamIoFailure_throwsSqlExceptionWithCause() {
        Blob failing = blobOf(null, null, null, new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("boom");
            }
        });
        SQLException thrown = assertThrows(SQLException.class,
                () -> SQLManager.readInlineBlob(mysqlRow(failing, null), true));
        assertEquals("Failed to read ablob", thrown.getMessage());
        assertTrue(thrown.getCause() instanceof IOException);
    }

    @Test
    public void getBlob_sqliteNullZeroBinaryAndMissingRows_returnsEachValueOrNull() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "single-blob.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            insertPositionRows(file);
            SQLManager sql = plugin.getSqlManager();
            assertNull("SQL NULL must stay null", sql.getBlob(positionEntry(sql, NULL_ROW)));
            assertArrayEquals("zero-length bytes must stay empty", new byte[0], sql.getBlob(positionEntry(sql, EMPTY_ROW)));
            assertArrayEquals("binary bytes must be exact", BINARY, sql.getBlob(positionEntry(sql, BINARY_ROW)));
            assertNull("a missing time must yield null", sql.getBlob(positionEntry(sql, MISSING_ROW)));
        }
    }

    @Test
    public void getMultipleBlobs_sqliteMixedRows_eachEntryGetsOwnValueInAnyOrder() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "bulk-blob.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            insertPositionRows(file);
            SQLManager sql = plugin.getSqlManager();
            long[][] orders = {{BINARY_ROW, NULL_ROW, EMPTY_ROW, MISSING_ROW}, {EMPTY_ROW, MISSING_ROW, BINARY_ROW, NULL_ROW}};
            for (long[] order : orders) {
                List<CapturingEntry> entries = new ArrayList<>();
                for (long snowflake : order) {
                    entries.add(new CapturingEntry(sql, snowflake));
                }
                sql.getMultipleBlobs(entries.toArray(new DbEntry[0]));
                for (CapturingEntry entry : entries) {
                    if (entry.snowflake == MISSING_ROW) {
                        assertEquals("a missing row must not be set", 0, entry.setCount);
                    } else {
                        assertEquals("each present entry must be set exactly once", 1, entry.setCount);
                    }
                }
                assertCaptured(entries, NULL_ROW, null);
                assertCaptured(entries, EMPTY_ROW, new byte[0]);
                assertCaptured(entries, BINARY_ROW, BINARY);
            }
        }
    }

    private static void assertCaptured(List<CapturingEntry> entries, long snowflake, byte[] expected) {
        for (CapturingEntry entry : entries) {
            if (entry.snowflake != snowflake) continue;
            if (expected == null) {
                assertNull("entry " + snowflake + " must receive null", entry.captured);
            } else {
                assertArrayEquals("entry " + snowflake + " must receive its own bytes", expected, entry.captured);
            }
        }
    }

    private static DbEntry positionEntry(SQLManager sql, long snowflake) {
        return new DbEntry(snowflake, 0, EntryAction.POS, true, null, 0, 0, 0, 0, 0, null, 0, null, sql);
    }

    private static void insertPositionRows(File file) throws SQLException {
        try (Connection connection = TestMigration.openConnection(file);
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO " + Table.AUXPROTECT_POSITION + " (time, ablob) VALUES (?, ?)")) {
            connection.setAutoCommit(false);
            long[] times = {NULL_ROW, EMPTY_ROW, BINARY_ROW};
            byte[][] values = {null, new byte[0], BINARY};
            for (int i = 0; i < times.length; i++) {
                statement.setLong(1, times[i]);
                statement.setBytes(2, values[i]);
                statement.addBatch();
            }
            statement.executeBatch();
            connection.commit();
        }
    }

    /**
     * Captures setBlob calls instead of reading the blob back, so a lazy re-read cannot hide a failure.
     */
    private static final class CapturingEntry extends DbEntry {
        final long snowflake;
        int setCount;
        byte[] captured;

        CapturingEntry(SQLManager sql, long snowflake) {
            super(snowflake, 0, EntryAction.POS, true, null, 0, 0, 0, 0, 0, null, 0, null, sql);
            this.snowflake = snowflake;
        }

        @Override
        public void setBlob(byte[] blob) {
            setCount++;
            captured = blob;
        }
    }

    private static ResultSet mysqlRow(Blob blob, AtomicInteger reads) {
        return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class}, (proxy, method, args) -> {
                    if (!"getBlob".equals(method.getName())) {
                        throw new UnsupportedOperationException("MySQL path must not call " + method.getName());
                    }
                    if (!"ablob".equals(args[0])) {
                        throw new AssertionError("unexpected label " + args[0]);
                    }
                    if (reads != null) reads.incrementAndGet();
                    return blob;
                });
    }

    private static Blob blobOf(byte[] bytes, AtomicInteger opened, AtomicInteger closed) {
        return blobOf(bytes, opened, closed, null);
    }

    private static Blob blobOf(byte[] bytes, AtomicInteger opened, AtomicInteger closed, InputStream failing) {
        return (Blob) Proxy.newProxyInstance(Blob.class.getClassLoader(), new Class<?>[]{Blob.class},
                (proxy, method, args) -> {
                    if (!"getBinaryStream".equals(method.getName())) {
                        throw new UnsupportedOperationException(method.getName());
                    }
                    if (opened != null) opened.incrementAndGet();
                    if (failing != null) return failing;
                    return new ByteArrayInputStream(bytes) {
                        @Override
                        public void close() throws IOException {
                            if (closed != null) closed.incrementAndGet();
                            super.close();
                        }
                    };
                });
    }

    private static String readTempStoreDirectory(File file) throws SQLException {
        try (Connection connection = TestMigration.openConnection(file);
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("PRAGMA temp_store_directory")) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    /**
     * Only the members touched by the constructor need a value; the rest are never called.
     */
    private static IAuxProtect stubPlugin(File dataFolder) {
        return (IAuxProtect) Proxy.newProxyInstance(IAuxProtect.class.getClassLoader(),
                new Class<?>[]{IAuxProtect.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getPlatform":
                            return PlatformType.SPIGOT;
                        case "getDataFolder":
                            return dataFolder;
                        default:
                            Class<?> type = method.getReturnType();
                            if (type == boolean.class) return false;
                            if (type == int.class) return 0;
                            if (type == long.class) return 0L;
                            return null;
                    }
                });
    }
}
