package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * What the write queue keeps, skips and stores when a MariaDB server refuses or loses a write.
 */
public class TestWriteQueueMariaDb {
    private static final String SCHEMA = "writequeue";
    private static final String CHAT = "auxprotect_chat";
    private static EmbeddedMariaDb.Handle server;

    private final List<String> warnings = new ArrayList<>();
    private TestPlugin plugin;
    private Connection admin;

    @BeforeClass
    public static void startServer() throws Exception {
        server = EmbeddedMariaDb.start();
    }

    @AfterClass
    public static void stopServer() {
        EmbeddedMariaDb.stop(server);
    }

    @Before
    public void open() throws Exception {
        server.freshSchema(SCHEMA);
        plugin = new TestPlugin(server.hostAndPort(), SCHEMA, null, null, EmbeddedMariaDb.USER, EmbeddedMariaDb.PASS) {
            @Override
            public void warning(String msg) {
                if (warnings != null) warnings.add(msg);
            }
        };
        plugin.pauseQueue();
        clearQueues();
        warnings.clear();
        admin = server.open(SCHEMA);
    }

    @After
    public void close() throws Exception {
        clearQueues();
        if (admin != null) admin.close();
        if (plugin != null) plugin.close();
    }

    private static void clearQueues() {
        for (Table t : Table.values()) t.queue.clear();
    }

    private DbEntry say(String text) {
        DbEntry entry = new DbEntry("#user", EntryAction.CHAT, false, "#target", text);
        plugin.add(entry);
        return entry;
    }

    private void run(String sql) throws SQLException {
        try (Statement s = admin.createStatement()) {
            s.execute(sql);
        }
    }

