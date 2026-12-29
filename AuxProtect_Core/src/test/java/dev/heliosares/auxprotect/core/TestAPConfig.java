package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.core.commands.APCommand;
import dev.heliosares.auxprotect.utils.TestPlugin;
import dev.heliosares.auxprotect.utils.yaml.YamlConfig;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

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

    /**
     * Records warnings; static because the config is loaded in the super constructor.
     */
    private static class WarningPlugin extends TestPlugin {
        static final List<String> WARNINGS = new CopyOnWriteArrayList<>();

        WarningPlugin(String config) throws Exception {
            super(null, null, null, null, null, null, config);
        }

        @Override
        public void warning(String msg) {
            WARNINGS.add(msg);
            super.warning(msg);
        }
    }

    @Before
    public void clearWarnings() {
        WarningPlugin.WARNINGS.clear();
    }

    @Test
    public void autoPurge_unreadablePeriodicity_warnsAndUsesThreeDays() throws Exception {
        try (TestPlugin plugin = new WarningPlugin("AutoPurge:\n  Enabled: true\n  default: 90d\n  periodicity: often\n")) {
            assertEquals(3 * 86_400_000L, plugin.getAPConfig().getAutoPurgePeriodicity());
            assertTrue(WarningPlugin.WARNINGS.toString(),
                    WarningPlugin.WARNINGS.contains("AutoPurge.periodicity 'often' is not a valid time; using 3d."));
        }
    }

    @Test
    public void autoPurge_unreadableInterval_warnsWithoutALanguageKey() throws Exception {
        Language.unloadForTests();
        try (TestPlugin plugin = new WarningPlugin("AutoPurge:\n  Enabled: true\n  default: 9x\n  periodicity: 3d\n")) {
            assertEquals(-1L, plugin.getAPConfig().getAutoPurgeDefaultInterval());
            List<String> lines = WarningPlugin.WARNINGS.stream().filter(w -> w.contains("9x")).toList();
            assertEquals(lines.toString(), 1, lines.size());
            assertFalse(lines.toString(), lines.get(0).toLowerCase(Locale.ROOT).contains("invalid"));
        }
    }

    private static void reload(TestPlugin plugin, TestPlugin.TestSender sender) {
        ap(plugin, sender, "reload");
    }

    private static void ap(TestPlugin plugin, TestPlugin.TestSender sender, String... args) {
        new APCommand<Object, IAuxProtect, TestPlugin.TestSender>(plugin, "auxprotect", "ap").onCommand(sender, "ap", args);
    }

    @Test
    public void reload_brokenConfig_tellsTheSenderAndKeepsTheSettings() throws Exception {
        try (TestPlugin plugin = new WarningPlugin("Actions:\n  pos:\n    Interval: 1234\n")) {
            WarningPlugin.WARNINGS.clear();
            Files.writeString(new File(plugin.getDataFolder(), "config.yml").toPath(),
                    "Actions:\n  pos:\n    Interval: 99\nMySQL:\n  password: 'hunter2' x\n");
            TestPlugin.TestSender sender = new TestPlugin.TestSender(false, UUID.randomUUID(), Set.of("auxprotect.admin", "auxprotect.command"));
            reload(plugin, sender);

            String said = String.join("\n", sender.getMessages());
            assertEquals(said, 1, sender.getMessages().size());
            assertTrue(said, said.contains("config.yml has a syntax error on line 5: "));
            assertFalse(said, said.contains("hunter2"));
            assertFalse(said, said.contains("disabled"));
            assertEquals(1, WarningPlugin.WARNINGS.size());
            assertFalse(WarningPlugin.WARNINGS.toString(), WarningPlugin.WARNINGS.toString().contains("hunter2"));
            assertEquals(1234L, plugin.getAPConfig().getPosInterval());
        }
    }

    private static TestPlugin.TestSender admin() {
        return new TestPlugin.TestSender(false, UUID.randomUUID(), Set.of("auxprotect.admin"));
    }

    @Test
    public void debug_editNotReloadedYet_staysInTheFile() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, "SkipRowCount: false\n")) {
            File file = new File(plugin.getDataFolder(), "config.yml");
            Files.writeString(file.toPath(), Files.readString(file.toPath()).replace("SkipRowCount: false", "SkipRowCount: true"));
            ap(plugin, admin(), "debug", "3");

            YamlConfig stored = new YamlConfig(file, null).load();
            assertEquals(true, stored.getBoolean("SkipRowCount").orElse(null));
            assertEquals(3, (int) stored.getInt("debug").orElse(-1));
            assertEquals(3, plugin.getAPConfig().getDebug());
            assertFalse("the edit is not applied before a reload", plugin.getAPConfig().isSkipRowCount());
        }
    }

    @Test
    public void debug_brokenFile_isLeftAloneAndReported() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, "")) {
            File file = new File(plugin.getDataFolder(), "config.yml");
            Files.writeString(file.toPath(), "a: 'hunter2' x\n");
            TestPlugin.TestSender sender = admin();
            ap(plugin, sender, "debug", "3");

            assertEquals("a: 'hunter2' x\n", Files.readString(file.toPath()));
            assertEquals(0, plugin.getAPConfig().getDebug());
            assertEquals(1, sender.getMessages().size());
            assertTrue(sender.getMessages().get(0), sender.getMessages().get(0).contains("syntax error on line 1"));
        }
    }

    @Test
    public void reload_changedLang_isUsed() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null, "lang: en-us\n") {
            @Override
            public String getCommandAlias() {
                return "ap";
            }

            @Override
            public InputStream getResource(String name) {
                return new ByteArrayInputStream("color: {p: '9', s: 'f', t: '7'}\n".getBytes(StandardCharsets.UTF_8));
            }
        }) {
            Language.load(plugin);
            assertEquals("en-us", Language.getLocale());
            Files.writeString(new File(plugin.getDataFolder(), "lang/xx-yy.yml").toPath(), "command:\n  purge:\n    vacuum: Changed\n");
            Files.writeString(new File(plugin.getDataFolder(), "config.yml").toPath(), "lang: xx-yy\n");
            reload(plugin, admin());
            assertEquals("xx-yy", Language.getLocale());
            assertEquals("Changed", Language.L.COMMAND__PURGE__VACUUM.translate());
        } finally {
            Language.unloadForTests();
        }
    }
}
