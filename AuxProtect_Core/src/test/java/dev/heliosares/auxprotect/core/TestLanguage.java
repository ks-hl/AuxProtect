package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The three-level language lookup: server file, jar copy of the same language, jar English.
 */
public class TestLanguage {
    /**
     * Static: the plugin can log from its own constructor, before instance fields are set.
     */
    static final List<String> WARNINGS = new CopyOnWriteArrayList<>();

    private static final String COLORS = "color:\n  p: '9'\n  s: 'f'\n  t: '7'\n";
    private static final String VACUUM = "command.purge.vacuum";
    private static final String SKIP_MISSING = "Lang file pt-br has no 'command.purge.skipauto'; using English.";

    private TestPlugin plugin;
    private File dir;

    private static class WarningPlugin extends TestPlugin {
        WarningPlugin(File db) throws Exception {
            super(null, null, null, db, null, null);
        }

        @Override
        public String getCommandAlias() {
            return "ap";
        }

        @Override
        public void warning(String msg) {
            WARNINGS.add(msg);
            super.warning(msg);
        }
    }

    @Before
    public void setUp() throws Exception {
        Language.unloadForTests();
        dir = Files.createTempDirectory("auxprotect-lang-").toFile();
        plugin = new WarningPlugin(new File(dir, "db.sqlite"));
        WARNINGS.clear();
    }

    @After
    public void tearDown() throws Exception {
        Language.unloadForTests();
        if (plugin != null) plugin.close();
    }

