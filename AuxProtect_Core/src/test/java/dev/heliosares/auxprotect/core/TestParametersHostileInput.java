package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.exceptions.LookupException;
import dev.heliosares.auxprotect.exceptions.ParseException;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;

/**
 * Feeds hostile text through every lookup key; it may only ever reach the database as a bound value.
 */
public class TestParametersHostileInput {

    private static final String[] PAYLOADS = {
            "0)OR(1=1))OR(0=?)/*",
            "0)OR(EXISTS(SELECT/**/1/**/FROM/**/auxprotect_uids)))OR(0=?)/*",
            "')(OR\"1=1",
            "zzznomatch"
    };

    private static final String[] FORBIDDEN = {"1=1", "EXISTS", "zzznomatch", "\"1"};

    private static void seed(TestPlugin plugin) throws Exception {
        plugin.getSqlManager().getUserManager().getUID("$" + UUID.randomUUID(), true);
        plugin.getSqlManager().getUserManager().getUID("$" + UUID.randomUUID(), true);
        plugin.add(new DbEntry("#console", EntryAction.COMMAND, false, "/secretcommand", null));
        plugin.drain();
    }

    /**
     * Returns the rows found, or null when the input was refused while parsing.
     */
    private static List<DbEntry> run(TestPlugin plugin, String... args) throws Exception {
        Parameters parameters;
        try {
            parameters = Parameters.parse(null, args);
        } catch (ParseException | LookupException refused) {
            return null;
        }
        String[] sql = parameters.toSQL(plugin);
        for (String forbidden : FORBIDDEN) {
            assertFalse("user text in the statement: " + sql[0], sql[0].contains(forbidden));
        }
        try {
            return plugin.getSqlManager().getLookupManager().lookup(parameters);
        } catch (LookupException e) {
            fail("SQL error for " + String.join(" ", args) + " with statement " + sql[0]);
            return null;
        }
    }

    @Test
    public void combineUserTarget_onCommandTable() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            seed(plugin);
            for (String payload : PAYLOADS) {
                List<DbEntry> rows = run(plugin, "lookup", "a:command", "#combine_user_target", "target:" + payload);
                if (payload.equals(PAYLOADS[0]) && rows != null) {
                    assertEquals("the payload must match nothing", 0, rows.size());
                }
            }
        }
    }

    @Test
    public void combineUserTarget_onLookupTable() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            seed(plugin);
            for (String payload : PAYLOADS) {
                run(plugin, "lookup", "a:lookup", "#combine_user_target", "target:" + payload);
            }
        }
    }

    @Test
    public void target_onCommandTable() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            seed(plugin);
            for (String payload : PAYLOADS) {
                run(plugin, "lookup", "a:command", "target:" + payload);
            }
        }
    }

    @Test
    public void data_onMainTable() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            seed(plugin);
            for (String payload : PAYLOADS) {
                run(plugin, "lookup", "a:session", "data:" + payload);
            }
        }
    }

    @Test
    public void user() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            seed(plugin);
            for (String payload : PAYLOADS) {
                run(plugin, "lookup", "a:command", "u:" + payload);
            }
        }
    }

    @Test
    public void action() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            seed(plugin);
            for (String payload : PAYLOADS) {
                run(plugin, "lookup", "a:" + payload);
            }
        }
    }

    @Test
    public void world() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            seed(plugin);
            for (String payload : PAYLOADS) {
                run(plugin, "lookup", "a:command", "world:" + payload);
            }
        }
    }

    @Test
    public void flag() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            seed(plugin);
            for (String payload : PAYLOADS) {
                run(plugin, "lookup", "a:command", "#" + payload);
            }
        }
    }
}
