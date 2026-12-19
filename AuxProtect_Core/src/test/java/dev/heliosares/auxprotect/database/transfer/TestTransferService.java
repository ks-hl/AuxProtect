package dev.heliosares.auxprotect.database.transfer;

import dev.heliosares.auxprotect.core.Parameters;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.MigrationManager;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;
import dev.heliosares.auxprotect.database.transfer.TransferService.Status;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Export and import against SQLite standing in for MySQL ({@code requireMySQL=false}). Every test
 * starts from a TestPlugin database populated through the real write path.
 */
public class TestTransferService {
    private static final String USER_ONE = "$11111111-1111-1111-1111-111111111111";
    private static final String USER_TWO = "$22222222-2222-2222-2222-222222222222";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void export_writesEveryTableAndRows() throws Exception {
        File live = file("export.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, live, null, null)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin, false);

            TransferService.TransferResult result = service.export("out.db", false);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            File out = exportedFile(plugin, "out.db");
            assertTrue("the export has to produce a file", out.isFile());
            assertFalse("no temporary file may be left behind", temporaryFile(plugin, "out.db").exists());
            assertSameContents(live, out);
            assertEquals(0, result.getSkipped().size());
            assertTrue("rows were copied", result.getTotalRows() > 0);
            assertEquals("the blob table has to be covered by the export",
                    1L, (long) result.getRows().get("auxprotect_invblob"));
        }
    }

    @Test
    public void export_existingFile_needsConfirm() throws Exception {
        File live = file("export-confirm.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, live, null, null)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin, false);
            assertEquals(Status.OK, service.export("out.db", false).getStatus());
            File out = exportedFile(plugin, "out.db");
            byte[] before = Files.readAllBytes(out.toPath());

            TransferService.TransferResult refused = service.export("out.db", false);

            assertEquals(Status.FILE_EXISTS, refused.getStatus());
            assertArrayEquals("an unconfirmed export must not touch the existing file",
                    before, Files.readAllBytes(out.toPath()));

            assertEquals(Status.OK, service.export("out.db", true).getStatus());
            assertTrue(out.isFile());
        }
    }

    @Test
    public void export_withSink_reportsProgressEndingAtTheTotal() throws Exception {
        File live = file("export-progress.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, live, null, null)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin, false);
            List<long[]> lines = new ArrayList<>();
            List<String> tables = new ArrayList<>();

            TransferService.TransferResult result = service.export("out.db", false,
                    (done, total, percent, table) -> {
                        lines.add(new long[]{done, total, percent});
                        tables.add(table);
                    });

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            assertTrue("one line per copied table at least", lines.size() >= result.getRows().size());
            long[] last = lines.get(lines.size() - 1);
            assertEquals(last[1], last[0]);
            assertEquals(100, last[2]);
            assertEquals(result.getTotalRows(), last[1]);
            for (String table : result.getRows().keySet()) {
                assertTrue("no progress line for " + table + ": " + tables, tables.contains(table));
            }
            String lastTable = new ArrayList<>(result.getRows().keySet()).get(result.getRows().size() - 1);
            List<Integer> lastTableLines = new ArrayList<>();
            for (int i = 0; i < tables.size(); i++) {
                if (tables.get(i).equals(lastTable)) {
                    lastTableLines.add(i);
                }
            }
            assertEquals("the last table's own line must already reach the total, so finish() adds none: " + tables,
                    1, lastTableLines.size());
            assertEquals(result.getTotalRows(), lines.get(lastTableLines.get(0))[0]);
        }
    }

    @Test
    public void import_withSink_reportsProgressEndingAtTheTotal() throws Exception {
        File live = file("import-progress.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, live, null, null)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin, false);
            assertEquals(Status.OK, service.export("out.db", false).getStatus());
            List<long[]> lines = new ArrayList<>();
            List<String> tables = new ArrayList<>();

            TransferService.TransferResult result = service.importFile("out.db", true,
                    (done, total, percent, table) -> {
                        lines.add(new long[]{done, total, percent});
                        tables.add(table);
                    });

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            assertFalse(lines.isEmpty());
            for (String table : result.getRows().keySet()) {
                assertTrue("no progress line for " + table + ": " + tables, tables.contains(table));
            }
            assertTrue("no progress line for auxprotect_uids: " + tables, tables.contains("auxprotect_uids"));
            long[] last = lines.get(lines.size() - 1);
            assertEquals(last[1], last[0]);
            assertEquals(100, last[2]);
            assertTrue("merges can only lower the written count", last[1] >= result.getTotalRows());
        }
    }

