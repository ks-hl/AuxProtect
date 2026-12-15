package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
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
                assertTrue("queue size " + plugin.queueSize(), plugin.queueSize() >= ROWS - 128);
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
}
