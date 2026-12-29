package dev.heliosares.auxprotect.core.commands;

import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.core.APPlayer;
import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.core.PlatformType;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.Results;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Snowflake;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class TestLookupResults {

    private static Results emptyResults() {
        return new Results(null, new ArrayList<>(), null, null);
    }

    @Test
    public void forgetResults_afterPut_getResultsForIsNull() {
        UUID uuid = UUID.randomUUID();
        Results results = emptyResults();
        LookupCommand.putResults(uuid, results);
        assertSame(results, LookupCommand.getResultsFor(uuid));
        LookupCommand.forgetResults(uuid);
        assertNull(LookupCommand.getResultsFor(uuid));
    }

    @Test
    public void forgetResults_onlyRemovesThatPlayer() {
        UUID leaving = UUID.randomUUID();
        UUID staying = UUID.randomUUID();
        LookupCommand.putResults(leaving, emptyResults());
        LookupCommand.putResults(staying, emptyResults());
        LookupCommand.forgetResults(leaving);
        assertNotNull(LookupCommand.getResultsFor(staying));
        LookupCommand.forgetResults(staying);
    }

    @Test
    public void forgetResults_nullOrUnknownUuid_doesNotThrow() {
        LookupCommand.forgetResults(null);
        LookupCommand.forgetResults(UUID.randomUUID());
    }

    @Test
    public void putResults_nullUuidOrResults_isIgnored() {
        LookupCommand.putResults(null, emptyResults());
        LookupCommand.putResults(UUID.randomUUID(), null);
        assertNull(LookupCommand.getResultsFor(null));
    }

    private static final class Row extends DbEntry {
        Row(EntryAction action, String world, int x) {
            super(Snowflake.getNextSnowflake(), 0, action, false, world, x, 2, 3, 0, 0, "#target", 0, "", SQLManager.getInstance());
            this.userLabel = "#user";
        }
    }

    private static void lookup(TestPlugin plugin, TestPlugin.TestSender console, String... args) throws Exception {
        new LookupCommand<Object, IAuxProtect, TestPlugin.TestSender>(plugin).onCommand(console, "ap", args);
    }

    private static void assertGroupOpens(PlatformType platform, EntryAction action, String world) throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null) {
            @Override
            @SuppressWarnings("rawtypes")
            public APPlayer<?> getAPPlayer(SenderAdapter sender) {
                return null; // as for the console
            }

            @Override
            public PlatformType getPlatform() {
                return platform;
            }

            @Override
            public boolean doesWorldExist(String name) {
                return name.equals(world);
            }
        }) {
            plugin.pauseQueue();
            // Two rows close together, and with a world a third far away from them.
            plugin.add(new Row(action, world, 0));
            plugin.add(new Row(action, world, 1));
            if (world != null) plugin.add(new Row(action, world, 500));
            plugin.drainForShutdown();

            TestPlugin.TestSender console = new TestPlugin.TestSender(true, UUID.randomUUID(), Set.of("auxprotect.*"));
            lookup(plugin, console, "lookup", "a:" + action.toString().toLowerCase(Locale.ROOT), "g:5", "#hide_coords");
            List<String> links = plugin.getSentMessages().stream().map(TestPlugin.SentMessage::clickValue)
                    .filter(value -> value != null && value.matches(".* lookup -?\\d+g")).toList();
            assertEquals(plugin.getSentMessages().toString() + console.getMessages(), world == null ? 1 : 2, links.size());
            for (String link : links) {
                String hash = link.substring(link.lastIndexOf(' ') + 1);
                lookup(plugin, console, "lookup", hash);
            }
            assertTrue(console.getMessages().toString(), console.getMessages().stream().noneMatch(m -> m.contains(Language.L.ERROR.translate())
                    || m.contains(Language.L.INVALID_PARAMETER.translate())));
            assertEquals("every row is shown once when the groups are opened", world == null ? 2 : 3,
                    plugin.getSentMessages().stream().filter(m -> m.text().contains("#target")).count());
            plugin.drainForShutdown();
        }
    }

    @Test
    public void group_consoleWithWorld_rendersAndOpens() throws Exception {
        assertGroupOpens(PlatformType.SPIGOT, EntryAction.LEASH, "first");
    }

    @Test
    public void group_consoleWithoutWorld_rendersAndOpens() throws Exception {
        assertGroupOpens(PlatformType.VELOCITY, EntryAction.SESSION, null);
    }

    @Test
    public void lookup_pageWithNothingAfterTheColon_isAnInvalidParameter() throws Exception {
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            TestPlugin.TestSender console = new TestPlugin.TestSender(true, UUID.randomUUID(), Set.of("auxprotect.*"));
            lookup(plugin, console, "lookup", "3:");
            lookup(plugin, console, "lookup", "2:10");
            assertEquals(2, console.getMessages().size());
            assertTrue(console.getMessages().get(0), console.getMessages().get(0).contains(Language.L.INVALID_PARAMETER.translate("3:")));
        }
    }
}