    @Test
    public void import_withExistingData_needsConfirmAndReplacesIt() throws Exception {
        File live = file("import.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, live, null, null)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin, false);
            assertEquals(Status.OK, service.export("out.db", false).getStatus());
            File out = exportedFile(plugin, "out.db");

            // Mutate the live database: one row more, one row less than the file.
            plugin.add(new DbEntry(USER_ONE, EntryAction.SESSION, false, "target", "added after export"));
            plugin.drain();
            try (Connection raw = open(live); Statement statement = raw.createStatement()) {
                statement.execute("DELETE FROM auxprotect_chat");
            }

            TransferService.TransferResult refused = service.importFile("out.db", false);

            assertEquals(Status.DATA_EXISTS, refused.getStatus());
            try (Connection raw = open(live); Statement statement = raw.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM auxprotect_chat")) {
                assertTrue(rs.next());
                assertEquals("a refused import must not change the live data", 0, rs.getInt(1));
            }

            TransferService.TransferResult imported = service.importFile("out.db", true);

            assertEquals(imported.getDetail(), Status.OK, imported.getStatus());
            assertSameContents(out, live);
        }
    }

    @Test
    public void import_emptyButExistingTables_succeedsWithoutConfirm() throws Exception {
        Sample sample = exportSample(file("empty-source.db"));
        File targetFile = file("empty-target.db");
        try (TestPlugin target = new TestPlugin(null, null, null, targetFile, null, null)) {
            install(target, sample.file, "out.db");

            TransferService.TransferResult result = new TransferService(target, false).importFile("out.db", false);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            assertSameContents(sample.file, targetFile);
        }
    }

    @Test
    public void import_wrongSchemaVersion_isRefusedWithTheVersionFound() throws Exception {
        File live = file("version.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, live, null, null)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin, false);
            assertEquals(Status.OK, service.export("out.db", false).getStatus());
            File out = exportedFile(plugin, "out.db");
            File copied = new File(out.getParentFile(), "old.db");
            Files.copy(out.toPath(), copied.toPath());
            try (Connection raw = open(copied); Statement statement = raw.createStatement()) {
                statement.execute("INSERT INTO auxprotect_version (time, version) SELECT MAX(time) + 1000, 19"
                        + " FROM auxprotect_version");
            }

            TransferService.TransferResult result = service.importFile("old.db", true);

            assertEquals(Status.VERSION_MISMATCH, result.getStatus());
            assertEquals(19, result.getFileVersion());
            assertFalse(result.getFileVersion() == MigrationManager.TARGET_DB_VERSION);
        }
    }

    @Test
    public void import_notAnAuxProtectDatabase_andMissingFile_areReported() throws Exception {
        File live = file("notdb.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, live, null, null)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin, false);
            File empty = new File(databaseDirectory(plugin), "empty.sqlite");
            assertTrue(empty.getParentFile().isDirectory() || empty.getParentFile().mkdirs());
            try (Connection ignored = open(empty)) {
                // Creates an empty SQLite database with no AuxProtect tables.
            }

            assertEquals(Status.NOT_AUXPROTECT_DB, service.importFile("empty.sqlite", true).getStatus());
            assertEquals(Status.FILE_MISSING, service.importFile("nope.db", true).getStatus());
            assertEquals(Status.BAD_NAME, service.importFile("../x", true).getStatus());
        }
    }

    @Test
    public void requireMySQL_onSqlite_reportsNotMySql() throws Exception {
        File live = file("mysql-only.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, live, null, null)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin, true);

            assertEquals(Status.NOT_MYSQL, service.export("out.db", false).getStatus());
            assertEquals(Status.NOT_MYSQL, service.importFile("out.db", true).getStatus());
            assertFalse(exportedFile(plugin, "out.db").exists());
        }
    }

