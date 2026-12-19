package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.database.migrations.MigrationContext;
import dev.heliosares.auxprotect.database.migrations.TimestampDedupe;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Duplicate timestamps are resolved inside their own millisecond, never by multiplying again, and
 * invdiff is left alone because it is not an entry table and rows written before v20 may share a
 * millisecond; step 22 keys it by (uid, time, slot).
 *
 * <p>The probe database is built directly so its tables have no primary key on time, which is the
 * situation the dedupe exists for.
 */
public class TestTimestampDedupe {

    private static final long MILLIS = 1_650_000_000_000L;
    private static final long BASE = MILLIS * Snowflake.COUNTER_FACTOR;

    @Test
    public void constructor_nonPositiveChunkSize_throws() {
        IllegalArgumentException zero = assertThrows(IllegalArgumentException.class, () -> new TimestampDedupe(0));
        assertEquals("chunkSize must be greater than 0: 0", zero.getMessage());
        IllegalArgumentException negative = assertThrows(IllegalArgumentException.class, () -> new TimestampDedupe(-1));
        assertEquals("chunkSize must be greater than 0: -1", negative.getMessage());
    }

    @Test
    public void constructor_chunkSizeOne_isAccepted() {
        new TimestampDedupe(1);
    }

    @Test
    public void duplicatesMoveWithinTheirOwnMillisecond() throws Exception {
        try (Probe probe = probe(false)) {
            run(probe, connection -> {
                // Three rows share one timestamp; the neighbour already sits on a higher counter.
                for (int i = 0; i < 3; i++) {
                    insertMain(connection, BASE + 5, 128 + i);
                }
                insertMain(connection, BASE + 9, 140);
                return null;
            }, connection -> {
                List<Long> times = times(connection, Table.AUXPROTECT_MAIN);
                assertEquals(4, times.size());
                assertEquals("no duplicates remain", 4, new HashSet<>(times).size());
                assertTrue("every row is in the original millisecond",
                        times.stream().allMatch(t -> t / Snowflake.COUNTER_FACTOR == MILLIS));
                assertTrue("the neighbour keeps its timestamp", times.contains(BASE + 9));
                assertFalse("no row was scaled again",
                        times.stream().anyMatch(t -> t / Snowflake.COUNTER_FACTOR != MILLIS));
                return null;
            });
        }
    }

    @Test
    public void invdiffTimestampsAreNotDeduplicated() throws Exception {
        try (Probe probe = probe(false)) {
            run(probe, connection -> {
                for (int slot = 0; slot < 3; slot++) {
                    execute(connection, "INSERT INTO " + Table.AUXPROTECT_INVDIFF
                            + " (time, uid, slot, qty, blobid, damage) VALUES (?, 1, ?, 1, NULL, NULL)", BASE + 7, slot);
                }
                insertMain(connection, BASE + 5, 128);
                insertMain(connection, BASE + 5, 129);
                return null;
            }, connection -> {
                List<Long> times = times(connection, Table.AUXPROTECT_INVDIFF);
                assertEquals(3, times.size());
                assertEquals("invdiff rows written before v20 may share a millisecond",
                        Set.of(BASE + 7), new HashSet<>(times));
                return null;
            });
        }
    }

    @Test
    public void mysqlPlanDividesByTheSnowflakeFactorWithDiv() {
        String sql = TimestampDedupe.dedupePlanQuery("ap_migration_row", "auxprotect_main",
                Snowflake.COUNTER_FACTOR, true);
        assertTrue(sql, sql.contains("DIV"));
        assertFalse("MySQL must not divide the timestamp with decimal division: " + sql, sql.contains(" / "));
        // Both partition clauses, the outer WHERE, and both places inside the subquery.
        assertEquals("the truncated millisecond is used in every clause", 5,
                occurrences(sql, "time DIV " + Snowflake.COUNTER_FACTOR));
        assertTrue(sql.contains("auxprotect_main"));
        assertTrue(sql.contains("ap_migration_row"));
    }

    @Test
    public void sqlitePlanDividesByTheSnowflakeFactorWithSlash() {
        String sql = TimestampDedupe.dedupePlanQuery("rowid", "auxprotect_chat",
                Snowflake.COUNTER_FACTOR, false);
        assertFalse("DIV is not an operator on SQLite: " + sql, sql.contains("DIV"));
        // Both partition clauses, the outer WHERE, and both places inside the subquery.
        assertEquals("the truncated millisecond is used in every clause", 5,
                occurrences(sql, "time / " + Snowflake.COUNTER_FACTOR));
        assertTrue(sql.contains("auxprotect_chat"));
        assertTrue(sql.contains("rowid"));
    }

