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
}
