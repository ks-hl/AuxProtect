package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.adapters.message.ClickEvent;
import dev.heliosares.auxprotect.adapters.message.ColorTranslator;
import dev.heliosares.auxprotect.core.commands.DismissUpdateCommand;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.SQLUserManager;
import dev.heliosares.auxprotect.exceptions.NotPlayerException;
import dev.heliosares.auxprotect.exceptions.SyntaxException;
import dev.heliosares.auxprotect.utils.TestPlugin;
import dev.heliosares.auxprotect.utils.UpdateChecker;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * An admin who dismissed one update version is not told about it again; other versions and the console still are.
 */
public class TestUpdateNotice {
    private static final UpdateChecker.Update UPDATE_21 = new UpdateChecker.Update("2.1", "https://example.invalid/2.1");

    private PrefixPlugin plugin;

    private static final class PrefixPlugin extends TestPlugin {
        private RuntimeException databaseFailure;
        private final List<Throwable> printed = new ArrayList<>();

        PrefixPlugin(File db) throws Exception {
            super(null, null, null, db, null, null);
        }

        @Override
        public String getCommandPrefix() {
            return "auxprotect";
        }

        @Override
        public String getCommandAlias() {
            return "ap";
        }

        /**
         * Runs inline, so the command's database write has finished when onCommand returns.
         */
        @Override
        public void runAsync(Runnable run) {
            run.run();
        }

        @Override
        public SQLManager getSqlManager() {
            if (databaseFailure != null) throw databaseFailure;
            return super.getSqlManager();
        }

        @Override
        public void print(Throwable t) {
            // Null while the superclass constructor runs.
            if (printed != null) printed.add(t);
            super.print(t);
        }
    }

    @Before
    public void setUp() throws Exception {
        Language.unloadForTests();
        File dir = Files.createTempDirectory("auxprotect-update-").toFile();
        plugin = new PrefixPlugin(new File(dir, "db.sqlite"));
        File langFile = new File(dir, "en-us.yml");
        Files.writeString(langFile.toPath(), "color:\n  p: '9'\n  s: 'f'\n  t: '7'\n");
        Language.load(plugin, langFile, () -> getClass().getResourceAsStream("/lang/en-us.yml"),
                () -> getClass().getResourceAsStream("/lang/en-us.yml"));
    }

    @After
    public void tearDown() throws Exception {
        Language.unloadForTests();
        if (plugin != null) plugin.close();
    }

    private SQLUserManager users() {
        return plugin.getSqlManager().getUserManager();
    }

    @Test
    public void isDismissed_unknownPlayer_falseAndCreatesNoUid() throws Exception {
        UUID uuid = UUID.randomUUID();
        assertFalse(UpdateNotice.isDismissed(plugin, uuid, "2.1"));
        assertTrue("the lookup must not insert a uid", users().getUID("$" + uuid, false) <= 0);
    }

    @Test
    public void isDismissed_nothingDismissed_false() throws Exception {
        UUID uuid = UUID.randomUUID();
        users().getUID("$" + uuid, true);
        assertFalse(UpdateNotice.isDismissed(plugin, uuid, "2.1"));
    }

    @Test
    public void isDismissed_sameVersionDismissed_true() throws Exception {
        UUID uuid = UUID.randomUUID();
        int uid = users().getUID("$" + uuid, true);
        users().setSetting(uid, SQLUserManager.SETTING_UPDATE_DISMISSED, "2.1");
        assertTrue(UpdateNotice.isDismissed(plugin, uuid, "2.1"));
    }

    @Test
    public void isDismissed_otherVersionDismissed_false() throws Exception {
        UUID uuid = UUID.randomUUID();
        int uid = users().getUID("$" + uuid, true);
        users().setSetting(uid, SQLUserManager.SETTING_UPDATE_DISMISSED, "2.1");
        assertFalse(UpdateNotice.isDismissed(plugin, uuid, "2.2"));
    }

    @Test
    public void isDismissed_otherAdminDismissed_false() throws Exception {
        UUID dismissed = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        users().setSetting(users().getUID("$" + dismissed, true), SQLUserManager.SETTING_UPDATE_DISMISSED, "2.1");
        users().getUID("$" + other, true);
        assertFalse("dismissal is per admin", UpdateNotice.isDismissed(plugin, other, "2.1"));
    }

    @Test
    public void send_console_sendsThePlainUpdateTextOnly() {
        TestPlugin.TestSender console = new TestPlugin.TestSender(true, null, Set.of());
        TestPlugin.TestSender reference = new TestPlugin.TestSender(true, null, Set.of());
        reference.sendLang(Language.L.UPDATE, "2.0", "2.1", UPDATE_21.url());

        UpdateNotice.send(plugin, console, "2.0", UPDATE_21);

        assertEquals(reference.getMessages(), console.getMessages());
        assertTrue(console.getMessages().get(0).contains("New Version: 2.1"));
        assertTrue("no component message for the console", plugin.getSentMessages().isEmpty());
    }

