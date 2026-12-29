package dev.heliosares.auxprotect.database.transfer;

import dev.heliosares.auxprotect.core.Parameters;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EmbeddedMariaDb;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.MigrationManager;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;
import dev.heliosares.auxprotect.database.transfer.TransferService.Status;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.AfterClass;
import org.junit.BeforeClass;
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
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Export and import with an embedded MariaDB server as the live database. Every test starts from
 * its own schema, populated through the real write path.
 */
public class TestTransferService {
    private static final String USER_ONE = "$11111111-1111-1111-1111-111111111111";
    private static final String USER_TWO = "$22222222-2222-2222-2222-222222222222";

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

    @Test
    public void export_writesEveryTableAndRows() throws Exception {
        String live = server.freshSchema("transfer_export");
        try (TestPlugin plugin = server.plugin(live)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin);

            TransferService.TransferResult result = service.export("out.db", false);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            File out = exportedFile(plugin, "out.db");
            assertTrue("the export has to produce a file", out.isFile());
            assertFalse("no temporary file may be left behind", temporaryFile(plugin, "out.db").exists());
            assertSameContents(server.open(live), open(out));
            assertEquals("no table may be left out", List.of(), result.getSkipped());
            assertTrue("rows were copied", result.getTotalRows() > 0);
            assertEquals("the blob table has to be covered by the export",
                    1L, (long) result.getRows().get("auxprotect_invblob"));
        }
    }

    @Test
    public void export_inventoryChangeItems_areCopiedAndImportedBack() throws Exception {
        byte[] item = {(byte) 0xc3, (byte) 0x28, 0, (byte) 0xff, (byte) 0x80, 0x41};
        String live = server.freshSchema("transfer_invdiffblob");
        try (TestPlugin plugin = server.plugin(live)) {
            try (Connection raw = server.open(live);
                 PreparedStatement insert = raw.prepareStatement(
                         "INSERT INTO auxprotect_invdiffblob (blobid, ablob, hash) VALUES (?,?,?)")) {
                insert.setLong(1, 987654321L);
                insert.setBytes(2, item);
                insert.setInt(3, Arrays.hashCode(item));
                insert.executeUpdate();
            }
            TransferService service = new TransferService(plugin);

            TransferService.TransferResult exported = service.export("out.db", false);

            assertEquals(exported.getDetail(), Status.OK, exported.getStatus());
            assertEquals("no table may be left out", List.of(), exported.getSkipped());
            assertEquals(Long.valueOf(1), exported.getRows().get("auxprotect_invdiffblob"));

            try (Connection raw = server.open(live); Statement statement = raw.createStatement()) {
                assertEquals(1, statement.executeUpdate("DELETE FROM auxprotect_invdiffblob"));
            }
            TransferService.TransferResult imported = service.importFile("out.db", true);

            assertEquals(imported.getDetail(), Status.OK, imported.getStatus());
            try (Connection raw = server.open(live); Statement statement = raw.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT blobid, ablob, hash FROM auxprotect_invdiffblob")) {
                assertTrue("the deleted row has to be back", rs.next());
                assertEquals(987654321L, rs.getLong(1));
                assertArrayEquals(item, rs.getBytes(2));
                assertEquals(Arrays.hashCode(item), rs.getInt(3));
                assertFalse(rs.next());
            }
        }
    }

    @Test
    public void export_existingFile_needsConfirm() throws Exception {
        String live = server.freshSchema("transfer_export_confirm");
        try (TestPlugin plugin = server.plugin(live)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin);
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
        String live = server.freshSchema("transfer_export_progress");
        try (TestPlugin plugin = server.plugin(live)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin);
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
        String live = server.freshSchema("transfer_import_progress");
        try (TestPlugin plugin = server.plugin(live)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin);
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
        String live = server.freshSchema("transfer_import");
        try (TestPlugin plugin = server.plugin(live)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin);
            assertEquals(Status.OK, service.export("out.db", false).getStatus());
            File out = exportedFile(plugin, "out.db");

            // Mutate the live database: one row more, one row less than the file.
            plugin.add(new DbEntry(USER_ONE, EntryAction.SESSION, false, "target", "added after export"));
            plugin.drain();
            try (Connection raw = server.open(live); Statement statement = raw.createStatement()) {
                statement.execute("DELETE FROM auxprotect_chat");
            }

            TransferService.TransferResult refused = service.importFile("out.db", false);

            assertEquals(Status.DATA_EXISTS, refused.getStatus());
            try (Connection raw = server.open(live); Statement statement = raw.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM auxprotect_chat")) {
                assertTrue(rs.next());
                assertEquals("a refused import must not change the live data", 0, rs.getInt(1));
            }

            TransferService.TransferResult imported = service.importFile("out.db", true);

            assertEquals(imported.getDetail(), Status.OK, imported.getStatus());
            assertSameContents(open(out), server.open(live));
        }
    }

    @Test
    public void import_emptyButExistingTables_succeedsWithoutConfirm() throws Exception {
        Sample sample = exportSample("transfer_empty_source");
        String targetSchema = server.freshSchema("transfer_empty_target");
        try (TestPlugin target = server.plugin(targetSchema)) {
            install(target, sample.file, "out.db");

            TransferService.TransferResult result = new TransferService(target).importFile("out.db", false);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            assertSameContents(open(sample.file), server.open(targetSchema));
        }
    }

    @Test
    public void import_wrongSchemaVersion_isRefusedWithTheVersionFound() throws Exception {
        String live = server.freshSchema("transfer_version");
        try (TestPlugin plugin = server.plugin(live)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin);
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
        String live = server.freshSchema("transfer_notdb");
        try (TestPlugin plugin = server.plugin(live)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin);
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
    public void transfer_onSqlite_reportsNotMySql() throws Exception {
        File live = file("mysql-only.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, live, null, null)) {
            plugin.add(new DbEntry(USER_ONE, EntryAction.SESSION, false, "target", "hello"));
            plugin.drain();
            TransferService service = new TransferService(plugin);

            assertEquals(Status.NOT_MYSQL, service.export("out.db", false).getStatus());
            assertEquals(Status.NOT_MYSQL, service.importFile("out.db", true).getStatus());
            assertFalse(exportedFile(plugin, "out.db").exists());
        }
    }

    @Test
    public void transfer_whenAnotherTransferHeld_reportsBusy() throws Exception {
        String live = server.freshSchema("transfer_busy");
        try (TestPlugin plugin = server.plugin(live)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin);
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

    private static void run(Connection connection, String... statements) throws SQLException {
        try (connection; Statement statement = connection.createStatement()) {
            for (String sql : statements) statement.execute(sql);
        }
    }

    private static void assertNoCheckFileLeft(TestPlugin plugin) {
        String[] left = databaseDirectory(plugin).list((dir, name) -> name.startsWith("import-check-"));
        assertEquals("the temporary schema must be deleted", 0, left == null ? 0 : left.length);
    }

    @Test
    public void import_fileWithTheOldHasblobColumn_importsEveryRow() throws Exception {
        String live = server.freshSchema("transfer_import_hasblob");
        try (TestPlugin plugin = server.plugin(live)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin);
            assertEquals(Status.OK, service.export("out.db", false).getStatus());
            File file = exportedFile(plugin, "out.db");
            // An old table has the column in the middle, which would shift every later value.
            run(open(file), "ALTER TABLE auxprotect_inventory RENAME TO moved",
                    "CREATE TABLE auxprotect_inventory AS SELECT time, uid, action_id, 1 AS hasblob, world_id, x, y, z, target_id, data, blobid, qty, damage FROM moved",
                    "DROP TABLE moved");
            int before = count(live, "auxprotect_inventory");
            assertTrue(before > 0);

            TransferService.TransferResult result = service.importFile("out.db", true);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            assertEquals(before, count(live, "auxprotect_inventory"));
            try (Connection a = open(file); Statement s = a.createStatement();
                 ResultSet old = s.executeQuery("SELECT time, blobid, data FROM auxprotect_inventory ORDER BY time");
                 Connection b = server.open(live); Statement t = b.createStatement();
                 ResultSet now = t.executeQuery("SELECT time, blobid, data FROM auxprotect_inventory ORDER BY time")) {
                while (old.next()) {
                    assertTrue(now.next());
                    for (int i = 1; i <= 3; i++) assertEquals(old.getString(i), now.getString(i));
                }
            }
            assertNoCheckFileLeft(plugin);
        }
    }

    @Test
    public void import_fileWithUnknownColumns_isRefusedAndTheLiveRowsStay() throws Exception {
        String live = server.freshSchema("transfer_import_unknown");
        try (TestPlugin plugin = server.plugin(live)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin);
            assertEquals(Status.OK, service.export("out.db", false).getStatus());
            run(open(exportedFile(plugin, "out.db")), "ALTER TABLE auxprotect_chat ADD COLUMN mood TEXT",
                    "ALTER TABLE auxprotect_main ADD COLUMN extra TEXT", "DELETE FROM auxprotect_main");
            int before = count(live, "auxprotect_main");
            assertTrue(before > 0);

            TransferService.TransferResult result = service.importFile("out.db", true);

            assertEquals(Status.FAILED, result.getStatus());
            assertEquals("Unknown columns: auxprotect_chat.mood, auxprotect_main.extra. Nothing was changed.", result.getDetail());
            assertEquals(before, count(live, "auxprotect_main"));
            assertNoCheckFileLeft(plugin);
        }
    }

    @Test
    public void export_databaseWithTheOldHasblobColumn_works() throws Exception {
        String live = server.freshSchema("transfer_export_hasblob");
        try (TestPlugin plugin = server.plugin(live)) {
            populate(plugin, live);
            run(server.open(live), "ALTER TABLE auxprotect_inventory ADD COLUMN hasblob BOOL AFTER action_id");

            TransferService.TransferResult result = new TransferService(plugin).export("out.db", false);

            assertEquals(result.getDetail(), Status.OK, result.getStatus());
            assertEquals(count(live, "auxprotect_inventory"), (long) result.getRows().get("auxprotect_inventory"));
        }
    }

    @Test
    public void import_reloadsTheCachesSoUidsAndLookupsSeeTheFile() throws Exception {
        Sample sample = exportSample("transfer_cache_source");
        String targetSchema = server.freshSchema("transfer_cache_target");
        try (TestPlugin target = server.plugin(targetSchema)) {
            install(target, sample.file, "out.db");
            // The target's first uid is mapped to another user and cached before the import.
            target.add(new DbEntry(USER_TWO, EntryAction.SESSION, false, "target", "target's own row"));
            target.drain();
            int targetId = target.getSqlManager().getUserManager().getUID(USER_TWO, false);
            assertEquals("setup: both databases map their first user to the same id",
                    sample.sourceUid, targetId);
            assertEquals(USER_TWO, target.getSqlManager().getUserManager().getUUIDFromUID(targetId));

            TransferService.TransferResult result = new TransferService(target).importFile("out.db", true);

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
        String live = server.freshSchema("transfer_after_export");
        try (TestPlugin plugin = server.plugin(live)) {
            populate(plugin, live);
            SQLManager sql = plugin.getSqlManager();
            assertEquals(Status.OK, new TransferService(plugin).export("out.db", false).getStatus());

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
        String live = server.freshSchema("transfer_export_failure");
        try (PrintRecordingPlugin plugin = new PrintRecordingPlugin(live)) {
            populate(plugin, live);
            TransferService service = new TransferService(plugin);
            assertEquals(Status.OK, service.export("out.db", false).getStatus());
            File out = exportedFile(plugin, "out.db");
            byte[] before = Files.readAllBytes(out.toPath());

            // A source column the destination does not have makes the copy fail mid-table.
            try (Connection raw = server.open(live); Statement statement = raw.createStatement()) {
                statement.execute("ALTER TABLE auxprotect_chat RENAME COLUMN data TO data_renamed");
            }

            TransferService.TransferResult result = service.export("out.db", true);

            assertEquals(Status.FAILED, result.getStatus());
            assertNotNull(result.getDetail());
            assertEquals("the failure has to be printed exactly once: " + plugin.printed, 1, plugin.printed.size());
            assertEquals(result.getDetail(), plugin.printed.get(0).getMessage());
            assertArrayEquals("a failed export must not modify the existing file",
                    before, Files.readAllBytes(out.toPath()));
            assertFalse(temporaryFile(plugin, "out.db").exists());
            assertFalse(plugin.getSqlManager().isTransferring());
        }
    }

    /**
     * Records every exception the plugin prints.
     */
    private static final class PrintRecordingPlugin extends TestPlugin {
        private final List<Throwable> printed = new CopyOnWriteArrayList<>();

        PrintRecordingPlugin(String schema) throws Exception {
            super(server.hostAndPort(), schema, null, null, EmbeddedMariaDb.USER, EmbeddedMariaDb.PASS);
        }

        @Override
        public void print(Throwable t) {
            // Null while the TestPlugin constructor is still running.
            if (printed != null) {
                printed.add(t);
            }
            super.print(t);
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
    private Sample exportSample(String schema) throws Exception {
        String live = server.freshSchema(schema);
        try (TestPlugin source = server.plugin(live)) {
            populate(source, live);
            assertEquals(Status.OK, new TransferService(source).export("out.db", false).getStatus());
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
    private static void populate(TestPlugin plugin, String live) throws Exception {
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
        try (Connection raw = server.open(live);
             PreparedStatement insert = raw.prepareStatement(
                     "INSERT INTO auxprotect_invblob (blobid, ablob, hash) VALUES (?,?,?)")) {
            insert.setLong(1, 123456789L);
            insert.setBytes(2, blob);
            insert.setInt(3, Arrays.hashCode(blob));
            insert.executeUpdate();
        }
    }

    private static int count(String schema, String table) throws SQLException {
        try (Connection raw = server.open(schema); Statement statement = raw.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return rs.next() ? rs.getInt(1) : -1;
        }
    }

    /**
     * Compares every table of two databases, in either direction, and closes both connections.
     */
    private static void assertSameContents(Connection expectedDatabase, Connection actualDatabase) throws SQLException {
        try (Connection expected = expectedDatabase; Connection actual = actualDatabase) {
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
}
