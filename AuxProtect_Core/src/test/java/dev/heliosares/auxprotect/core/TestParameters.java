package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.utils.TestPlugin;
import dev.heliosares.auxprotect.database.Table;
import org.junit.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Covers Parameters.parse for API callers (null sender) and the SQL it builds. */
public class TestParameters {

    @Test
    public void parse_nullSenderWithDbParameter_doesNotThrow() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            assertNotNull(Parameters.parse(null, new String[]{"lookup", "db:auxprotect_main"}));
        }
    }

    @Test
    public void parse_nullSenderWithGroupParameter_doesNotThrow() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            assertNotNull(Parameters.parse(null, new String[]{"lookup", "group:5"}));
        }
    }

    @Test
    public void toSQL_targetAndDataWithHyphen_bindHyphenAsSingleCharacterWildcard() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            Parameters parameters = new Parameters(Table.AUXPROTECT_LOOKUPS);
            parameters.target("say hy-phen*");
            parameters.data("a-b*");
            String[] sql = parameters.toSQL(plugin);
            assertTrue("target value must be bound: " + Arrays.toString(sql),
                    Arrays.asList(sql).subList(1, sql.length).contains("say hy_phen%"));
            assertTrue("data value must be bound: " + Arrays.toString(sql),
                    Arrays.asList(sql).subList(1, sql.length).contains("a_b%"));
        }
    }

    @Test
    public void likePattern_withUnderscoreForHyphen_matchesHyphenAndSpace() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:");
             Statement st = c.createStatement()) {
            for (String value : new String[]{"say hy-phen x", "say hy phen x"}) {
                try (ResultSet rs = st.executeQuery("SELECT '" + value + "' LIKE 'say hy_phen%'")) {
                    assertTrue(rs.next());
                    assertEquals(value, 1, rs.getInt(1));
                }
            }
        }
    }

    @Test
    public void toSQL_negatedUserOnTransactions_excludesRowsWhereEitherPartyMatches() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            UUID uuid = UUID.randomUUID();
            plugin.getSqlManager().getUserManager().getUID("$" + uuid, true);
            Parameters parameters = new Parameters(Table.AUXPROTECT_TRANSACTIONS);
            parameters.user(uuid, true);
            String sql = parameters.toSQL(plugin)[0];
            assertTrue("both parties must sit inside one negated parenthesis: " + sql,
                    sql.contains("NOT (uid IN (") && sql.contains(") OR target_id2 IN ("));
            assertTrue(sql.indexOf("NOT (uid IN (") < sql.indexOf("OR target_id2 IN ("));
        }
    }
}
