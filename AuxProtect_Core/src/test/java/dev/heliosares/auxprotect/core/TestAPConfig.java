package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Covers the Towny balance interval keys: the shipped townbalance/nationbalance names and the old ones.
 */
public class TestAPConfig {
    @Test
    public void balanceIntervals_shippedKeys_areRead() throws Exception {
        String config = "Actions:\n"
                + "  townbalance:\n"
                + "    Interval: 1234\n"
                + "  nationbalance:\n"
                + "    Interval: 4321\n";
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            assertEquals(1234L, plugin.getAPConfig().getTownBankInterval());
            assertEquals(4321L, plugin.getAPConfig().getNationBankInterval());
        }
    }

    @Test
    public void balanceIntervals_oldKeys_stillWork() throws Exception {
        String config = "Actions:\n"
                + "  townbank:\n"
                + "    Interval: 2345\n"
                + "  nationbank:\n"
                + "    Interval: 5432\n";
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            assertEquals(2345L, plugin.getAPConfig().getTownBankInterval());
            assertEquals(5432L, plugin.getAPConfig().getNationBankInterval());
        }
    }

    @Test
    public void balanceIntervals_shippedKeyWinsOverOldKey() throws Exception {
        String config = "Actions:\n"
                + "  townbalance:\n"
                + "    Interval: 1111\n"
                + "  townbank:\n"
                + "    Interval: 2222\n";
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            assertEquals(1111L, plugin.getAPConfig().getTownBankInterval());
        }
    }

    @Test
    public void balanceIntervals_missingKeys_defaultTo5000() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, "")) {
            assertEquals(5000L, plugin.getAPConfig().getTownBankInterval());
            assertEquals(5000L, plugin.getAPConfig().getNationBankInterval());
        }
    }

    @Test
    public void hiddenCommandArguments_missingKey_defaultsToTheAuthCommands() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, "Actions:\n  pos:\n    Interval: 1\n")) {
            assertTrue(plugin.getAPConfig().getHiddenCommandArguments().contains("login"));
            assertTrue(plugin.getAPConfig().getHiddenCommandArguments().contains("register"));
        }
    }

    @Test
    public void hiddenCommandArguments_configuredList_isUsedExactly() throws Exception {
        String config = "Actions:\n  command:\n    Hide-Arguments: [foo]\n";
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            assertEquals(java.util.List.of("foo"), plugin.getAPConfig().getHiddenCommandArguments());
        }
    }

    @Test
    public void autoPurge_enabledWithDefault90d() throws Exception {
        String config = "AutoPurge:\n  Enabled: true\n  default: 90d\n  periodicity: 3d\n";
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            assertTrue(plugin.getAPConfig().getAutoPurgePeriodicity() > 0);
            assertEquals(7_776_000_000L, plugin.getAPConfig().getAutoPurgeDefaultInterval());
            assertFalse(plugin.getAPConfig().isAutoPurgePerTable());
        }
    }

    @Test
    public void autoPurge_disabled() throws Exception {
        String config = "AutoPurge:\n  Enabled: false\n  default: 180d\n  periodicity: 3d\n";
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            assertEquals(0L, plugin.getAPConfig().getAutoPurgePeriodicity());
            assertEquals(15_552_000_000L, plugin.getAPConfig().getAutoPurgeDefaultInterval());
        }
    }

    @Test
    public void autoPurge_defaultOffWithNoTable_isNotPerTable() throws Exception {
        String config = "AutoPurge:\n  Enabled: true\n  default: off\n  periodicity: 3d\n";
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            assertEquals(-1L, plugin.getAPConfig().getAutoPurgeDefaultInterval());
            assertFalse(plugin.getAPConfig().isAutoPurgePerTable());
        }
    }

    @Test
    public void autoPurge_defaultOffWithOneTable_isPerTable() throws Exception {
        String config = "AutoPurge:\n  Enabled: true\n  default: off\n  periodicity: 3d\n  Table:\n    auxprotect_main: 60d\n";
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, config)) {
            assertEquals(-1L, plugin.getAPConfig().getAutoPurgeDefaultInterval());
            assertTrue(plugin.getAPConfig().isAutoPurgePerTable());
        }
    }
}