    @Test
    public void transfer_whenAnotherTransferHeld_reportsBusy() throws Exception {
        File live = file("busy.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, live, null, null)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin, false);
            assertTrue(plugin.getSqlManager().beginTransfer());
            try {
                assertEquals(Status.BUSY, service.export("out.db", false).getStatus());
                assertEquals(Status.BUSY, service.importFile("out.db", true).getStatus());
            } finally {
                plugin.getSqlManager().endTransfer();
            }
            assertEquals("the slot has to be free again", Status.OK, service.export("out.db", false).getStatus());
        }
    }

    @Test
    public void import_reloadsTheCachesSoUidsAndLookupsSeeTheFile() throws Exception {
        Sample sample = exportSample(file("cache-source.db"));
        File targetFile = file("cache-target.db");
        try (TestPlugin target = new TestPlugin(null, null, null, targetFile, null, null)) {
            install(target, sample.file, "out.db");
            // The target's first uid is mapped to another user and cached before the import.
            target.add(new DbEntry(USER_TWO, EntryAction.SESSION, false, "target", "target's own row"));
            target.drain();
            int targetId = target.getSqlManager().getUserManager().getUID(USER_TWO, false);
            assertEquals("setup: both databases map their first user to the same id",
                    sample.sourceUid, targetId);
            assertEquals(USER_TWO, target.getSqlManager().getUserManager().getUUIDFromUID(targetId));

            TransferService.TransferResult result = new TransferService(target, false).importFile("out.db", true);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            assertEquals("the cached mapping has to be replaced by the imported one",
                    USER_ONE, target.getSqlManager().getUserManager().getUUIDFromUID(targetId));
            assertEquals(targetId, target.getSqlManager().getUserManager().getUID(USER_ONE, false));
            assertFalse("a lookup after the import has to find the imported rows",
                    target.getSqlManager().getLookupManager()
                            .lookup(new Parameters(Table.AUXPROTECT_MAIN)).isEmpty());
        }
    }

    @Test
    public void export_keepsTheLiveManagerAndLoggingContinues() throws Exception {
        File live = file("after-export.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, live, null, null)) {
            populate(plugin, live);
            SQLManager sql = plugin.getSqlManager();
            assertEquals(Status.OK, new TransferService(plugin, false).export("out.db", false).getStatus());

            assertSame("the export must restore the live manager", sql, SQLManager.getInstance());
            assertFalse(sql.isTransferring());

            int before = count(live, "auxprotect_main");
            plugin.add(new DbEntry(USER_TWO, EntryAction.SESSION, false, "target", "logged after export"));
            plugin.drain();
            assertEquals("logging has to resume after the export", before + 1, count(live, "auxprotect_main"));
        }
    }

    @Test
    public void export_failure_keepsAnExistingFileAndLeavesNoTemporary() throws Exception {
        File live = file("export-failure.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, live, null, null)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin, false);
            assertEquals(Status.OK, service.export("out.db", false).getStatus());
            File out = exportedFile(plugin, "out.db");
            byte[] before = Files.readAllBytes(out.toPath());

            // A source column the destination does not have makes the copy fail mid-table.
            try (Connection raw = open(live); Statement statement = raw.createStatement()) {
                statement.execute("ALTER TABLE auxprotect_chat RENAME COLUMN data TO data_renamed");
            }

            TransferService.TransferResult result = service.export("out.db", true);

            assertEquals(Status.FAILED, result.getStatus());
            assertNotNull(result.getDetail());
            assertArrayEquals("a failed export must not modify the existing file",
                    before, Files.readAllBytes(out.toPath()));
            assertFalse(temporaryFile(plugin, "out.db").exists());
            assertFalse(plugin.getSqlManager().isTransferring());
        }
    }

    /**
     * A database exported from a populated plugin, copied out of the folder the plugin deletes.
     */
    private record Sample(File file, int sourceUid) {
    }

