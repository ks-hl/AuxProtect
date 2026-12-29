package dev.heliosares.auxprotect.core.commands;

import dev.heliosares.auxprotect.adapters.message.ClickEvent;
import dev.heliosares.auxprotect.core.DumpUploader;
import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;
import dev.heliosares.auxprotect.utils.TestPlugin;
import dev.kshl.kshlib.function.ConnectionConsumer;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.SQLTimeoutException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class TestDumpCommand {
    @After
    public void restoreUploader() {
        DumpCommand.uploader = new DumpUploader.McloGsUploader();
        DumpCommand.counter = (sql, table) -> sql.countForDump(table);
        DumpCommand.countTimeLimitMs = 10_000L;
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int index = text.indexOf(needle); index >= 0; index = text.indexOf(needle, index + needle.length())) {
            count++;
        }
        return count;
    }

    private static String contentsOf(String path) throws IOException {
        return Files.readString(new File(path).toPath(), StandardCharsets.UTF_8);
    }

    @Test
    public void dump_configWithSecrets_redactsEverySecretValue() throws Exception {
        String config = """
                MySQL:
                  use: true
                  host: mysql-host-value-abc
                  user: mysql-user-value-def
                  password: mysql-password-value-ghi
                some:
                  api-token: api-token-value-jkl
                discord:
                  secret: discord-secret-value-mno
                """;
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            String report = contentsOf(DumpCommand.dump(plugin, false, false, true, false));

            for (String secret : List.of("mysql-host-value-abc", "mysql-user-value-def",
                    "mysql-password-value-ghi", "api-token-value-jkl", "discord-secret-value-mno")) {
                assertFalse("dump must not contain " + secret, report.contains(secret));
            }
            assertTrue(report.contains("REDACTED"));
        }
    }

    @Test
    public void dump_errorLogAndUpload_redactUserHostAndConnectionUrls() throws Exception {
        String config = """
                MySQL:
                  use: true
                  host: db.internal.test
                  user: apuser
                  password: s3cretpw
                """;
        FakeUploader fake = new FakeUploader();
        DumpCommand.uploader = fake;
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            plugin.setStackLog("java.sql.SQLException: Access denied for user 'apuser'@'10.1.2.3' (using password: YES)\n"
                    + "url=jdbc:mysql://db.internal.test:3306/aux?user=apuser\n"
                    + "connecting as apuser@db.internal.test\n");
            TestPlugin.TestSender sender = consoleSender();
            command(plugin).onCommand(sender, "dump", new String[]{"dump", "upload"});

            assertEquals(1, fake.calls);
            String path = null;
            for (String message : sender.getMessages()) {
                if (message.contains("dump-") && message.endsWith(".txt")) {
                    path = message;
                }
            }
            assertNotNull(path);
            for (String content : List.of(contentsOf(path), fake.content)) {
                for (String secret : List.of("apuser", "db.internal.test", "10.1.2.3", "s3cretpw", "jdbc:mysql://")) {
                    assertFalse("must not contain " + secret + ": " + content, content.contains(secret));
                }
                assertTrue(content.contains("REDACTED"));
            }
        }
    }

    @Test
    public void dump_mysqlInUse_redactsBareValuesInTheErrorLog() throws Exception {
        String config = """
                MySQL:
                  use: true
                  host: dbhost-one
                  username: hunter
                  password: hunter-two
                  database: mydb
                """;
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            plugin.setStackLog("Table 'mydb.x' doesn't exist\ncannot reach dbhost-one now\ntried hunter-two there\n");
            String report = contentsOf(DumpCommand.dump(plugin, false, false, false, false));
            assertTrue(report, report.contains("Table 'REDACTED.x' doesn't exist\ncannot reach REDACTED now\ntried REDACTED there\n"));
        }
    }

    @Test
    public void redactSecrets_secretOnlyAsWholeWord() {
        assertEquals("table auxprotect_spigot locked; db REDACTED down",
                DumpCommand.redactSecrets("table auxprotect_spigot locked; db auxprotect down", List.of("auxprotect")));
    }

    @Test
    public void redactSecrets_objectHashCodeInStackTrace_isUnchanged() {
        assertEquals("at java.lang.Object@1b6d3586 done",
                DumpCommand.redactSecrets("at java.lang.Object@1b6d3586 done", List.of()));
    }

    @Test
    public void redactSecrets_nestedClassHashCode_isUnchanged() {
        assertEquals("dev.heliosares.Foo$Bar@7a81197d",
                DumpCommand.redactSecrets("dev.heliosares.Foo$Bar@7a81197d", List.of()));
    }

    @Test
    public void redactSecrets_unquotedUserAtIp_isRedacted() {
        assertEquals("connecting as REDACTED@REDACTED",
                DumpCommand.redactSecrets("connecting as root@10.0.0.5", List.of()));
    }

    @Test
    public void redactSecrets_emailAddress_isRedacted() {
        assertEquals("mail REDACTED@REDACTED now",
                DumpCommand.redactSecrets("mail admin@example.com now", List.of()));
    }

    @Test
    public void redactSecrets_userAtLocalhost_isRedacted() {
        assertEquals("REDACTED@REDACTED",
                DumpCommand.redactSecrets("user@localhost", List.of()));
    }

    @Test
    public void redactSecrets_userAtDottedHost_isRedacted() {
        assertEquals("connecting as REDACTED@REDACTED",
                DumpCommand.redactSecrets("connecting as apuser@db.internal.test", List.of()));
    }

    @Test
    public void dump_shippedPlaceholdersWithMysqlDisabled_leaveDatabaseWordsAlone() throws Exception {
        String config = """
                MySQL:
                  use: false
                  host: localhost
                  database: database
                  username: username
                  password: password
                """;
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            plugin.setStackLog("[SQLITE_BUSY] The database file is locked (database is locked)");
            String report = contentsOf(DumpCommand.dump(plugin, false, false, false, false));
            assertTrue(report.contains("database is locked"));
            assertFalse(report.contains("REDACTED is locked"));
        }
    }

    @Test
    public void dump_mysqlDisabled_doesNotScrubMysqlPasswordFromLogs() throws Exception {
        String config = """
                MySQL:
                  use: false
                  password: realpass123
                """;
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            plugin.setStackLog("auth realpass123");
            String report = contentsOf(DumpCommand.dump(plugin, false, false, false, false));
            assertTrue("a disabled MySQL section must not be treated as configured secrets",
                    report.contains("auth realpass123"));
        }
    }

    @Test
    public void dump_stalledDatabase_returnsWithinTenSecondsAndMarksBusy() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            plugin.pauseQueue();
            CountDownLatch held = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread blocker = new Thread(() -> {
                try {
                    plugin.getSqlManager().execute((ConnectionConsumer) connection -> {
                        held.countDown();
                        try {
                            release.await(15, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }, 5000L);
                } catch (Exception ignored) {
                }
            }, "dump-stall-holder");
            blocker.start();
            assertTrue("the blocker must take the write lock", held.await(5, TimeUnit.SECONDS));

            String path;
            long start = System.nanoTime();
            try {
                path = DumpCommand.dump(plugin, false, false, false, false);
            } finally {
                release.countDown();
                blocker.join(5000);
            }
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;

            assertTrue("dump took " + elapsedMs + " ms", elapsedMs < 10_000);
            String report = contentsOf(path);
            assertTrue(report.contains("busy (no answer within 3 s)"));
            assertTrue(report.contains("== Plugins =="));
            assertTrue(report.contains("== Threads =="));
        }
    }

    @Test
    public void dump_oneSlowCount_reportsSlowAndKeepsCountingTheNextTable() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            boolean[] first = {true};
            DumpCommand.counter = (sql, table) -> {
                if (first[0]) {
                    first[0] = false;
                    throw new SQLTimeoutException("slow count");
                }
                return new SQLManager.DumpCount(42, false);
            };

            String report = contentsOf(DumpCommand.dump(plugin, false, false, false, false));

            assertEquals(1, occurrences(report, "slow (no answer within 3 s)"));
            assertFalse("a slow count must not mark the rest busy", report.contains("busy (no answer within 3 s)"));
            int slow = report.indexOf("slow (no answer within 3 s)");
            assertTrue("the next table must still be counted", report.indexOf("42", slow) > slow);
        }
    }

    @Test
    public void dump_countsOverTimeLimit_skipsTheRemainingTables() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            DumpCommand.countTimeLimitMs = 300;
            DumpCommand.counter = (sql, table) -> {
                try {
                    Thread.sleep(150L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new SQLTimeoutException("slow count");
            };

            long start = System.nanoTime();
            String path = DumpCommand.dump(plugin, false, false, false, false);
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;

            assertTrue("dump took " + elapsedMs + " ms", elapsedMs < 5_000);
            assertTrue(contentsOf(path).contains("skipped (time limit)"));
        }
    }

    @Test
    public void dump_countsOnlyTablesThePlatformHas() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            Set<Table> counted = new HashSet<>();
            DumpCommand.counter = (sql, table) -> {
                counted.add(table);
                return new SQLManager.DumpCount(0, false);
            };

            DumpCommand.dump(plugin, false, false, false, false);

            assertFalse(counted.isEmpty());
            for (Table table : Table.values()) {
                if (!table.exists(plugin)) {
                    assertFalse("must not count the missing table " + table, counted.contains(table));
                }
            }
        }
    }

    @Test
    public void dump_times_areFormattedWithoutErrors() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            String report = contentsOf(DumpCommand.dump(plugin, false, false, false, false));
            assertFalse(report.contains("[ERR:"));
            String pattern = " \\d{2}-\\S+-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3} \\S+ \\(\\d+\\)$";
            for (String label : List.of("Generated:", "Connected:")) {
                assertTrue(label + " line", java.util.regex.Pattern.compile("^" + label + pattern, java.util.regex.Pattern.MULTILINE).matcher(report).find());
            }
        }
    }

    @Test
    public void dump_accessLine_isOnItsOwnLine() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            for (String report : List.of(contentsOf(DumpCommand.dump(plugin, false, false, false, false)),
                    DumpCommand.dump(plugin, false, false, false, true))) {
                boolean found = false;
                for (String line : report.split("\n")) {
                    if (line.startsWith("Access 5s/1m/5m: ")) {
                        found = true;
                        assertTrue(line, line.matches("^Access 5s/1m/5m: [0-9.%/]+$"));
                    }
                }
                assertTrue("no Access line in:\n" + report, found);
            }
        }
    }

    @Test
    public void dump_errorLogEndingInNewline_hasOneEmptyLineBeforeThreads() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            plugin.setStackLog("first line\nsecond line\n");
            String report = contentsOf(DumpCommand.dump(plugin, false, false, false, false));
            assertTrue(report, report.contains("first line\nsecond line\n\n== Threads =="));
            assertFalse(report, report.contains("second line\n\n\n"));
        }
    }

    @Test
    public void dump_errorLogWithoutFinalNewline_hasOneEmptyLineBeforeThreads() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            plugin.setStackLog("only line");
            String report = contentsOf(DumpCommand.dump(plugin, false, false, false, false));
            assertTrue(report, report.contains("== Error log ==\nonly line\n\n== Threads =="));
        }
    }

    @Test
    public void dump_configValues_arePrintedWithoutOptional() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, "checkforupdates: false\n")) {
            String report = contentsOf(DumpCommand.dump(plugin, false, false, true, false));
            assertFalse(report.contains("Optional["));
            assertTrue(List.of(report.split("\n")).contains("  checkforupdates: false"));
        }
    }

    @Test
    public void dump_contents_hasPlatformFilesAndSectionsInOrder() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            String report = contentsOf(DumpCommand.dump(plugin, false, false, false, false));

            assertTrue(report.contains("OS: "));
            assertTrue(report.contains("Java: "));
            assertTrue(report.contains("== Plugins ==\n  AuxProtect 1.4-pre1 (enabled)\n  Vault 1.7.3 (enabled)\n"));
            assertTrue(report.contains(" v22"));

            List<String> lines = List.of(report.split("\n"));
            String[] sections = {"== Plugin ==", "== Server ==", "== Database ==", "== Tables ==", "== Schema history ==",
                    "== Indexes ==", "== Queues ==", "== Plugins ==", "== Error log ==", "== Threads =="};
            int previous = -1;
            for (String section : sections) {
                int index = lines.indexOf(section);
                assertTrue("missing section " + section, index >= 0);
                assertTrue(section + " is out of order", index > previous);
                assertEquals(section + " needs an empty line before it", "", lines.get(index - 1));
                assertTrue(section + " has more than one empty line before it", index < 2 || !lines.get(index - 2).isEmpty());
                previous = index;
            }
            assertTrue(report.contains("\nRow count: "));
        }
    }

    @Test
    public void dump_full_hasDatabaseAndSchemaLinesAndNoOldLabels() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            String report = contentsOf(DumpCommand.dump(plugin, false, false, false, false));
            List<String> lines = List.of(report.split("\n"));
            assertTrue(lines.stream().anyMatch(l -> l.startsWith("Database: SQLite 3.")));
            assertTrue(lines.stream().anyMatch(l -> l.matches("^Schema version: 22 \\(originally \\d+\\)$")));
            assertTrue(lines.stream().noneMatch(l -> l.startsWith("Database type")));
            assertTrue(lines.stream().noneMatch(l -> l.startsWith("DB version") || l.startsWith("Plugin version") || l.startsWith("Server Version")));
        }
    }

    @Test
    public void dump_fullDump_fileNameIsDated() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            String name = new File(DumpCommand.dump(plugin, false, false, false, false)).getName();
            assertTrue(name, name.matches("^dump-\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}(-\\d+)?\\.txt$"));
        }
    }

    @Test
    public void dump_stats_hasNoHeadingOrEmptyLines() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            String report = DumpCommand.dump(plugin, false, false, false, true);
            for (String line : report.split("\n", -1)) {
                assertFalse(line, line.startsWith("=="));
                assertFalse("empty line in stats dump", line.isEmpty());
            }
            assertTrue(List.of(report.split("\n")).stream().anyMatch(l -> l.startsWith("Database: SQLite 3.")));
            assertTrue(report.contains("Plugin version: "));
            assertTrue(report.contains("Original DB version: "));
        }
    }

    @Test
    public void javaVersionForDump_vectors() {
        assertEquals("25.0.5 patch 1", DumpCommand.javaVersionForDump("25.0.5.1"));
        assertEquals("21.0.8", DumpCommand.javaVersionForDump("21.0.8"));
        assertEquals("17.0.8 patch 1-ea", DumpCommand.javaVersionForDump("17.0.8.1-ea"));
        assertEquals("17.0.8 patch 1.2", DumpCommand.javaVersionForDump("17.0.8.1.2"));
        assertEquals("1.8.0_392", DumpCommand.javaVersionForDump("1.8.0_392"));
        assertEquals("unknown", DumpCommand.javaVersionForDump(null));
    }

    @Test
    public void dump_longStackLog_keepsOnlyLastFiveHundredLines() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            StringBuilder log = new StringBuilder();
            for (int i = 1; i <= 600; i++) {
                log.append("log line ").append(i).append('\n');
            }
            plugin.setStackLog(log.toString());

            String report = contentsOf(DumpCommand.dump(plugin, false, false, false, false));

            assertTrue(report.contains("(100 earlier lines omitted)\nlog line 101\n"));
            plugin.setStackLog("one\ntwo");
            assertTrue(plugin.getStackLog(), plugin.getStackLog().equals("one\ntwo\n"));
            assertFalse(report.contains("log line 100\n"));
            assertTrue(report.contains("log line 101\n"));
            assertTrue(report.contains("log line 600\n"));
        }
    }

    @Test
    public void dump_asPlayer_repliesWithACopyToClipboardPath() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            TestPlugin.TestSender sender = new TestPlugin.TestSender(false, UUID.randomUUID(), Set.of());
            command(plugin).onCommand(sender, "dump", new String[]{"dump"});

            TestPlugin.SentMessage copy = plugin.getSentMessages().stream()
                    .filter(message -> message.clickAction() == ClickEvent.Action.COPY_TO_CLIPBOARD)
                    .findFirst().orElseThrow();
            assertTrue(copy.text(), copy.text().contains("dump-"));
            assertTrue("the click value must be the written file: " + copy.clickValue(),
                    new File(copy.clickValue()).isFile());
        }
    }

    @Test
    public void dumpUpload_asPlayer_repliesWithOpenUrlAndACopyToClipboardPath() throws Exception {
        FakeUploader fake = new FakeUploader();
        fake.url = "https://mclo.gs/abc";
        DumpCommand.uploader = fake;
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            TestPlugin.TestSender sender = new TestPlugin.TestSender(false, UUID.randomUUID(), Set.of());
            command(plugin).onCommand(sender, "dump", new String[]{"dump", "upload"});

            TestPlugin.SentMessage open = plugin.getSentMessages().stream()
                    .filter(message -> message.clickAction() == ClickEvent.Action.OPEN_URL)
                    .findFirst().orElseThrow();
            assertEquals("https://mclo.gs/abc", open.clickValue());
            TestPlugin.SentMessage copy = plugin.getSentMessages().stream()
                    .filter(message -> message.clickAction() == ClickEvent.Action.COPY_TO_CLIPBOARD)
                    .findFirst().orElseThrow();
            assertTrue("the click value must be the written file: " + copy.clickValue(),
                    new File(copy.clickValue()).isFile());
        }
    }

    @Test
    public void upload_success_repliesWithUploadedUrlAndLocalPath() throws Exception {
        FakeUploader fake = new FakeUploader();
        DumpCommand.uploader = fake;
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            TestPlugin.TestSender sender = consoleSender();
            command(plugin).onCommand(sender, "dump", new String[]{"dump", "upload"});

            String messages = String.join("\n", sender.getMessages());
            assertEquals(1, fake.calls);
            assertTrue(fake.content.contains("== Plugins =="));
            assertTrue(messages.contains("Uploaded: https://example.invalid/fake-report"));
            assertTrue(messages.contains("dump-"));
        }
    }

    @Test
    public void upload_failure_repliesWithLocalPath() throws Exception {
        FakeUploader fake = new FakeUploader();
        fake.failure = new IOException("network down");
        DumpCommand.uploader = fake;
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            TestPlugin.TestSender sender = consoleSender();
            command(plugin).onCommand(sender, "dump", new String[]{"dump", "upload"});

            String messages = String.join("\n", sender.getMessages());
            assertEquals(1, fake.calls);
            assertTrue(messages.contains("Upload failed (network down); the dump is saved at "));
            assertTrue(messages.contains("dump-"));
        }
    }

    private static long countContaining(java.util.List<String> messages, String needle) {
        return messages.stream().filter(m -> m.contains(needle)).count();
    }

    @Test
    public void dumpUpload_console_success_showsPathOnce() throws Exception {
        FakeUploader fake = new FakeUploader();
        DumpCommand.uploader = fake;
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            TestPlugin.TestSender sender = consoleSender();
            command(plugin).onCommand(sender, "dump", new String[]{"dump", "upload"});
            assertEquals(1, countContaining(sender.getMessages(), "dump-"));
            assertEquals(1, countContaining(sender.getMessages(), "Uploaded: "));
        }
    }

    @Test
    public void dumpUpload_player_success_sendsOneCopyAndOneOpenUrl() throws Exception {
        FakeUploader fake = new FakeUploader();
        fake.url = "https://mclo.gs/abc";
        DumpCommand.uploader = fake;
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            TestPlugin.TestSender sender = new TestPlugin.TestSender(false, UUID.randomUUID(), Set.of());
            command(plugin).onCommand(sender, "dump", new String[]{"dump", "upload"});
            assertEquals(1, plugin.getSentMessages().stream()
                    .filter(m -> m.clickAction() == ClickEvent.Action.COPY_TO_CLIPBOARD).count());
            assertEquals(1, plugin.getSentMessages().stream()
                    .filter(m -> m.clickAction() == ClickEvent.Action.OPEN_URL).count());
        }
    }

    @Test
    public void dumpUpload_console_failure_showsPathOnceInFailureMessage() throws Exception {
        FakeUploader fake = new FakeUploader();
        fake.failure = new IOException("network down");
        DumpCommand.uploader = fake;
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            TestPlugin.TestSender sender = consoleSender();
            command(plugin).onCommand(sender, "dump", new String[]{"dump", "upload"});
            assertEquals(1, countContaining(sender.getMessages(), "dump-"));
            assertEquals(1, countContaining(sender.getMessages(),
                    "Upload failed (network down); the dump is saved at "));
        }
    }

    @Test
    public void dump_console_noUpload_showsPathOnce() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            TestPlugin.TestSender sender = consoleSender();
            command(plugin).onCommand(sender, "dump", new String[]{"dump"});
            assertEquals(1, countContaining(sender.getMessages(), "dump-"));
        }
    }

    @Test
    public void upload_withoutArgument_isNeverCalled() throws Exception {
        FakeUploader fake = new FakeUploader();
        DumpCommand.uploader = fake;
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            TestPlugin.TestSender sender = consoleSender();
            command(plugin).onCommand(sender, "dump", new String[]{"dump"});

            String messages = String.join("\n", sender.getMessages());
            assertEquals(0, fake.calls);
            assertFalse(messages.contains("Uploaded:"));
            assertTrue(messages.contains("dump-"));
        }
    }

    private static DumpCommand<Object, IAuxProtect, TestPlugin.TestSender> command(TestPlugin plugin) {
        return new DumpCommand<>(plugin);
    }

    private static TestPlugin.TestSender consoleSender() {
        return new TestPlugin.TestSender(true, UUID.randomUUID(), Set.of());
    }

    private static final class FakeUploader implements DumpUploader {
        private int calls;
        private String content;
        private IOException failure;
        private String url = "https://example.invalid/fake-report";

        @Override
        public String upload(String content) throws IOException {
            calls++;
            this.content = content;
            if (failure != null) {
                throw failure;
            }
            return url;
        }
    }
}
