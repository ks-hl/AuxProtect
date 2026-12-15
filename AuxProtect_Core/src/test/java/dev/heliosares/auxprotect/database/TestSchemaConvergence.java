package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * An upgraded database must be indistinguishable from a fresh install: the same tables, the same
 * columns with the same type affinity, and the same indexes by columns and uniqueness. Every migrated
 * fixture is compared against a freshly created database, never against another migrated one, so an
 * object both migrations create cannot pass by agreeing with itself. A primary key on time and a
 * unique index on time both enforce the invariant, so they are treated as equal.
 */
public class TestSchemaConvergence {

    /**
     * Non-AP tables the migration must leave in the same shape as a fresh install.
     */
    private static final Set<String> EXTRA_TABLES = Set.of("auxprotect_uids", "auxprotect_migration_tasks",
            "auxprotect_invdiff");

    @Test
    public void upgradedFifteenMatchesFreshInstall() throws Exception {
        File fresh = freshInstall();
        File upgraded = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        try (TestPlugin ignored = TestMigration.open(upgraded)) {
            assertSameSchema(fresh, upgraded);
        }
    }

    @Test
    public void migratedV19FixturesMatchAFreshInstall() throws Exception {
        File fresh = freshInstall();
        MigrationFixtures fixtures = new MigrationFixtures(MigrationFixtures.newDirectory());
        Map<String, File> migrated = new LinkedHashMap<>();
        migrated.put("clean", fixtures.v19Clean());
        migrated.put("partial uids", fixtures.v19PartialUids());
        migrated.put("partial chat", fixtures.v19PartialChat());
        migrated.put("stale time indexes", fixtures.v19PartialUidsWithStaleTimeIndexes());

        for (Map.Entry<String, File> entry : migrated.entrySet()) {
            try (TestPlugin ignored = TestMigration.open(entry.getValue())) {
                assertSameSchema(fresh, entry.getValue());
            }
        }
    }

    private static File freshInstall() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "fresh.db");
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
        }
        return file;
    }

    private static void assertSameSchema(File expectedFile, File actualFile) throws SQLException {
        try (Connection expected = TestMigration.openConnection(expectedFile);
             Connection actual = TestMigration.openConnection(actualFile)) {
            // Driven by the fresh install, so a table the migration invents shows up as an extra one
            // instead of being skipped. Tables neither side creates are skipped.
            List<String> tables = userTables(expected);
            assertFalse("the fresh install must create tables to compare", tables.isEmpty());
            assertEquals("tables in " + actualFile.getName(), new TreeSet<>(tables),
                    new TreeSet<>(userTables(actual)));

            for (String table : tables) {
                Schema expectedSchema = schema(expected, table);
                Schema actualSchema = schema(actual, table);
                assertEquals(table + " columns in " + actualFile.getName(),
                        expectedSchema.columns(), actualSchema.columns());
                assertEquals(table + " unique keys in " + actualFile.getName(),
                        expectedSchema.unique(), actualSchema.unique());
                assertEquals(table + " indexes in " + actualFile.getName(),
                        expectedSchema.indexes(), actualSchema.indexes());
            }

            // Indexing is on in the test config, so the non-unique index sets are real on both sides.
            assertFalse("the comparison must include non-unique indexes",
                    schema(expected, "auxprotect_main").indexes().isEmpty());
            assertFalse("the comparison must include non-unique indexes",
                    schema(actual, "auxprotect_main").indexes().isEmpty());
        }
    }

    /**
     * Every table the comparison covers: the fresh install's own user tables filtered to the AP-entries
     * tables plus the uids and migration-task tables, which have no AP entries of their own.
     */
    private static List<String> userTables(Connection connection) throws SQLException {
        Set<String> wanted = new LinkedHashSet<>(EXTRA_TABLES);
        for (Table table : Table.values()) {
            if (table.hasAPEntries()) wanted.add(table.toString());
        }
        List<String> out = new ArrayList<>();
        for (String name : allTables(connection)) {
            if (wanted.contains(name)) out.add(name);
        }
        return out;
    }

    private static List<String> allTables(Connection connection) throws SQLException {
        List<String> out = new ArrayList<>();
        try (var statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT name FROM sqlite_master WHERE type='table' "
                     + "AND name NOT LIKE 'sqlite_%' ORDER BY name")) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    private record Schema(Map<String, String> columns, Set<String> unique, Set<String> indexes) {
    }

    private static Schema schema(Connection connection, String table) throws SQLException {
        Map<String, String> columns = new LinkedHashMap<>();
        Set<String> unique = new LinkedHashSet<>();
        Set<String> indexes = new LinkedHashSet<>();

        try (var statement = connection.prepareStatement("SELECT name, type, pk FROM pragma_table_info(?)")) {
            statement.setString(1, table);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    columns.put(rs.getString("name"), affinity(rs.getString("type")));
                    if (rs.getInt("pk") > 0) {
                        // A primary key enforces uniqueness just like a unique index does.
                        unique.add(rs.getString("name"));
                    }
                }
            }
        }

        Map<String, Boolean> indexNames = new LinkedHashMap<>();
        try (var statement = connection.prepareStatement("SELECT name, \"unique\" FROM pragma_index_list(?)")) {
            statement.setString(1, table);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    indexNames.put(rs.getString(1), rs.getInt(2) == 1);
                }
            }
        }
        for (Map.Entry<String, Boolean> index : indexNames.entrySet()) {
            List<String> indexColumns = new ArrayList<>();
            try (var statement = connection.prepareStatement("SELECT name FROM pragma_index_info(?) ORDER BY seqno")) {
                statement.setString(1, index.getKey());
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        indexColumns.add(rs.getString(1));
                    }
                }
            }
            String key = String.join(",", indexColumns);
            if (index.getValue()) {
                unique.add(key);
            } else {
                indexes.add(key);
            }
        }
        return new Schema(columns, unique, indexes);
    }

    /**
     * SQLite's type affinity rules, so LONGTEXT in one schema and TEXT in another compare equal but
     * INTEGER and TEXT do not.
     */
    private static String affinity(String type) {
        String upper = type == null ? "" : type.toUpperCase();
        if (upper.contains("INT")) return "INTEGER";
        if (upper.contains("CHAR") || upper.contains("CLOB") || upper.contains("TEXT")) return "TEXT";
        if (upper.contains("BLOB") || upper.isEmpty()) return "BLOB";
        if (upper.contains("REAL") || upper.contains("FLOA") || upper.contains("DOUB")) return "REAL";
        return "NUMERIC";
    }
}