    /**
     * Only one TestPlugin may be open at a time, so the sample is exported and then the populated
     * plugin is closed before the importing one starts.
     */
    private Sample exportSample(File live) throws Exception {
        try (TestPlugin source = new TestPlugin(null, null, null, live, null, null)) {
            populate(source, live);
            assertEquals(Status.OK, new TransferService(source, false).export("out.db", false).getStatus());
            File copy = file("sample.db");
            Files.copy(exportedFile(source, "out.db").toPath(), copy.toPath());
            return new Sample(copy, source.getSqlManager().getUserManager().getUID(USER_ONE, false));
        }
    }

    private static void install(TestPlugin plugin, File sample, String name) throws IOException {
        File directory = databaseDirectory(plugin);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("Unable to create " + directory);
        }
        Files.copy(sample.toPath(), new File(directory, name).toPath());
    }

    private File file(String name) throws IOException {
        return new File(folder.newFolder().getAbsolutePath(), name);
    }

    private static File databaseDirectory(TestPlugin plugin) {
        return new File(plugin.getDataFolder(), "database");
    }

    private static File exportedFile(TestPlugin plugin, String name) {
        return new File(databaseDirectory(plugin), name);
    }

    private static File temporaryFile(TestPlugin plugin, String name) {
        return new File(databaseDirectory(plugin), name + ".tmp");
    }

    private static Connection open(File file) throws SQLException {
        org.sqlite.SQLiteConfig config = new org.sqlite.SQLiteConfig();
        config.setSynchronous(org.sqlite.SQLiteConfig.SynchronousMode.OFF);
        return config.createConnection("jdbc:sqlite:" + file.getAbsolutePath());
    }

    /**
     * Rows in main, commands, chat and inventory through the plugin's own insert path.
     */
    private static void populate(TestPlugin plugin, File live) throws Exception {
        plugin.add(new DbEntry(USER_ONE, EntryAction.SESSION, false, "target", "hello"));
        plugin.add(new DbEntry(USER_ONE, EntryAction.COMMAND, false, "/home", null));
        plugin.add(new DbEntry(USER_TWO, EntryAction.CHAT, false, "Steve", "hi there \u00e9"));
        plugin.add(new DbEntry(USER_TWO, EntryAction.INVENTORY, false, "target", "inventory"));
        plugin.drain();

        // Core has no public way to attach a blob to an entry (only the Spigot inventory path does),
        // so the blob row the inventory table references is written directly.
        byte[] blob = new byte[100 * 1024];
        for (int i = 0; i < blob.length; i++) {
            blob[i] = (byte) (i % 256);
        }
        try (Connection raw = open(live);
             PreparedStatement insert = raw.prepareStatement(
                     "INSERT INTO auxprotect_invblob (blobid, ablob, hash) VALUES (?,?,?)")) {
            insert.setLong(1, 123456789L);
            insert.setBytes(2, blob);
            insert.setInt(3, Arrays.hashCode(blob));
            insert.executeUpdate();
        }
    }

    private static int count(File file, String table) throws SQLException {
        try (Connection raw = open(file); Statement statement = raw.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return rs.next() ? rs.getInt(1) : -1;
        }
    }

    private static void assertSameContents(File expectedFile, File actualFile) throws SQLException {
        try (Connection expected = open(expectedFile); Connection actual = open(actualFile)) {
            List<String> tables = TableCopier.listTables(expected, "");
            assertEquals("both databases have to hold the same tables",
                    tables, TableCopier.listTables(actual, ""));
            for (String table : tables) {
                compareTable(expected, table, actual, table);
            }
        }
    }

    private static void compareTable(Connection expected, String expectedTable, Connection actual, String actualTable)
            throws SQLException {
        try (Statement left = expected.createStatement(); Statement right = actual.createStatement();
             ResultSet expectedRs = left.executeQuery("SELECT * FROM " + expectedTable + " ORDER BY 1");
             ResultSet actualRs = right.executeQuery("SELECT * FROM " + actualTable + " ORDER BY 1")) {
            ResultSetMetaData expectedMeta = expectedRs.getMetaData();
            ResultSetMetaData actualMeta = actualRs.getMetaData();
            assertEquals(actualTable + ": column count", expectedMeta.getColumnCount(), actualMeta.getColumnCount());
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
}
