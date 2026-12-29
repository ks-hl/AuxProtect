package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import dev.kshl.kshlib.exceptions.BusyException;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TestWriteQueue {
    private static final int ROWS = 1000;

    private static void queue(TestPlugin plugin) {
        for (int i = 0; i < ROWS; i++) {
            plugin.add(new DbEntry("$" + UUID.randomUUID(), EntryAction.COMMAND, false, "#target", ""));
        }
    }

    private static int count(File file) throws Exception {
        try (Connection c = TestMigration.openConnection(file); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM " + EntryAction.COMMAND.getTable())) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static void clearQueues() {
        for (Table t : Table.values()) t.queue.clear();
    }

    @Test
    public void forcedFlushWritesEveryQueuedRow() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "queue.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.pauseQueue();
            try {
                queue(plugin);
                plugin.drainForShutdown();
                assertEquals("rows stored", ROWS, count(file));
                assertEquals("queue size", 0, plugin.queueSize());
            } finally {
                clearQueues();
            }
        }
    }

    @Test
    public void close_copyOfTheDatabaseFileAlone_holdsEveryRow() throws Exception {
        File directory = MigrationFixtures.newDirectory();
        File file = new File(directory, "closed.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.pauseQueue();
            queue(plugin);
            plugin.drainForShutdown();
        } finally {
            clearQueues();
        }
        File copy = new File(directory, "copy.db");
        Files.copy(file.toPath(), copy.toPath());
        assertEquals(ROWS, count(copy));
    }

    @Test
    public void close_logCannotBeMoved_warnsAndStillCloses() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "closed-busy.db");
        List<String> warnings = new CopyOnWriteArrayList<>();
        TestPlugin plugin = new TestPlugin(null, null, null, file, null, null) {
            @Override
            public void warning(String message) {
                if (warnings != null) warnings.add(message);
            }
        };
        try (Connection reader = TestMigration.openConnection(file); Statement statement = reader.createStatement()) {
            reader.setAutoCommit(false);
            try (ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM auxprotect_uids")) {
                assertTrue(rs.next());
                plugin.pauseQueue();
                queue(plugin);
                plugin.drainForShutdown();
                plugin.close();
            }
        } finally {
            clearQueues();
        }
        assertTrue(plugin.getSqlManager().isClosed());
        assertEquals(warnings.toString(), 1, warnings.stream().filter(w -> w.contains("auxprotect.db-wal")).count());
        assertEquals("the rows are in the log and the file together", ROWS, count(file));
    }

    @Test
    public void regularFlushWritesMoreThanOneBatch() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "queue-regular.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.pauseQueue();
            try {
                queue(plugin);
                plugin.drain();
                assertTrue("rows stored", count(file) > 128);
            } finally {
                clearQueues();
            }
        }
    }

    @Test
    public void failingInsertDoesNotEmptyTheQueue() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "queue-fail.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.pauseQueue();
            try {
                queue(plugin);
                try (Connection c = TestMigration.openConnection(file); Statement s = c.createStatement()) {
                    s.execute("DROP TABLE " + EntryAction.COMMAND.getTable());
                }
                plugin.drainForShutdown();
                assertEquals("queue size", ROWS, plugin.queueSize());
            } finally {
                clearQueues();
            }
        }
    }

    private static String column(File file, String table, String column) throws Exception {
        try (Connection c = TestMigration.openConnection(file); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT " + column + " FROM " + table)) {
            assertTrue("a row in " + table, rs.next());
            return rs.getString(1);
        }
    }

    private static void storeNonAscii(TestPlugin plugin) throws Exception {
        plugin.pauseQueue();
        plugin.add(new DbEntry("$" + UUID.randomUUID(), EntryAction.CHAT, false, "", "\u043f\u0440\u0438\u0432\u0435\u0442 \u043c\u0438\u0440 \u2713"));
        plugin.add(new DbEntry("$" + UUID.randomUUID(), EntryAction.COMMAND, false, "/me caf\u00e9 \u2713", ""));
        plugin.drainForShutdown();
    }

    @Test
    public void nonAsciiDataAndTargetAreStoredAsTyped() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "queue-unicode.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            try {
                storeNonAscii(plugin);
                assertEquals("chat data", "\u043f\u0440\u0438\u0432\u0435\u0442 \u043c\u0438\u0440 \u2713",
                        column(file, EntryAction.CHAT.getTable().toString(), "data"));
                assertEquals("command target", "/me caf\u00e9 \u2713",
                        column(file, EntryAction.COMMAND.getTable().toString(), "target"));
            } finally {
                clearQueues();
            }
        }
    }

    @Test
    public void sanitizeUnicodeOn_replacesNonAscii() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "queue-unicode-on.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null, "SanitizeUnicode: true\n")) {
            try {
                storeNonAscii(plugin);
                assertEquals("chat data", "\u00bf\u00bf\u00bf\u00bf\u00bf\u00bf \u00bf\u00bf\u00bf \u00bf",
                        column(file, EntryAction.CHAT.getTable().toString(), "data"));
                assertEquals("command target", "/me caf\u00bf \u00bf",
                        column(file, EntryAction.COMMAND.getTable().toString(), "target"));
            } finally {
                clearQueues();
            }
        }
    }

    @Test
    public void oneBadEntryDoesNotLoseTheRestOfItsBatch() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "queue-bad-entry.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.pauseQueue();
            try {
                for (int n = 0; n < 3; n++) {
                    plugin.add(new DbEntry("$" + UUID.randomUUID(), EntryAction.CHAT, false, "#target", "ok " + n));
                }
                plugin.add(new DbEntry("$" + UUID.randomUUID(), EntryAction.CHAT, false, "#target", "bad") {
                    @Override
                    public String getData() {
                        throw new IllegalStateException("cannot be written");
                    }
                });
                for (int n = 3; n < 5; n++) {
                    plugin.add(new DbEntry("$" + UUID.randomUUID(), EntryAction.CHAT, false, "#target", "ok " + n));
                }
                plugin.drainForShutdown();
                try (Connection c = TestMigration.openConnection(file); Statement s = c.createStatement();
                     ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM " + EntryAction.CHAT.getTable())) {
                    rs.next();
                    assertEquals("rows stored", 5, rs.getInt(1));
                }
                assertEquals("queue size", 0, plugin.queueSize());
            } finally {
                clearQueues();
            }
        }
    }

    /**
     * Writes strings to a list and fails the way a test asks.
     */
    private static final class FakeWriter extends QueueWriter<String> {
        final List<String> stored = new ArrayList<>();
        final Map<String, State> states = new HashMap<>();
        final Map<String, SQLException> refused = new HashMap<>();

        FakeWriter(Deque<String> queue, SQLManager sql) {
            super(queue, sql);
        }

        @Override
        void write(Connection connection, List<String> entries) throws SQLException {
            executing();
            for (String entry : entries) {
                if (refused.containsKey(entry)) throw refused.get(entry);
            }
            stored.addAll(entries);
        }

        @Override
        State state(String entry) {
            return states.computeIfAbsent(entry, k -> new State());
        }

        @Override
        String describe(String entry) {
            return entry;
        }
    }

    private static final SQLException DISK_FULL = new SQLException("disk full", null, 13);
    private static final SQLException LINK_FAILURE = new SQLException("link failure", "08S01");

    private static void withFakeWriter(BiConsumer<Deque<String>, FakeWriter> test) throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "queue-fake.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            Deque<String> queue = new ArrayDeque<>(List.of("a", "b", "c", "d"));
            test.accept(queue, new FakeWriter(queue, plugin.getSqlManager()));
        }
    }

    @Test
    public void writeBatch_oneEntryAlwaysFailsForUnknownReason_isSkippedAfterFiveBatches() throws Exception {
        withFakeWriter((queue, writer) -> {
            writer.refused.put("b", DISK_FULL);
            for (int i = 0; i < 4; i++) {
                assertEquals(new QueueWriter.Result(0, QueueWriter.Failure.OTHER), writer.writeBatch(null));
                assertEquals(List.of("a", "b", "c", "d"), List.copyOf(queue));
            }
            writer.writeBatch(null);
            assertEquals(List.of("a", "c", "d"), writer.stored);
            assertTrue(queue.isEmpty());
        });
    }

    @Test
    public void writeBatch_everyEntryFailsForUnknownReason_keepsAllInOrder() throws Exception {
        withFakeWriter((queue, writer) -> {
            for (String entry : List.copyOf(queue)) writer.refused.put(entry, DISK_FULL);
            for (int i = 0; i < 23; i++) writer.writeBatch(null);
            assertEquals(List.of("a", "b", "c", "d"), List.copyOf(queue));
            writer.refused.clear();
            writer.writeBatch(null);
            assertEquals(List.of("a", "b", "c", "d"), writer.stored);
        });
    }

    @Test
    public void writeBatch_oneEntryAlwaysLosesTheConnection_isSkippedAndTheRestStored() throws Exception {
        withFakeWriter((queue, writer) -> {
            writer.refused.put("b", LINK_FAILURE);
            assertEquals(new QueueWriter.Result(0, QueueWriter.Failure.CONNECTION), writer.writeBatch(null));
            assertEquals(List.of("a", "b", "c", "d"), List.copyOf(queue));
            for (int i = 0; i < 30 && !queue.isEmpty(); i++) writer.writeBatch(null);
            assertEquals(List.of("a", "c", "d"), writer.stored);
        });
    }

    @Test
    public void writeBatch_connectionLostWhilePassingOneByOne_putsTheRestBackInOrder() throws Exception {
        withFakeWriter((queue, writer) -> {
            writer.refused.put("b", new SQLException("too long", "22001"));
            writer.refused.put("c", LINK_FAILURE);
            assertEquals(new QueueWriter.Result(2, QueueWriter.Failure.CONNECTION), writer.writeBatch(null));
            assertEquals(List.of("a"), writer.stored);
            assertEquals(List.of("c", "d"), List.copyOf(queue));
            assertTrue(writer.state("c").writeAttempted);
            assertFalse(writer.state("d").writeAttempted);
        });
    }

    private static QueueWriter.Failure classify(Exception e) {
        return QueueWriter.classify(e, x -> false);
    }

    @Test
    public void classify_eachKindOfFailure_decidesWhatHappensToTheEntries() {
        for (Exception e : List.of(new BusyException("busy"), LINK_FAILURE, new SQLRecoverableException("x"),
                new SQLTransientConnectionException("x"), new SQLNonTransientConnectionException("x"),
                new SQLException("Connection is closed"), new SQLException("the database CONNECTION CLOSED"),
                new SQLException("Connection was killed", "70100", 1927))) {
            assertEquals(e.toString(), QueueWriter.Failure.CONNECTION, classify(e));
        }
        for (Exception e : List.of(new IllegalStateException(), new SQLException("too long", "22001"),
                new SQLException("duplicate", "23000"), new SQLException("Incorrect string value", "HY000", 1366))) {
            assertEquals(e.toString(), QueueWriter.Failure.ROW, classify(e));
        }
        assertEquals(QueueWriter.Failure.ROW, QueueWriter.classify(new SQLException("x"), x -> true));
        for (Exception e : List.of(new SQLException("Lock wait timeout", "40001", 1205), new SQLException("Deadlock", "40001", 1213),
                new SQLException("[SQLITE_BUSY]", null, 5), DISK_FULL, new SQLException("no such table", "42S02", 1146))) {
            assertEquals(e.toString(), QueueWriter.Failure.OTHER, classify(e));
        }
    }
}