    private static Supplier<InputStream> text(String text) {
        return () -> new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    private Supplier<InputStream> realEnglish() {
        return () -> getClass().getResourceAsStream("/lang/en-us.yml");
    }

    private File write(String name, String content) throws Exception {
        File file = new File(dir, name);
        Files.writeString(file.toPath(), content);
        return file;
    }

    private void load(File serverFile, String jarCopy) throws Exception {
        Language.load(plugin, serverFile, text(jarCopy), realEnglish());
    }

    private static long count(String line) {
        return WARNINGS.stream().filter(line::equals).count();
    }

    @Test
    public void translate_keyInServerFile_usesItWithoutWarning() throws Exception {
        String content = COLORS + "command:\n  purge:\n    vacuum: Server vacuum\n";
        load(write("pt-br.yml", content), content);
        assertEquals("Server vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
        assertTrue(WARNINGS.toString(), WARNINGS.stream().noneMatch(w -> w.contains("using English")));
    }

    @Test
    public void translate_keyOnlyInJarCopy_usesJarCopyAndFillsFile() throws Exception {
        File file = write("pt-br.yml", COLORS);
        load(file, COLORS + "command:\n  purge:\n    vacuum: Jar vacuum\n");
        assertEquals("Jar vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
        assertTrue(Files.readString(file.toPath()).contains("Jar vacuum"));
        assertEquals(WARNINGS.toString(), 1, count("Lang file does not contain " + VACUUM));
    }

    @Test
    public void translate_keyMissingEverywhereButEnglish_usesEnglishWarnsOnceAndLeavesFile() throws Exception {
        File file = write("pt-br.yml", COLORS);
        load(file, COLORS);
        String a = Language.L.COMMAND__PURGE__SKIPAUTO.translate("5m");
        Language.L.COMMAND__PURGE__SKIPAUTO.translate("6m");
        Language.L.COMMAND__PURGE__SKIPAUTO.translate("7m");
        assertTrue(a, a.contains("Skipping auto-purge") && a.contains("5m") && !a.contains("<time>"));
        String disk = Files.readString(file.toPath());
        assertFalse(disk, disk.contains("Skipping auto-purge") || disk.contains("skipauto"));
        assertEquals(WARNINGS.toString(), 1, count(SKIP_MISSING));
    }

    @Test
    public void translateSubcategory_subKeyMissing_usesEnglish() throws Exception {
        load(write("pt-br.yml", COLORS + "actions:\n  other: x\n"), COLORS);
        String result = Language.L.ACTIONS.translateSubcategory("crateopen");
        assertTrue(result, result.contains("opened crate"));
    }

    @Test
    public void translateSubcategoryList_missing_usesEnglishList() throws Exception {
        load(write("pt-br.yml", COLORS), COLORS);
        List<String> list = Language.L.COMMAND__HELP.translateSubcategoryList("help");
        assertTrue(String.valueOf(list), list != null && !list.isEmpty());
        assertTrue(list.get(0), list.get(0).contains("Perform a lookup"));
        assertEquals(WARNINGS.toString(), 1, WARNINGS.stream().filter(w -> w.contains("command.help.help")).count());
    }

    @Test
    public void translateSubcategory_missingEverywhere_returnsLangMarker() throws Exception {
        load(write("pt-br.yml", COLORS), COLORS);
        String result = Language.L.ACTIONS.translateSubcategory("zzznotakey");
        assertTrue(result, result.startsWith("[lang:actions.zzznotakey"));
    }

    @Test
    public void reload_clearsWarnedKeys_soWarningIsIssuedAgain() throws Exception {
        load(write("pt-br.yml", COLORS), COLORS);
        Language.L.COMMAND__PURGE__SKIPAUTO.translate("1m");
        Language.L.COMMAND__PURGE__SKIPAUTO.translate("1m");
        assertEquals(1, count(SKIP_MISSING));
        Language.reload();
        Language.L.COMMAND__PURGE__SKIPAUTO.translate("1m");
        assertEquals(2, count(SKIP_MISSING));
    }

    @Test
    public void translate_englishLocaleFullyLoaded_noEnglishWarning() throws Exception {
        File file = new File(dir, "en-us.yml");
        Language.load(plugin, file, realEnglish(), realEnglish());
        String result = Language.L.COMMAND__PURGE__SKIPAUTO.translate("5m");
        assertTrue(result, result.contains("Skipping auto-purge"));
        assertTrue(WARNINGS.toString(), WARNINGS.stream().noneMatch(w -> w.contains("using English")));
    }

    @Test
    public void load_fileWithoutJarCopy_usesFileAndEnglishFillsGaps() throws Exception {
        File file = write("xx-yy.yml", COLORS + "command:\n  purge:\n    vacuum: Own vacuum\n");
        byte[] before = Files.readAllBytes(file.toPath());
        Language.load(plugin, file, () -> null, realEnglish());
        assertEquals("Own vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
        String english = Language.L.COMMAND__PURGE__SKIPAUTO.translate("5m");
        assertTrue(english, english.contains("Skipping auto-purge"));
        assertEquals("xx-yy", Language.getLocale());
        assertEquals(1, count("Lang file xx-yy has no 'command.purge.skipauto'; using English."));
        assertTrue("file unchanged", java.util.Arrays.equals(before, Files.readAllBytes(file.toPath())));
    }

    @Test
    public void load_noFileAndNoJarCopy_warnsOnceAndRunsInEnglish() throws Exception {
        File file = new File(dir, "xx-yy.yml");
        Language.load(plugin, file, () -> null, realEnglish());
        assertEquals(WARNINGS.toString(), 1, count("Language file lang/xx-yy.yml not found. Using English."));
        String english = Language.L.COMMAND__PURGE__SKIPAUTO.translate("5m");
        assertTrue(english, english.contains("Skipping auto-purge"));
        assertFalse("nothing written to disk", file.exists());
    }

    @Test
    public void load_fileAbsentWithJarCopy_copiesJarCopyOut() throws Exception {
        File file = new File(dir, "pt-br.yml");
        String jar = COLORS + "command:\n  purge:\n    vacuum: Jar vacuum\n";
        load(file, jar);
        assertTrue(file.exists());
        assertTrue(Files.readString(file.toPath()).contains("Jar vacuum"));
        assertEquals("Jar vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
    }

    @Test
    public void outdatedFileIsCopiedToOldBeforeItIsReplaced() throws Exception {
        String original = COLORS + "version: 1\ncommand:\n  purge:\n    vacuum: My custom vacuum\n";
        File file = write("pt-br.yml", original);
        load(file, COLORS + "version: 2\ncommand:\n  purge:\n    vacuum: Jar vacuum\n");
        File backup = new File(new File(dir, "old"), "pt-br.1.yml");
        assertTrue("backup exists", backup.exists());
        assertEquals(original, Files.readString(backup.toPath()));
        assertTrue(Files.readString(file.toPath()), Files.readString(file.toPath()).contains("version: 2"));
    }
}