    @Test
    public void bothPlansNameTheSameTableAndIdColumn() {
        String mysql = TimestampDedupe.dedupePlanQuery("ap_migration_row", "auxprotect_longterm",
                Snowflake.COUNTER_FACTOR, true);
        String sqlite = TimestampDedupe.dedupePlanQuery("ap_migration_row", "auxprotect_longterm",
                Snowflake.COUNTER_FACTOR, false);
        assertTrue(mysql.contains("auxprotect_longterm"));
        assertTrue(sqlite.contains("auxprotect_longterm"));
        assertTrue("both plans target the same id column", mysql.contains("ap_migration_row AS ap_id"));
        assertTrue("both plans target the same id column", sqlite.contains("ap_migration_row AS ap_id"));
    }

    private static int occurrences(String haystack, String needle) {
        int count = 0;
        for (int at = haystack.indexOf(needle); at >= 0; at = haystack.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    @Test
    public void helperColumnIsDroppedEvenWithoutDuplicateTimestamps() throws Exception {
        try (Probe probe = probe(true)) {
            run(probe, connection -> {
                insertMain(connection, BASE + 3, 128);
                insertMain(connection, BASE + 11, 129);
                assertTrue("the probe starts with the leftover helper column",
                        hasColumn(connection, Table.AUXPROTECT_MAIN.toString(), "ap_migration_row"));
                return null;
            }, connection -> {
                assertFalse("a table without duplicates still has to lose a leftover helper column",
                        hasColumn(connection, Table.AUXPROTECT_MAIN.toString(), "ap_migration_row"));
                assertEquals("the rows must survive the cleanup", 2, count(connection, Table.AUXPROTECT_MAIN));
                return null;
            });
        }
    }

    @Test
    public void failedCleanupDoesNotReplaceTheExceptionThatEndedTheRun() throws Exception {
        try (Probe probe = probe(true)) {
            try (Connection connection = open(probe.file())) {
                insertMain(connection, BASE + 5, 128);
                insertMain(connection, BASE + 5, 129);
                // SQLite refuses to drop a column an index still names, which is the cleanup failing
                // the way a half finished MySQL run leaves it. The trigger supplies the primary
                // failure the cleanup must not hide.
                execute(connection, "CREATE INDEX idx_probe_helper ON " + Table.AUXPROTECT_MAIN
                        + " (ap_migration_row)");
                execute(connection, "CREATE TRIGGER probe_boom BEFORE UPDATE ON " + Table.AUXPROTECT_MAIN
                        + " BEGIN SELECT RAISE(ABORT, 'probe boom'); END");

                SQLException thrown = assertThrows(SQLException.class, () ->
                        new MigrationManager(probe.plugin().getSqlManager(), connection, probe.plugin()).preMigrate());
                assertTrue("the original failure must survive: " + thrown.getMessage(),
                        thrown.getMessage().contains("probe boom"));
                assertEquals("the cleanup failure must be attached, not thrown in its place",
                        1, thrown.getSuppressed().length);
            }
        }
    }

    @Test
    public void failedCleanupWithoutAnotherFailureOnlyWarns() throws Exception {
        try (Probe probe = probe(true)) {
            try (Connection connection = open(probe.file())) {
                insertMain(connection, BASE + 3, 128);
                insertMain(connection, BASE + 11, 129);
                execute(connection, "CREATE INDEX idx_probe_helper ON " + Table.AUXPROTECT_MAIN
                        + " (ap_migration_row)");

                new MigrationManager(probe.plugin().getSqlManager(), connection, probe.plugin()).preMigrate();

                assertTrue("the column stays while the index that blocks the drop is there",
                        hasColumn(connection, Table.AUXPROTECT_MAIN.toString(), "ap_migration_row"));
                assertEquals("a failed cleanup must not cost the rows", 2,
                        count(connection, Table.AUXPROTECT_MAIN));
            }
        }
    }

    @Test
    public void leftoverHelperColumnIsDroppedAndDoesNotBlockDedupe() throws Exception {
        try (Probe probe = probe(true)) {
            run(probe, connection -> {
                for (int i = 0; i < 3; i++) {
                    insertMain(connection, BASE + 5, 128 + i);
                }
                insertMain(connection, BASE + 9, 140);
                assertTrue("the probe starts with the leftover helper column",
                        hasColumn(connection, Table.AUXPROTECT_MAIN.toString(), "ap_migration_row"));
                return null;
            }, connection -> {
                List<Long> times = times(connection, Table.AUXPROTECT_MAIN);
                assertEquals(4, times.size());
                assertEquals("no duplicates remain", 4, new HashSet<>(times).size());
                assertTrue("every row is in the original millisecond",
                        times.stream().allMatch(t -> t / Snowflake.COUNTER_FACTOR == MILLIS));
                assertTrue("the neighbour keeps its timestamp", times.contains(BASE + 9));
                assertFalse("a leftover helper column must not survive the migration",
                        hasColumn(connection, Table.AUXPROTECT_MAIN.toString(), "ap_migration_row"));
                return null;
            });
        }
    }

    @Test
    public void severalDuplicateGroupsAreAllResolved() throws Exception {
        try (Probe probe = probe(false)) {
            run(probe, connection -> {
                connection.setAutoCommit(false);
                long[] groups = {BASE + 3, BASE + 2 * Snowflake.COUNTER_FACTOR + 4, BASE + 5 * Snowflake.COUNTER_FACTOR + 6};
                int n = 0;
                for (int g = 0; g < 3; g++) {
                    for (int i = 0; i < g + 2; i++) insertMain(connection, groups[g], 100 + n++);
                }
                insertMain(connection, BASE + 10, 1);
                insertMain(connection, BASE + 3 * Snowflake.COUNTER_FACTOR + 11, 2);
                insertMain(connection, BASE + 7 * Snowflake.COUNTER_FACTOR + 12, 3);
                connection.commit();
                connection.setAutoCommit(true);
                return null;
            }, connection -> {
                List<Long> times = times(connection, Table.AUXPROTECT_MAIN);
                assertEquals(12, times.size());
                assertEquals("no duplicates remain", 12, new HashSet<>(times).size());
                assertEquals(Set.of(MILLIS, MILLIS + 2, MILLIS + 5, MILLIS + 3, MILLIS + 7),
                        new HashSet<>(times.stream().map(t -> t / Snowflake.COUNTER_FACTOR).toList()));
                assertTrue(times.contains(BASE + 10));
                assertTrue(times.contains(BASE + 3 * Snowflake.COUNTER_FACTOR + 11));
                assertTrue(times.contains(BASE + 7 * Snowflake.COUNTER_FACTOR + 12));
                return null;
            });
        }
    }

    @Test
    public void twoGroupsInOneMillisecondDoNotCollide() throws Exception {
        try (Probe probe = probe(false)) {
            run(probe, connection -> {
                insertMain(connection, BASE + 5, 1);
                insertMain(connection, BASE + 5, 2);
                insertMain(connection, BASE + 7, 3);
                insertMain(connection, BASE + 7, 4);
                insertMain(connection, BASE + 9, 5);
                return null;
            }, connection -> {
                List<Long> times = times(connection, Table.AUXPROTECT_MAIN);
                assertEquals(5, new HashSet<>(times).size());
                assertTrue(times.stream().allMatch(t -> t / Snowflake.COUNTER_FACTOR == MILLIS));
                assertTrue(times.contains(BASE + 9));
                return null;
            });
        }
    }

    @Test
    public void chunkedApplyMovesEveryRow() throws Exception {
        try (Probe probe = probe(false); Connection connection = open(probe.file())) {
            for (int i = 0; i < 7; i++) insertMain(connection, BASE + 5, i);
            insertMain(connection, BASE + 20, 10);
            insertMain(connection, BASE + 30, 11);
            new TimestampDedupe(2).run(new MigrationContext(probe.plugin().getSqlManager(), connection, probe.plugin()));
            List<Long> times = times(connection, Table.AUXPROTECT_MAIN);
            assertEquals(9, new HashSet<>(times).size());
            assertTrue(times.stream().allMatch(t -> t / Snowflake.COUNTER_FACTOR == MILLIS));
        }
    }

    @Test
    public void overflowLeavesTheTableUntouched() throws Exception {
        try (Probe probe = probe(false); Connection connection = open(probe.file())) {
            insertMain(connection, BASE + Snowflake.COUNTER_FACTOR - 1, 1);
            insertMain(connection, BASE + 5, 2);
            insertMain(connection, BASE + 5, 3);
            List<Long> before = times(connection, Table.AUXPROTECT_MAIN);
            IllegalStateException e = assertThrows(IllegalStateException.class, () ->
                    new TimestampDedupe().run(new MigrationContext(probe.plugin().getSqlManager(), connection, probe.plugin())));
            assertTrue(e.getMessage(), e.getMessage().startsWith("No free timestamp left in millisecond "));
            assertEquals(before, times(connection, Table.AUXPROTECT_MAIN));
        }
    }

    @Test
    public void planTableIsGoneAfterwards() throws Exception {
        try (Probe probe = probe(false); Connection connection = open(probe.file())) {
            execute(connection, "CREATE TEMP TABLE ap_dedupe_plan (id INTEGER PRIMARY KEY, new_time INTEGER NOT NULL)");
            execute(connection, "INSERT INTO ap_dedupe_plan VALUES (999, 1)");
            for (int i = 0; i < 3; i++) insertMain(connection, BASE + 5, i);
            new TimestampDedupe().run(new MigrationContext(probe.plugin().getSqlManager(), connection, probe.plugin()));
            assertEquals(3, new HashSet<>(times(connection, Table.AUXPROTECT_MAIN)).size());
            try (var st = connection.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM sqlite_temp_master WHERE name='ap_dedupe_plan'")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
        }
    }

    private static int count(Connection connection, Table table) throws SQLException {
        try (var statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return rs.next() ? rs.getInt(1) : -1;
        }
    }

    private static boolean hasColumn(Connection connection, String table, String column) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT 1 FROM pragma_table_info(?) WHERE name=?")) {
            statement.setString(1, table);
            statement.setString(2, column);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        }
    }

    /**
     * Opens a probe database with pre-v20 tables and hands it to a migration whose phases run
     * against it.
     */
    private record Probe(TestPlugin plugin, File file) implements AutoCloseable {
        @Override
        public void close() {
            plugin.close();
        }
    }

    /**
     * @param helperColumn also create the dedupe helper column, the shape a MySQL run leaves behind
     *                     when it dies after adding it.
     */
    private static Probe probe(boolean helperColumn) throws Exception {
        File dir = MigrationFixtures.newDirectory();
        File probe = new File(dir, "probe.db");
        try (Connection connection = open(probe)) {
            execute(connection, "CREATE TABLE auxprotect_main (time BIGINT, uid integer, action_id SMALLINT, "
                    + "world_id SMALLINT, x INTEGER, y SMALLINT, z INTEGER, target_id integer, data LONGTEXT"
                    + (helperColumn ? ", ap_migration_row BIGINT" : "") + ")");
            execute(connection, "CREATE TABLE auxprotect_invdiff (time BIGINT, uid INT, slot INT, qty INT, "
                    + "blobid BIGINT, damage INT)");
        }
        TestPlugin plugin = new TestPlugin(null, null, null, new File(dir, "unrelated.db"), null, null);
        return new Probe(plugin, probe);
    }

    @FunctionalInterface
    private interface ProbeTask {
        Void run(Connection connection) throws SQLException;
    }

    private static void run(Probe probe, ProbeTask setup, ProbeTask check) throws Exception {
        try (Connection connection = open(probe.file())) {
            setup.run(connection);
            new MigrationManager(probe.plugin().getSqlManager(), connection, probe.plugin()).preMigrate();
            check.run(connection);
        }
    }

    private static void insertMain(Connection connection, long time, int action) throws SQLException {
        execute(connection, "INSERT INTO " + Table.AUXPROTECT_MAIN
                        + " (time, uid, action_id, world_id, x, y, z, target_id, data) VALUES (?, 1, ?, 0, 0, 0, 0, -1, NULL)",
                time, action);
    }

    private static List<Long> times(Connection connection, Table table) throws SQLException {
        List<Long> out = new ArrayList<>();
        try (var statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT time FROM " + table + " ORDER BY time")) {
            while (rs.next()) {
                out.add(rs.getLong(1));
            }
        }
        return out;
    }

    private static void execute(Connection connection, String sql, Object... args) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            statement.executeUpdate();
        }
    }

    private static Connection open(File file) throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
    }
}
