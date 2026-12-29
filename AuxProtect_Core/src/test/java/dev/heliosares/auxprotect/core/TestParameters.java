package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.Snowflake;
import dev.heliosares.auxprotect.database.Table;
import dev.heliosares.auxprotect.exceptions.ParseException;
import dev.heliosares.auxprotect.utils.TestPlugin;
import dev.kshl.kshlib.function.ConnectionConsumer;
import org.junit.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Covers Parameters.parse for API callers (null sender) and the SQL it builds.
 */
public class TestParameters {

    @Test
    public void userInOtherCapitals_findsTheStoredPlayer() throws Exception {
        java.io.File file = new java.io.File(dev.heliosares.auxprotect.database.MigrationFixtures.newDirectory(), "params-case.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            UUID a = UUID.randomUUID();
            plugin.getSqlManager().getUserManager().updateUsernameAndIP(a, "Tester", "1.2.3.4");
            plugin.drain();
            int expected = plugin.getSqlManager().getUserManager().getUID("$" + a, false);
            assertTrue(expected > 0);
            assertTrue(Parameters.parse(null, new String[]{"lookup", "u:tester"}).getUIDs().contains(expected));
        }
    }

    @Test
    public void unknownUser_isStillNotFound() throws Exception {
        java.io.File file = new java.io.File(dev.heliosares.auxprotect.database.MigrationFixtures.newDirectory(), "params-unknown.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            plugin.getSqlManager().getUserManager().updateUsernameAndIP(UUID.randomUUID(), "Tester", "1.2.3.4");
            plugin.drain();
            try {
                Parameters.parse(null, new String[]{"lookup", "u:Nobody"});
                org.junit.Assert.fail("expected LookupException");
            } catch (dev.heliosares.auxprotect.exceptions.LookupException expected) {
                // not found, as before
            }
        }
    }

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

