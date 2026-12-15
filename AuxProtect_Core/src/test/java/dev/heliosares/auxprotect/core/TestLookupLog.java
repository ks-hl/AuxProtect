package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.core.commands.LookupCommand;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.LookupManager;
import dev.heliosares.auxprotect.database.MigrationFixtures;
import dev.heliosares.auxprotect.exceptions.LookupException;
import dev.heliosares.auxprotect.utils.TestPlugin;
import dev.kshl.kshlib.exceptions.BusyException;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The lookup log line: what {@code /ap lookup} writes to auxprotect_lookups, when it records a plan,
 * and that a refused lookup writes nothing.
 */
public class TestLookupLog {
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    private static final Set<String> ALL = Set.of("auxprotect.*");

    @After
    public void resetPlanThreshold() {
        LookupLog.planThresholdMs = 1000;
    }

    @Test
    public void format_typedRowsAndTime() {
        assertEquals("u:Heliosares a:break t:1d | 37 rows | 1840 ms",
                LookupLog.format("u:Heliosares a:break t:1d", 37, 1840, null, null));
    }

    @Test
    public void format_planIsAppendedAfterTheTime() {
        assertEquals("u:Heliosares a:break t:1d | 37 rows | 1840 ms | plan: SCAN auxprotect_main",
                LookupLog.format("u:Heliosares a:break t:1d", 37, 1840, "SCAN auxprotect_main", null));
    }

    @Test
    public void format_failureWithNoRowsOmitsTheRowCount() {
        assertEquals("u:Heliosares | 12 ms | failed: Database busy",
                LookupLog.format("u:Heliosares", null, 12, null, "Database busy"));
    }

    @Test
    public void userLabel_consoleAndPlayer() {
        assertEquals("#console", LookupLog.userLabel(new TestPlugin.TestSender(true, PLAYER, ALL)));
        assertEquals("$" + PLAYER, LookupLog.userLabel(new TestPlugin.TestSender(false, PLAYER, ALL)));
    }

    @Test
    public void explain_realDatabase_returnsAPlanForBothStatements() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "explain.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            SenderAdapter<?, ?> sender = new TestPlugin.TestSender(true, PLAYER, ALL);
            Parameters params = Parameters.parse(sender, new String[]{"ap", "t:1d"});
            LookupManager lookupManager = plugin.getSqlManager().getLookupManager();

            String select = lookupManager.explain(params, false);
            assertFalse(select, select.startsWith("unavailable"));
            assertFalse(select, select.isEmpty());

