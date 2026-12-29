package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * AuxProtect on a Java whose language is Turkish, where "I" lower-cases to a dotless i.
 */
public class TestTurkishLocale {
    private Locale before;

    @Before
    public void speakTurkish() {
        before = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        assertEquals("the locale has the dotless i", "u\u0131ds", "UIDS".toLowerCase());
    }

    @After
    public void restore() {
        Locale.setDefault(before);
    }

    private static Set<String> names(File file, String type) throws SQLException {
        Set<String> names = new TreeSet<>();
        try (Connection c = TestMigration.openConnection(file); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT name FROM sqlite_master WHERE type='" + type + "'")) {
            while (rs.next()) names.add(rs.getString(1));
        }
        return names;
    }

    private static void assertAscii(Set<String> names) {
        for (String name : names) assertTrue(name, name.chars().allMatch(c -> c < 128));
    }

    /**
     * Gives every table the name 1.3.x used on such a server, and returns how many that changed.
     */
    private static int renameToTurkish(File file, Set<String> tables) throws SQLException {
        int renamed = 0;
        try (Connection c = TestMigration.openConnection(file)) {
            for (String table : tables) {
                if (table.startsWith("sqlite_") || SQLManager.dotless(table).equals(table)) continue;
                TestMigration.execute(c, "ALTER TABLE " + table + " RENAME TO \"" + SQLManager.dotless(table) + "\"");
                renamed++;
            }
        }
        return renamed;
    }

    @Test
    public void newDatabase_getsPlainAsciiNames() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "turkish-new.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.pauseQueue();
            plugin.add(new DbEntry("#user", EntryAction.LEASH, false, "#target", ""));
            plugin.drainForShutdown();
        }
        Set<String> tables = names(file, "table");
        assertAscii(tables);
        assertAscii(names(file, "index"));
        assertTrue(tables.toString(), tables.containsAll(List.of("auxprotect_main", "auxprotect_uids", "auxprotect_api_actions")));
        try (Connection c = TestMigration.openConnection(file)) {
            assertEquals(1, TestMigration.count(c, "SELECT COUNT(*) FROM auxprotect_main"));
        }
    }

    @Test
    public void currentDatabaseWithTurkishNames_opensWithItsRowsUnderTheRightNames() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "turkish-22.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.pauseQueue();
            for (int i = 0; i < 3; i++)
                plugin.add(new DbEntry("#user", EntryAction.LEASH, false, "#target", "row " + i));
            plugin.drainForShutdown();
        }
        Set<String> tables = names(file, "table");
        Set<String> indexes = names(file, "index");
        assertTrue(renameToTurkish(file, tables) > 5);
        try (Connection c = TestMigration.openConnection(file)) {
            TestMigration.execute(c, "DROP INDEX idx_auxprotect_main_action_uid");
            TestMigration.execute(c, "CREATE INDEX \"idx_auxprotect_ma\u0131n_action_uid\" ON \"auxprotect_ma\u0131n\" (action_id, uid)");
        }
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            assertEquals(3, plugin.getSqlManager().count(Table.AUXPROTECT_MAIN));
            assertEquals("not a new database", 22, plugin.getSqlManager().getOriginalVersion());
        }
        assertEquals(tables, names(file, "table"));
        assertEquals("indexes under the old names are replaced", indexes, names(file, "index"));
    }

    @Test
    public void oldDatabaseWithTurkishNames_isUpgradedWithItsRows() throws Exception {
        File file = new MigrationFixtures(MigrationFixtures.newDirectory()).v15();
        renameToTurkish(file, names(file, "table"));
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            assertEquals(MigrationFixtures.MAIN_ROWS, plugin.getSqlManager().count(Table.AUXPROTECT_MAIN));
            assertEquals(MigrationFixtures.CHAT_ROWS, plugin.getSqlManager().count(Table.AUXPROTECT_CHAT));
            assertEquals(15, plugin.getSqlManager().getOriginalVersion());
        }
        assertAscii(names(file, "table"));
    }

    @Test
    public void bothSpellingsOfATable_areRefusedAndNothingIsRenamed() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "turkish-both.db");
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
            // Creates the schema.
        }
        renameToTurkish(file, names(file, "table"));
        try (Connection c = TestMigration.openConnection(file)) {
            TestMigration.execute(c, "CREATE TABLE auxprotect_position (time BIGINT)");
        }
        Set<String> tables = names(file, "table");
        SQLException e = assertThrows(SQLException.class, () -> new TestPlugin(null, null, null, file, null, null));
        assertTrue(e.toString(), e.getMessage().contains("auxprotect_pos\u0131t\u0131on and auxprotect_position"));
        assertEquals(tables, names(file, "table"));
    }

    @Test
    public void purgeKeyWithTurkishLetters_movesToTheRightKeyAndWins() throws Exception {
        String config = "AutoPurge:\n  Table:\n    auxprotect_main: 100d\n    auxprotect_ma\u0131n: 200d\n    auxprotect_chat: 300d\n";
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            assertEquals("200d", plugin.getAPConfig().getConfig().getString("AutoPurge.Table.auxprotect_main").orElse(null));
            assertEquals("300d", plugin.getAPConfig().getConfig().getString("AutoPurge.Table.auxprotect_chat").orElse(null));
            assertFalse(Files.readString(new File(plugin.getDataFolder(), "config.yml").toPath()).contains("\u0131"));
        }
    }
}