    @Test
    public void parse_combineOnCommandTable_leavesTypedTargetsAndAddsNoUser() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            plugin.getSqlManager().getUserManager().getUID("Tester", true);
            Parameters parameters = Parameters.parse(null,
                    new String[]{"lookup", "a:command", "#combine_user_target", "target:Tester,zzzunknown"});
            assertTrue(parameters.getUIDs().isEmpty());
            assertEquals(Set.of("Tester", "zzzunknown"), parameters.getTargets());
        }
    }

    @Test
    public void parse_combineWithUserOnCommandTable_addsNoTarget() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            String user = "$" + UUID.randomUUID();
            int uid = plugin.getSqlManager().getUserManager().getUID(user, true);
            Parameters parameters = Parameters.parse(null,
                    new String[]{"lookup", "a:command", "u:" + user, "#combine_user_target"});
            assertEquals(Set.of(uid), parameters.getUIDs());
            assertTrue(parameters.getTargets().isEmpty());
        }
    }

    @Test
    public void parse_combineOnLookupTable_addsNothing() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            String user = "$" + UUID.randomUUID();
            int uid = plugin.getSqlManager().getUserManager().getUID(user, true);
            Parameters parameters = Parameters.parse(null,
                    new String[]{"lookup", "a:lookup", "u:" + user, "#combine_user_target"});
            assertEquals(Set.of(uid), parameters.getUIDs());
            assertTrue(parameters.getTargets().isEmpty());
        }
    }

    @Test
    public void parse_combineOnIdTargetTable_putsBothIdsOnBothSides() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            String user = "$" + UUID.randomUUID();
            String target = "$" + UUID.randomUUID();
            int userId = plugin.getSqlManager().getUserManager().getUID(user, true);
            int targetId = plugin.getSqlManager().getUserManager().getUID(target, true);
            Parameters parameters = Parameters.parse(null,
                    new String[]{"lookup", "a:session", "u:" + user, "target:" + target, "#combine_user_target"});
            assertEquals(Set.of(userId, targetId), parameters.getUIDs());
            assertEquals(Set.of(Integer.toString(userId), Integer.toString(targetId)), parameters.getTargets());
        }
    }

    /**
     * A plugin with two loaded worlds, "first" and "empty".
     */
    private static TestPlugin worldPlugin() throws Exception {
        return new TestPlugin(null, null, null, null, null, null) {
            @Override
            public boolean doesWorldExist(String world) {
                return "first".equals(world) || "empty".equals(world);
            }
        };
    }

    private static void logRow(TestPlugin plugin, String world) {
        plugin.pauseQueue();
        plugin.add(new WorldEntry(world));
        plugin.drainForShutdown();
    }

    private static final class WorldEntry extends DbEntry {
        WorldEntry(String world) {
            super(Snowflake.getNextSnowflake(), 0, EntryAction.LEASH, false, world, 1, 2, 3, 0, 0, "#target", 0, "",
                    dev.heliosares.auxprotect.database.SQLManager.getInstance());
            this.userLabel = "#user";
        }
    }

    private static int worldRows(TestPlugin plugin) throws Exception {
        return plugin.getSqlManager().count(Table.AUXPROTECT_WORLDS);
    }

    @Test
    public void parse_firstWorldWithIdZero_isAcceptedAndFindsItsRow() throws Exception {
        try (TestPlugin plugin = worldPlugin()) {
            logRow(plugin, "first");
            assertEquals(0, plugin.getSqlManager().getWID("first"));
            Parameters parameters = Parameters.parse(null, new String[]{"lookup", "w:first"});
            assertEquals(Set.of(0), parameters.getWorld());
            assertEquals(1, plugin.getSqlManager().getLookupManager().lookup(parameters).size());
        }
    }

    @Test
    public void parse_loadedWorldWithoutRows_insertsNothingAndFindsNothing() throws Exception {
        try (TestPlugin plugin = worldPlugin()) {
            logRow(plugin, "first");
            Parameters parameters = Parameters.parse(null, new String[]{"lookup", "w:empty"});
            assertEquals("a lookup must not store the world", 1, worldRows(plugin));
            assertEquals(-1, plugin.getSqlManager().getWID("empty"));
            assertEquals(0, plugin.getSqlManager().getLookupManager().lookup(parameters).size());
        }
    }

    @Test
    public void parse_unknownWorld_isRefused() throws Exception {
        try (TestPlugin plugin = worldPlugin()) {
            org.junit.Assert.assertThrows(dev.heliosares.auxprotect.exceptions.ParseException.class,
                    () -> Parameters.parse(null, new String[]{"lookup", "w:nowhere"}));
            assertEquals(0, worldRows(plugin));
        }
    }

    @Test
    public void parse_worldWithoutRowsWhileTheWriterHoldsTheConnection_returnsAtOnce() throws Exception {
        try (TestPlugin plugin = worldPlugin()) {
            plugin.pauseQueue();
            CountDownLatch held = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            CompletableFuture<Void> writer = CompletableFuture.runAsync(() -> {
                try {
                    plugin.getSqlManager().execute((ConnectionConsumer) connection -> {
                        held.countDown();
                        try {
                            release.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }, 3000L);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            assertTrue(held.await(5, TimeUnit.SECONDS));
            try {
                Parameters parameters = CompletableFuture.supplyAsync(() -> {
                    try {
                        return Parameters.parse(null, new String[]{"lookup", "w:empty"});
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }).get(5, TimeUnit.SECONDS);
                assertEquals(1, parameters.getWorld().size());
            } finally {
                release.countDown();
                writer.get(5, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    public void parse_colonsInValues_areKept() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            assertEquals(Set.of("/minecraft:give*"),
                    Parameters.parse(null, new String[]{"lookup", "a:command", "target:/minecraft:give*"}).getTargets());
            assertEquals(Set.of("a:b::c"),
                    Parameters.parse(null, new String[]{"lookup", "a:leash", "data:a:b::c"}).getDatas());
        }
    }

    @Test
    public void parse_wordsItDoesNotKnow_areRefusedByName() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            for (String word : new String[]{"word", ":value", "user:", "target:", "data:", ":", "#nosuchflag", "#", "foo:bar", "time:1:2", "t:"}) {
                ParseException e = assertThrows(word, ParseException.class,
                        () -> Parameters.parse(null, new String[]{"lookup", "a:command", word}));
                assertEquals(word, Language.L.INVALID_PARAMETER, e.getLang());
            }
        }
    }

    @Test
    public void parse_twoSpacesInARow_areIgnored() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            assertEquals(Set.of("/a"), Parameters.parse(null, new String[]{"lookup", "", "a:command", "", "target:/a"}).getTargets());
        }
    }

    @Test
    public void parse_repeatedTarget_lastOneWins() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            assertEquals(Set.of("/b"),
                    Parameters.parse(null, new String[]{"lookup", "a:command", "target:/a", "target:/b"}).getTargets());
        }
    }

    @Test
    public void clone_keepsTheSearchedTime() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            Parameters parameters = Parameters.parse(null, new String[]{"lookup", "t:1000e-2000e"});
            assertEquals(1000, parameters.clone().getAfter());
            assertEquals(2000, parameters.clone().getBefore());
        }
    }
}
