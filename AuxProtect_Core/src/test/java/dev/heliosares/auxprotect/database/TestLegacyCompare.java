package dev.heliosares.auxprotect.database;

import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TestLegacyCompare {
    private static final String[] NAMES = {"v6", "v12", "v13", "v14"};

    private static Connection open(File f) throws Exception {
        return DriverManager.getConnection("jdbc:sqlite:" + f.getAbsolutePath());
    }

    private static List<String> compare(String name, int extra, boolean deleteSpam) throws Exception {
        File a = LegacyFixtures.sqlite(name + "-twohop", MigrationFixtures.newDirectory());
        File b = LegacyFixtures.sqlite(name + "-twohop", MigrationFixtures.newDirectory());
        try (Connection ca = open(a); Connection cb = open(b)) {
            if (deleteSpam) {
                try (Statement st = ca.createStatement()) {
                    st.execute("DELETE FROM auxprotect_spam");
                }
            }
            return LegacyCompare.differences(ca, cb, "", 0, extra);
        }
    }

    @Test
    public void differences_twoHopAgainstItself_isEmpty() throws Exception {
        for (String n : NAMES) assertEquals(n, List.of(), compare(n, 1, false));
    }

    @Test
    public void differences_wrongExtraTransactionCount_reportsDifference() throws Exception {
        for (String n : NAMES) assertFalse(n, compare(n, 0, false).isEmpty());
    }

    @Test
    public void differences_spamRowsDeleted_namesSpam() throws Exception {
        for (String n : NAMES) {
            List<String> d = compare(n, 1, true);
            assertTrue(n + " " + d, d.stream().anyMatch(s -> s.contains("spam")));
        }
    }

    @Test
    public void mysql_v6_hasFiftyThreeStatements() throws Exception {
        List<String> lines = LegacyFixtures.mysql("v6");
        assertEquals(53, lines.size());
        for (String l : lines) assertTrue(l, l.startsWith("CREATE TABLE") || l.startsWith("INSERT INTO"));
    }

    @Test
    public void oldLayouts_storedVersion_matchesFixtureName() throws Exception {
        int[] versions = {6, 12, 13, 14};
        for (int i = 0; i < NAMES.length; i++) {
            File f = LegacyFixtures.sqlite(NAMES[i], MigrationFixtures.newDirectory());
            try (Connection c = open(f); Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT version FROM auxprotect_version ORDER BY time DESC LIMIT 1")) {
                assertTrue(rs.next());
                assertEquals(NAMES[i], versions[i], rs.getInt(1));
            }
        }
    }
}
