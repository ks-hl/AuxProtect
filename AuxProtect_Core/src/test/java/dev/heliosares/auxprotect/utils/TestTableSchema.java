package dev.heliosares.auxprotect.utils;

import dev.heliosares.auxprotect.core.PlatformType;
import dev.heliosares.auxprotect.database.MigrationFixtures;
import dev.heliosares.auxprotect.database.Table;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class TestTableSchema {
    @Test
    public void freshInstallCreatesTheLookupsTable() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "lookups.db");
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
            // The fresh install creates every entry table this platform supports.
        }
        List<String> columns = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             var statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT name FROM pragma_table_info('auxprotect_lookups') ORDER BY cid")) {
            while (rs.next()) {
                columns.add(rs.getString(1));
            }
        }
        assertEquals(List.of("time", "uid", "target", "data"), columns);
    }

    @Test
    public void lookupsPurgeInterval_missingKey_defaultsToNinetyDaysAndOthersKeepTheOldDefault() throws Exception {
        String config = "AutoPurge:\n"
                + "  Enabled: true\n"
                + "  default: 180d\n"
                + "  periodicity: 3d\n"
                + "  Table:\n"
                + "    auxprotect_main: default\n";
        File file = new File(MigrationFixtures.newDirectory(), "autopurge.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null, config)) {
            assertEquals("the lookup log defaults to 90 days when its key is missing",
                    90L * 86_400_000L, Table.AUXPROTECT_LOOKUPS.getAutoPurgeInterval());
            assertEquals("every other table still falls back to AutoPurge.default",
                    180L * 86_400_000L, Table.AUXPROTECT_MAIN.getAutoPurgeInterval());
            String written = Files.readString(new File(plugin.getDataFolder(), "config.yml").toPath());
            assertTrue(written, written.contains("auxprotect_lookups: 90d"));
        } finally {
            // The interval is static table state; leave it as the other tests found it.
            Table.AUXPROTECT_LOOKUPS.setAutoPurgeInterval(0);
            Table.AUXPROTECT_MAIN.setAutoPurgeInterval(0);
        }
    }

    @Test
    public void testTables() {
        for (PlatformType platformType : PlatformType.values()) {
            if (platformType == PlatformType.NONE) continue;
            System.out.println("Checking " + platformType);
            for (Table table : Table.values()) {
                System.out.println("    " + table);
                if (!table.hasAPEntries()) continue;
                String header = table.getValuesHeader(platformType);
                assert header != null;
                assertEquals(table.getNumColumns(platformType), header.replaceAll("[^,]+", "").length() + 1);
            }
        }
    }
}