    private List<String> column(String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement s = admin.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) out.add(rs.getString(1));
        }
        return out;
    }

    private List<String> stored() throws SQLException {
        return column("SELECT data FROM " + CHAT + " ORDER BY time");
    }

    private void killPluginConnections() throws SQLException {
        for (String id : column("SELECT id FROM information_schema.processlist WHERE db='" + SCHEMA + "' AND id<>CONNECTION_ID()")) {
            try {
                run("KILL " + id);
            } catch (SQLException ignored) {
                // it ended by itself
            }
        }
    }

    private void drainUntilEmpty() throws InterruptedException {
        for (int i = 0; i < 20 && plugin.queueSize() > 0; i++) {
            plugin.drainForShutdown();
            if (plugin.queueSize() > 0) Thread.sleep(100);
        }
        assertEquals("queue size", 0, plugin.queueSize());
    }

    @Test
    public void flush_connectionsKilledBetweenAndDuringInserts_everyEntryIsStoredOnceInOrder() throws Exception {
        List<String> expected = new ArrayList<>();
        for (int round = 0; round < 6; round++) {
            for (int i = 0; i < 200; i++) {
                String line = "line " + round + "-" + i;
                expected.add(line);
                say(line);
            }
            if (round % 2 == 0) {
                // The pool hands out a connection it used moments ago without testing it.
                plugin.getSqlManager().count(Table.AUXPROTECT_CHAT);
                killPluginConnections();
                plugin.drainForShutdown();
            } else {
                run("LOCK TABLES " + CHAT + " WRITE");
                Thread flush = new Thread(plugin::drainForShutdown);
                flush.start();
                try (Connection watcher = server.open("information_schema"); Statement s = watcher.createStatement()) {
                    String waiting = null;
                    for (int i = 0; i < 100 && waiting == null; i++) {
                        try (ResultSet rs = s.executeQuery("SELECT id FROM processlist WHERE info LIKE 'INSERT INTO " + CHAT + "%'")) {
                            if (rs.next()) waiting = rs.getString(1);
                        }
                        if (waiting == null && !flush.isAlive()) {
                            // This flush met a connection that an earlier round had killed.
                            flush = new Thread(plugin::drainForShutdown);
                            flush.start();
                        }
                        if (waiting == null) Thread.sleep(50);
                    }
                    assertTrue("the insert waits for the lock", waiting != null);
                    s.execute("KILL " + waiting);
                }
                flush.join(20_000);
                run("UNLOCK TABLES");
            }
            assertTrue("a killed insert keeps its entries queued", plugin.queueSize() >= 200);
        }
        drainUntilEmpty();
        assertEquals(expected, stored());
        assertEquals("one warning per outage: " + warnings, 1,
                warnings.stream().filter(w -> w.contains("The database connection is back")).count());
        assertEquals("one warning per outage: " + warnings, 1,
                warnings.stream().filter(w -> w.startsWith("Lost the database connection. 200 entries")).count());
    }

    @Test
    public void flush_oneRowTooLongForItsColumn_isSkippedAlone() throws Exception {
        run("ALTER TABLE " + CHAT + " MODIFY data VARCHAR(20)");
        for (int i = 0; i < 50; i++) say(i == 25 ? "x".repeat(60) : "short " + i);
        plugin.drainForShutdown();
        assertEquals(49, stored().size());
        assertEquals(0, plugin.queueSize());
        assertEquals(warnings.toString(), 1, warnings.stream()
                .filter(w -> w.contains("chat") && w.contains(CHAT) && w.contains("skipped")).count());
    }

    @Test
    public void flush_attemptedEntryAlreadyStored_isNeitherDuplicatedNorWarnedAbout() throws Exception {
        DbEntry entry = say("first");
        plugin.drainForShutdown();
        entry.writeState().writeAttempted = true;
        plugin.add(entry);
        say("second");
        plugin.drainForShutdown();
        assertEquals(List.of("first", "second"), stored());
        assertEquals(0, plugin.queueSize());
        assertEquals(List.of(), warnings);
    }

    @Test
    public void flush_tableRenamedAway_keepsItsEntriesUntilItIsBack() throws Exception {
        run("RENAME TABLE " + CHAT + " TO chat_away");
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            expected.add("line " + i);
            say("line " + i);
        }
        plugin.add(new DbEntry("#user", EntryAction.COMMAND, false, "/other table", ""));
        for (int i = 0; i < 12; i++) plugin.drain();
        assertEquals("only the missing table's entries wait", 150, plugin.queueSize());
        assertEquals("one warning a minute: " + warnings, 1, warnings.size());
        run("RENAME TABLE chat_away TO " + CHAT);
        plugin.drainForShutdown();
        assertEquals(expected, stored());
        assertEquals(0, plugin.queueSize());
    }

    private List<String> moneyColumns() throws SQLException {
        return column("SELECT CONCAT(COLUMN_NAME, ' ', COLUMN_TYPE) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='" + SCHEMA
                + "' AND TABLE_NAME='auxprotect_transactions' AND COLUMN_NAME IN ('cost','balance') ORDER BY COLUMN_NAME DESC");
    }

    private List<String> infoOfRestart() throws Exception {
        List<String> infos = new ArrayList<>();
        plugin.close();
        plugin = new TestPlugin(server.hostAndPort(), SCHEMA, null, null, EmbeddedMariaDb.USER, EmbeddedMariaDb.PASS) {
            @Override
            public void info(String msg) {
                InfoCapture.LINES.add(msg);
            }
        };
        plugin.pauseQueue();
        infos.addAll(InfoCapture.LINES);
        InfoCapture.LINES.clear();
        return infos;
    }

    /**
     * Collects info lines logged while the plugin's constructor still runs.
     */
    private static final class InfoCapture {
        static final List<String> LINES = java.util.Collections.synchronizedList(new ArrayList<>());
    }

    @Test
    public void start_onNarrowMoneyColumns_widensThemOnce() throws Exception {
        List<String> wide = List.of("cost decimal(18,3)", "balance decimal(18,3)");
        assertEquals("a new table", wide, moneyColumns());
        run("ALTER TABLE auxprotect_transactions MODIFY cost DECIMAL(12,3), MODIFY balance DECIMAL(15,3)");
        assertEquals(1, infoOfRestart().stream().filter(l -> l.contains("Widening the money columns of auxprotect_transactions")).count());
        assertEquals(wide, moneyColumns());
        assertEquals(0, infoOfRestart().stream().filter(l -> l.contains("Widening the money columns")).count());
        run("INSERT INTO auxprotect_transactions (time, cost) VALUES (1, 5000000000)");
        assertEquals(List.of("5000000000.000"), column("SELECT cost FROM auxprotect_transactions WHERE time = 1"));
    }
}