    @Test
    public void send_player_sendsNoticeWithDismissButton() {
        TestPlugin.TestSender player = new TestPlugin.TestSender(false, UUID.randomUUID(), Set.of("auxprotect.admin"));

        UpdateNotice.send(plugin, player, "2.0", UPDATE_21);

        assertTrue("sent as components, not raw text", player.getMessages().isEmpty());
        List<TestPlugin.SentMessage> sent = plugin.getSentMessages();
        assertEquals(1, sent.size());
        String text = ColorTranslator.stripColor(sent.get(0).text());
        assertTrue(text, text.contains("New Version: 2.1"));
        assertTrue(text, text.endsWith("\n[Dismiss]"));
        assertEquals(ClickEvent.Action.RUN_COMMAND, sent.get(0).clickAction());
        assertEquals("/auxprotect dismissupdate 2.1", sent.get(0).clickValue());
    }

    @Test
    public void dismissCommand_player_storesVersionAndConfirms() throws Exception {
        UUID uuid = UUID.randomUUID();
        TestPlugin.TestSender player = new TestPlugin.TestSender(false, uuid, Set.of("auxprotect.admin"));

        new DismissUpdateCommand<Object, dev.heliosares.auxprotect.core.IAuxProtect, TestPlugin.TestSender>(plugin)
                .onCommand(player, "ap", new String[]{"dismissupdate", "9.9"});

        assertEquals(List.of("You won't be told about 9.9 again. A newer version will still be announced."),
                player.getMessages().stream().map(ColorTranslator::stripColor).toList());
        assertTrue(UpdateNotice.isDismissed(plugin, uuid, "9.9"));
        assertFalse(UpdateNotice.isDismissed(plugin, uuid, "10.0"));
    }

    @Test
    public void dismissCommand_newerVersion_replacesTheDismissedOne() throws Exception {
        UUID uuid = UUID.randomUUID();
        TestPlugin.TestSender player = new TestPlugin.TestSender(false, uuid, Set.of("auxprotect.admin"));
        DismissUpdateCommand<Object, dev.heliosares.auxprotect.core.IAuxProtect, TestPlugin.TestSender> command = new DismissUpdateCommand<>(plugin);

        command.onCommand(player, "ap", new String[]{"dismissupdate", "2.1"});
        command.onCommand(player, "ap", new String[]{"dismissupdate", "2.2-pre.1"});

        assertTrue(UpdateNotice.isDismissed(plugin, uuid, "2.2-pre.1"));
        assertFalse(UpdateNotice.isDismissed(plugin, uuid, "2.1"));
    }

    @Test
    public void dismissCommand_databaseNotInitialized_repliesErrorAndPrints() throws Exception {
        TestPlugin.TestSender player = new TestPlugin.TestSender(false, UUID.randomUUID(), Set.of("auxprotect.admin"));
        IllegalStateException failure = new IllegalStateException("database not initialized");
        plugin.databaseFailure = failure;
        try {
            new DismissUpdateCommand<Object, dev.heliosares.auxprotect.core.IAuxProtect, TestPlugin.TestSender>(plugin)
                    .onCommand(player, "ap", new String[]{"dismissupdate", "9.9"});
        } finally {
            plugin.databaseFailure = null;
        }

        assertEquals(List.of("An error occurred"), player.getMessages().stream().map(ColorTranslator::stripColor).toList());
        assertEquals(List.of(failure), plugin.printed);
    }

    @Test
    public void dismissCommand_isNotAsync_soConsoleRepliesBeforeRconCloses() {
        assertFalse(new DismissUpdateCommand<Object, dev.heliosares.auxprotect.core.IAuxProtect, TestPlugin.TestSender>(plugin).isAsync());
    }

    @Test
    public void dismissCommand_console_throwsNotPlayer() {
        TestPlugin.TestSender console = new TestPlugin.TestSender(true, null, Set.of("auxprotect.admin"));
        DismissUpdateCommand<Object, dev.heliosares.auxprotect.core.IAuxProtect, TestPlugin.TestSender> command = new DismissUpdateCommand<>(plugin);
        assertThrows(NotPlayerException.class, () -> command.onCommand(console, "ap", new String[]{"dismissupdate", "9.9"}));
    }

    @Test
    public void dismissCommand_badArguments_throwSyntaxAndStoreNothing() throws Exception {
        UUID uuid = UUID.randomUUID();
        TestPlugin.TestSender player = new TestPlugin.TestSender(false, uuid, Set.of("auxprotect.admin"));
        DismissUpdateCommand<Object, dev.heliosares.auxprotect.core.IAuxProtect, TestPlugin.TestSender> command = new DismissUpdateCommand<>(plugin);

        for (String[] args : List.of(new String[]{"dismissupdate"}, new String[]{"dismissupdate", "1", "2"},
                new String[]{"dismissupdate", "9.9;drop"}, new String[]{"dismissupdate", "x y"},
                new String[]{"dismissupdate", ""}, new String[]{"dismissupdate", "1".repeat(65)})) {
            assertThrows(String.join(" ", args), SyntaxException.class, () -> command.onCommand(player, "ap", args));
        }
        assertTrue("a refused command stores nothing", users().getUID("$" + uuid, false) <= 0);
        assertTrue(player.getMessages().isEmpty());
        command.onCommand(player, "ap", new String[]{"dismissupdate", "1".repeat(64)});
        assertTrue("a 64-character version is accepted", UpdateNotice.isDismissed(plugin, uuid, "1".repeat(64)));
    }
}