            String count = lookupManager.explain(params, true);
            assertFalse(count, count.startsWith("unavailable"));
            assertFalse(count, count.isEmpty());
        }
    }

    @Test
    public void consoleLookup_queuesOneLookupEntryWithTheTypedArguments() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "lookup-log.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            TestPlugin.TestSender console = new TestPlugin.TestSender(true, null, ALL);
            LookupCommand<Object, IAuxProtect, TestPlugin.TestSender> command = new LookupCommand<>(plugin);

            command.onCommand(console, "lookup", new String[]{"lookup", "a:command", "t:1d"});
            plugin.drain();

            List<String[]> rows = lookupRows(file);
            assertEquals("one lookup must write exactly one row", 1, rows.size());
            assertEquals("#console", rows.get(0)[0]);
            assertEquals("auxprotect_commands", rows.get(0)[1]);
            assertTrue(rows.get(0)[2], rows.get(0)[2].startsWith("a:command t:1d | 0 rows | "));
            assertTrue("no EXPLAIN below the threshold: " + rows.get(0)[2], !rows.get(0)[2].contains(" | plan: "));
        }
    }

    @Test
    public void consoleLookup_zeroThreshold_recordsThePlan() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "lookup-log-plan.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            LookupLog.planThresholdMs = 0;
            TestPlugin.TestSender console = new TestPlugin.TestSender(true, null, ALL);
            LookupCommand<Object, IAuxProtect, TestPlugin.TestSender> command = new LookupCommand<>(plugin);

            command.onCommand(console, "lookup", new String[]{"lookup", "a:command", "t:1d"});
            plugin.drain();

            List<String[]> rows = lookupRows(file);
            assertEquals(1, rows.size());
            assertTrue("a plan is recorded once the threshold is met: " + rows.get(0)[2],
                    rows.get(0)[2].contains(" | plan: "));
        }
    }

    @Test
    public void consoleLookup_slowResultRendering_isNotTimed() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "lookup-log-slow-render.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.add(new DbEntry("#console", EntryAction.COMMAND, false, "/home", null));
            plugin.drain();

            TestPlugin.TestSender console = new TestPlugin.TestSender(true, null, ALL);
            LookupCommand<Object, IAuxProtect, TestPlugin.TestSender> command =
                    new LookupCommand<Object, IAuxProtect, TestPlugin.TestSender>(plugin) {
                        @Override
                        protected void handleResults(Parameters params_, List<DbEntry> rs,
                                                     TestPlugin.TestSender sender)
                                throws SQLException, BusyException, LookupException {
                            try {
                                Thread.sleep(1200);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        }
                    };

            command.onCommand(console, "lookup", new String[]{"lookup", "a:command", "t:1d"});
            plugin.drain();

            List<String[]> rows = lookupRows(file);
            assertEquals("one lookup must write exactly one row", 1, rows.size());
            String data = rows.get(0)[2];
            assertTrue(data, data.startsWith("a:command t:1d | 1 rows | "));
            String ms = data.substring("a:command t:1d | 1 rows | ".length()).split(" ms", 2)[0];
            assertTrue("result rendering must not count towards the lookup time: " + data,
                    Long.parseLong(ms) < 1000);
            assertFalse("a slow renderer must not trigger EXPLAIN: " + data, data.contains(" | plan: "));
        }
    }

    @Test
    public void playerLookup_isAttributedToThePlayersUuid() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "lookup-log-player.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            TestPlugin.TestSender player = new TestPlugin.TestSender(false, PLAYER, ALL);
            LookupCommand<Object, IAuxProtect, TestPlugin.TestSender> command = new LookupCommand<>(plugin);

            command.onCommand(player, "lookup", new String[]{"lookup", "a:command", "t:1d"});
            plugin.drain();

            List<String[]> rows = lookupRows(file);
            assertEquals(1, rows.size());
            assertEquals("$" + PLAYER, rows.get(0)[0]);
        }
    }

    @Test
    public void handleResultsThrowing_doesNotMarkTheRowFailed() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "lookup-log-render-failed.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.add(new DbEntry("#console", EntryAction.COMMAND, false, "/home", null));
            plugin.drain();

            TestPlugin.TestSender console = new TestPlugin.TestSender(true, null, ALL);
            LookupCommand<Object, IAuxProtect, TestPlugin.TestSender> command =
                    new LookupCommand<Object, IAuxProtect, TestPlugin.TestSender>(plugin) {
                        @Override
                        protected void handleResults(Parameters params_, List<DbEntry> rs,
                                                     TestPlugin.TestSender sender)
                                throws SQLException, BusyException, LookupException {
                            throw new LookupException(Language.L.ERROR);
                        }
                    };

            command.onCommand(console, "lookup", new String[]{"lookup", "a:command", "t:1d"});
            plugin.drain();

            List<String[]> rows = lookupRows(file);
            assertEquals("one lookup must write exactly one row", 1, rows.size());
            String data = rows.get(0)[2];
            assertFalse("a rendering failure must not mark the lookup failed: " + data,
                    data.contains(" | failed: "));
            assertTrue(data, data.contains(" rows"));
        }
    }

    @Test
    public void countFailing_marksTheRowFailed() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "lookup-log-count-failed.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            // The count statement now names a table the database does not have, so count() fails
            // with a LookupException while the lookup log can still be written.
            try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
                 var statement = connection.createStatement()) {
                statement.execute("DROP TABLE auxprotect_commands");
            }

            TestPlugin.TestSender console = new TestPlugin.TestSender(true, null, ALL);
            LookupCommand<Object, IAuxProtect, TestPlugin.TestSender> command = new LookupCommand<>(plugin);

            command.onCommand(console, "lookup", new String[]{"lookup", "a:command", "t:1d"});
            plugin.drain();

            List<String[]> rows = lookupRows(file);
            assertEquals("one lookup must write exactly one row", 1, rows.size());
            assertTrue(rows.get(0)[2], rows.get(0)[2].contains(" | failed: "));
        }
    }

    @Test
    public void refusedLookup_queuesNothing() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "lookup-log-refused.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            // The lookup log is admin-only, so the action-node wildcard is not enough for a:lookup.
            TestPlugin.TestSender sender = new TestPlugin.TestSender(false, PLAYER,
                    Set.of("auxprotect.lookup.action.*", "auxprotect.lookup"));
            LookupCommand<Object, IAuxProtect, TestPlugin.TestSender> command = new LookupCommand<>(plugin);

            command.onCommand(sender, "lookup", new String[]{"lookup", "a:lookup"});
            plugin.drain();

            assertEquals("a refused lookup must not be logged", 0, lookupRows(file).size());
        }
    }

    /**
     * user label, target and data of every auxprotect_lookups row, oldest first.
     */
    private static List<String[]> lookupRows(File file) throws SQLException {
        List<String[]> rows = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             var statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT u.value, l.target, l.data FROM auxprotect_lookups l"
                             + " LEFT JOIN auxprotect_uids u ON u.id=l.uid ORDER BY l.time")) {
            while (rs.next()) {
                rows.add(new String[]{rs.getString(1), rs.getString(2), rs.getString(3)});
            }
        }
        return rows;
    }
}
