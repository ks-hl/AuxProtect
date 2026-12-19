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
    static final List<String> INFOS = new CopyOnWriteArrayList<>();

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
        public void info(String msg) {
            INFOS.add(msg);
            super.info(msg);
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
        INFOS.clear();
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
    public void shopOld_withEnglishLoaded_readsBoughtAndSold() throws Exception {
        File file = write("en-us.yml", COLORS);
        Language.load(plugin, file, realEnglish(), realEnglish());
        assertEquals("bought", dev.heliosares.auxprotect.database.EntryAction.SHOP_OLD.getText(true));
        assertEquals("sold", dev.heliosares.auxprotect.database.EntryAction.SHOP_OLD.getText(false));
    }

    @Test
    public void translate_keyInServerFile_usesItWithoutWarning() throws Exception {
        String content = COLORS + "command:\n  purge:\n    vacuum: Server vacuum\n";
        load(write("pt-br.yml", content), content);
        assertEquals("Server vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
        assertTrue(WARNINGS.toString(), WARNINGS.stream().noneMatch(w -> w.contains("using English")));
    }

    @Test
    public void translate_keyOnlyInJarCopy_usesJarCopyAndLeavesFile() throws Exception {
        File file = write("pt-br.yml", COLORS);
        load(file, COLORS + "command:\n  purge:\n    vacuum: Jar vacuum\n");
        assertEquals("Jar vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
        assertEquals(COLORS, Files.readString(file.toPath()));
        assertTrue(WARNINGS.toString(), WARNINGS.stream().noneMatch(w -> w.contains(VACUUM)));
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
        assertTrue("only the header was written", Files.readString(file.toPath()).startsWith("# AuxProtect language overrides (en-us)"));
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

    private static String expectedNewHeader(String locale) {
        return "# AuxProtect language overrides (" + locale + ")\n"
                + "#\n"
                + "# AuxProtect reads its messages from the plugin jar. To change a message, add its key\n"
                + "# here with your own text. Any message you leave out keeps AuxProtect's wording, and\n"
                + "# messages added in future versions appear without you doing anything.\n"
                + "#\n"
                + "# Every key and its default text:\n"
                + "# https://github.com/ks-hl/AuxProtect/blob/main/AuxProtect_Package/src/main/resources/lang/" + locale + ".yml\n"
                + "#\n"
                + "# Example (remove the # at the start of the line to use it):\n"
                + "# no-permission: '&cYou don''t have permission for that.'\n";
    }

    private static List<String> nonCommentLines(String text) {
        return text.lines().filter(l -> !l.isBlank() && !l.trim().startsWith("#")).toList();
    }

    @Test
    public void load_fileAbsentWithJarCopy_writesHeaderOnlyAndUsesJarCopy() throws Exception {
        File file = new File(new File(dir, "lang"), "pt-br.yml");
        String jar = COLORS + "command:\n  purge:\n    vacuum: Jar vacuum\n";
        load(file, jar);
        assertTrue(file.exists());
        String disk = Files.readString(file.toPath());
        assertEquals(expectedNewHeader("pt-br"), disk);
        assertEquals(List.of(), nonCommentLines(disk));
        assertEquals("Jar vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
    }

    @Test
    public void load_headerFileThenLineAppended_usesAppendedLine() throws Exception {
        File file = new File(dir, "pt-br.yml");
        String jar = COLORS + "command:\n  purge:\n    vacuum: Jar vacuum\n";
        load(file, jar);
        Files.writeString(file.toPath(), Files.readString(file.toPath()) + "command:\n  purge:\n    vacuum: Mine\n");
        Language.reload();
        assertEquals("Mine", Language.L.COMMAND__PURGE__VACUUM.translate());
    }

    @Test
    public void load_existingFile_neverChangedByReload() throws Exception {
        String content = "# mine\nnot-a-real-key: x\ncommand:\n  purge:\n    vacuum: Mine\n";
        File file = write("pt-br.yml", content);
        load(file, COLORS + "command:\n  purge:\n    vacuum: Jar vacuum\n    other: Jar other\n");
        Language.reload();
        assertEquals(content, Files.readString(file.toPath()));
    }

    @Test
    public void colors_serverFileWithoutColorSection_comeFromJarCopy() throws Exception {
        File file = write("pt-br.yml", "command:\n  purge:\n    vacuum: '&pServer vacuum'\n");
        load(file, "color:\n  p: 'c'\n  s: 'e'\n  t: 'a'\ncommand:\n  purge:\n    vacuum: Jar vacuum\n");
        String result = Language.L.COMMAND__PURGE__VACUUM.translate();
        assertEquals(Language.convert("&cServer vacuum"), result);
    }

    @Test
    public void colors_serverFileColorSection_overridesJarCopy() throws Exception {
        File file = write("pt-br.yml", "color:\n  p: 'b'\ncommand:\n  purge:\n    vacuum: '&pServer &tvacuum'\n");
        load(file, "color:\n  p: 'c'\n  s: 'e'\n  t: 'a'\ncommand:\n  purge:\n    vacuum: Jar vacuum\n");
        assertEquals(Language.convert("&bServer &avacuum"), Language.L.COMMAND__PURGE__VACUUM.translate());
    }

    @Test
    public void reload_unknownKey_warnsOncePerLoad() throws Exception {
        File file = write("pt-br.yml", "not-a-real-key: x\ncommand:\n  purge:\n    vacuum: Mine\n");
        load(file, COLORS + "command:\n  purge:\n    vacuum: Jar vacuum\n");
        String expected = "lang/pt-br.yml has keys AuxProtect does not use: not-a-real-key";
        assertEquals(WARNINGS.toString(), 1, count(expected));
        Language.L.COMMAND__PURGE__VACUUM.translate();
        assertEquals(WARNINGS.toString(), 1, count(expected));
        Language.reload();
        assertEquals(WARNINGS.toString(), 2, count(expected));
    }

    @Test
    public void reload_unknownNestedKeysAndVersion_listsLeafPathsWithoutVersion() throws Exception {
        File file = write("pt-br.yml", "version: 3\ncommand:\n  purge:\n    vacuum: Mine\n    nope: x\n  gone:\n    deep: [a, b]\n");
        Language.load(plugin, file, () -> null, text(COLORS + "command:\n  purge:\n    vacuum: English vacuum\n"));
        assertEquals(WARNINGS.toString(), 1, count("lang/pt-br.yml has keys AuxProtect does not use: command.purge.nope, command.gone.deep"));
    }

    @Test
    public void reload_onlyKnownKeys_noUnknownKeyWarning() throws Exception {
        File file = write("pt-br.yml", COLORS + "command:\n  purge:\n    vacuum: Mine\n");
        load(file, COLORS + "command:\n  purge:\n    vacuum: Jar vacuum\n");
        assertTrue(WARNINGS.toString(), WARNINGS.stream().noneMatch(w -> w.contains("does not use")));
    }

    private static final String JAR_20 = COLORS
            + "no-permission: '&cYou do not have permission.'\n"
            + "update: 'New version <new_version> <url>'\n"
            + "command:\n  purge:\n    vacuum: Jar vacuum\n    skipauto: 'Skip <time>'\n"
            + "listed:\n  - a\n  - b\n"
            + "other-list:\n  - a\n  - b\n";

    private static final String SERVER_20_BODY = COLORS
            + "no-permission: '&cYou do not have permission.'\n"
            + "update: 'New version <new_version>\\n&thttps://www.spigotmc.org/resources/auxprotect.99147/'\n"
            + "command:\n  purge:\n    vacuum: My vacuum\n    skipauto: 'Skip <time>'\n"
            + "removed-in-a-later-version: gone\n"
            + "listed:\n  - a\n  - b\n"
            + "other-list:\n  - a\n  - c\n";

    private static String expectedConvertedHeader(String locale, String backup) {
        return "# AuxProtect language overrides (" + locale + ")\n"
                + "#\n"
                + "# AuxProtect converted this file from a full copy of the language file\n"
                + "# to overrides only. Your original file is saved as lang/old/" + backup + ".\n"
                + "# Lines that matched AuxProtect's current text were removed, along with the version:\n"
                + "# line, the update: message and keys AuxProtect no longer uses.\n"
                + "# Every line left below replaces that message; delete a line to get AuxProtect's\n"
                + "# wording back. To keep an old message, copy its line from the saved file into this\n"
                + "# one. Copying the whole saved file back (without its version: line) brings back\n"
                + "# every old message, old wording included.\n"
                + "#\n"
                + "# Every key and its default text:\n"
                + "# https://github.com/ks-hl/AuxProtect/blob/main/AuxProtect_Package/src/main/resources/lang/" + locale + ".yml\n";
    }

    private void assertConverted(String version) throws Exception {
        String original = "# Old version comment\nversion: " + version + "\n" + SERVER_20_BODY;
        File file = write("pt-br.yml", original);
        load(file, JAR_20);

        String backupName = "pt-br." + version + ".yml";
        File backup = new File(new File(dir, "old"), backupName);
        assertTrue("backup exists", backup.exists());
        assertTrue("backup is byte-identical", java.util.Arrays.equals(original.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(backup.toPath())));

        String disk = Files.readString(file.toPath());
        assertTrue(disk, disk.startsWith(expectedConvertedHeader("pt-br", backupName) + "\n"));
        assertEquals(disk, List.of("command:", "  purge:", "    vacuum: My vacuum", "other-list:", "- a", "- c"), nonCommentLines(disk));
        assertEquals("My vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
        assertEquals(INFOS.toString(), 1, INFOS.stream().filter(("Converted lang/pt-br.yml to overrides only: kept 2 of your changes. The original is saved as lang/old/" + backupName + ".")::equals).count());
        assertTrue(WARNINGS.toString(), WARNINGS.stream().noneMatch(w -> w.contains("does not use")));
    }

    @Test
    public void convert_version10File_keepsOnlyChangedLinesAndBacksUpOriginal() throws Exception {
        assertConverted("10");
    }

    @Test
    public void convert_version99999File_convertsTheSameWay() throws Exception {
        assertConverted("99999");
    }

    @Test
    public void convert_oneChangedLine_infoSaysKeptOne() throws Exception {
        String original = "version: 10\n" + JAR_20.replace("Jar vacuum", "Nope, mine") + "dead-key: x\n";
        File file = write("pt-br.yml", original);
        load(file, JAR_20);
        String disk = Files.readString(file.toPath());
        assertEquals(disk, List.of("command:", "  purge:", "    vacuum: Nope, mine"), nonCommentLines(disk));
        assertEquals(INFOS.toString(), 1, INFOS.stream().filter("Converted lang/pt-br.yml to overrides only: kept 1 of your changes. The original is saved as lang/old/pt-br.10.yml."::equals).count());
    }

    @Test
    public void convert_uncustomisedFile_becomesCommentOnlyAndLoadsAppendedLine() throws Exception {
        File file = write("pt-br.yml", "version: 10\n" + JAR_20);
        load(file, JAR_20);
        String disk = Files.readString(file.toPath());
        assertEquals(expectedConvertedHeader("pt-br", "pt-br.10.yml"), disk);
        assertEquals(List.of(), nonCommentLines(disk));
        assertTrue(INFOS.toString(), INFOS.contains("Converted lang/pt-br.yml to overrides only: kept 0 of your changes. The original is saved as lang/old/pt-br.10.yml."));

        Files.writeString(file.toPath(), disk + "no-permission: 'x'\n");
        Language.reload();
        assertEquals("x", Language.L.NO_PERMISSION.translate());
    }

    @Test
    public void convert_secondReload_changesNothingAndWritesNoNewBackup() throws Exception {
        File file = write("pt-br.yml", "version: 10\n" + SERVER_20_BODY);
        load(file, JAR_20);
        byte[] afterFirst = Files.readAllBytes(file.toPath());
        INFOS.clear();
        Language.reload();
        assertTrue("file unchanged", java.util.Arrays.equals(afterFirst, Files.readAllBytes(file.toPath())));
        String[] backups = new File(dir, "old").list();
        assertEquals(java.util.Arrays.toString(backups), 1, backups.length);
        assertTrue(INFOS.toString(), INFOS.stream().noneMatch(i -> i.startsWith("Converted")));
        assertEquals("My vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
    }

    @Test
    public void convert_localeWithoutJarCopy_leavesFileUntouched() throws Exception {
        String original = "version: 3\n" + COLORS + "command:\n  purge:\n    vacuum: Own vacuum\n";
        File file = write("xx-yy.yml", original);
        Language.load(plugin, file, () -> null, realEnglish());
        assertTrue("file unchanged", java.util.Arrays.equals(original.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(file.toPath())));
        assertFalse("no old dir", new File(dir, "old").exists());
        assertEquals("Own vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
    }

    @Test
    public void convert_backupFails_leavesFileAndUsesItsValues() throws Exception {
        Files.writeString(new File(dir, "old").toPath(), "not a directory");
        String original = "version: 10\n" + SERVER_20_BODY;
        File file = write("pt-br.yml", original);
        load(file, JAR_20);
        assertEquals(original, Files.readString(file.toPath()));
        assertEquals(WARNINGS.toString(), 1, WARNINGS.stream().filter(w -> w.startsWith("Could not save a copy of lang/pt-br.yml before converting it, so it was left as it is: ")).count());
        assertEquals("My vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
        assertTrue(INFOS.toString(), INFOS.stream().noneMatch(i -> i.startsWith("Converted")));
    }

    private static final String SKIP_JAR = COLORS + "command:\n  purge:\n    skipauto: 'Skip <time>'\n";
    private static final String MISSING_ONE = "lang/pt-br.yml: 1 message is missing variables, so AuxProtect's own text is used for it. Add the variable or delete the line:";

    private static String skipServer(String value) {
        return "command:\n  purge:\n    skipauto: '" + value + "'\n";
    }

    private static boolean noVariableWarning() {
        return WARNINGS.stream().noneMatch(w -> w.contains("missing variables") || w.contains("does not fill in"));
    }

    @Test
    public void checkVariables_overrideMissingVariable_usesBundledTextAndWarns() throws Exception {
        load(write("pt-br.yml", skipServer("Heliosares skip")), SKIP_JAR);
        assertEquals(Language.convert("Skip 5m"), Language.L.COMMAND__PURGE__SKIPAUTO.translate("5m"));
        String expected = MISSING_ONE + "\n  command.purge.skipauto: missing <time> (using the bundled pt-br text)";
        assertEquals(WARNINGS.toString(), 1, WARNINGS.stream().filter(w -> w.contains("missing variables")).count());
        assertEquals(WARNINGS.toString(), 1, count(expected));
        assertTrue(WARNINGS.toString(), WARNINGS.stream().noneMatch(w -> w.contains("using English.")));
    }

    @Test
    public void checkVariables_noBundledCopy_usesEnglishWithoutEnglishWarning() throws Exception {
        File file = write("pt-br.yml", skipServer("Heliosares skip"));
        Language.load(plugin, file, () -> null, text(SKIP_JAR));
        assertEquals(Language.convert("Skip 5m"), Language.L.COMMAND__PURGE__SKIPAUTO.translate("5m"));
        String expected = MISSING_ONE + "\n  command.purge.skipauto: missing <time> (using English)";
        assertEquals(WARNINGS.toString(), 1, count(expected));
        assertTrue(WARNINGS.toString(), WARNINGS.stream().noneMatch(w -> w.contains("has no '") && w.contains("using English.")));
    }

    @Test
    public void checkVariables_blankOverride_usedWithoutWarning() throws Exception {
        load(write("pt-br.yml", skipServer("")), SKIP_JAR);
        assertEquals("", Language.L.COMMAND__PURGE__SKIPAUTO.translate("5m"));
        assertTrue(WARNINGS.toString(), noVariableWarning());
    }

    @Test
    public void checkVariables_onlyOptionalSLeftOut_usedWithoutWarning() throws Exception {
        String jar = COLORS + "command:\n  lookup:\n    playtime:\n      header: '<target>''<optional_s> Playtime'\n";
        load(write("pt-br.yml", "command:\n  lookup:\n    playtime:\n      header: 'Spielzeit von <target>'\n"), jar);
        assertEquals(Language.convert("Spielzeit von Heliosares"), Language.L.COMMAND__LOOKUP__PLAYTIME__HEADER.translate("Heliosares", ""));
        assertTrue(WARNINGS.toString(), noVariableWarning());
    }

    @Test
    public void checkVariables_extraVariable_usedAndWarnedOnce() throws Exception {
        load(write("pt-br.yml", skipServer("Skip <time> <foo>")), SKIP_JAR);
        assertEquals(Language.convert("Skip 5m <foo>"), Language.L.COMMAND__PURGE__SKIPAUTO.translate("5m"));
        String expected = "lang/pt-br.yml: 1 message has variables AuxProtect does not fill in; they will show as typed:\n  command.purge.skipauto: <foo>";
        assertEquals(WARNINGS.toString(), 1, count(expected));
        assertEquals(WARNINGS.toString(), 1, WARNINGS.stream().filter(w -> w.contains("does not fill in")).count());
        assertTrue(WARNINGS.toString(), WARNINGS.stream().noneMatch(w -> w.contains("missing variables")));
    }

    @Test
    public void checkVariables_twoRejectedKeys_oneWarningPluralInFileOrder() throws Exception {
        String jar = COLORS + "update: 'New <new_version> at <url>'\n" + "command:\n  purge:\n    skipauto: 'Skip <time>'\n";
        String server = "update: 'Heliosares <new_version>'\n" + skipServer("Heliosares skip");
        load(write("pt-br.yml", server), jar);
        String expected = "lang/pt-br.yml: 2 messages are missing variables, so AuxProtect's own text is used for them. Add the variable or delete the line:"
                + "\n  update: missing <url> (using the bundled pt-br text)"
                + "\n  command.purge.skipauto: missing <time> (using the bundled pt-br text)";
        assertEquals(WARNINGS.toString(), 1, count(expected));
        assertEquals(WARNINGS.toString(), 1, WARNINGS.stream().filter(w -> w.contains("missing variables")).count());
    }

    @Test
    public void checkVariables_misspelledVariable_rejectedAndNotListedAsUnknown() throws Exception {
        load(write("pt-br.yml", skipServer("Skip <tiem>")), SKIP_JAR);
        assertEquals(Language.convert("Skip 5m"), Language.L.COMMAND__PURGE__SKIPAUTO.translate("5m"));
        assertEquals(WARNINGS.toString(), 1, count(MISSING_ONE + "\n  command.purge.skipauto: missing <time> (using the bundled pt-br text)"));
        assertTrue(WARNINGS.toString(), WARNINGS.stream().noneMatch(w -> w.contains("does not fill in")));
    }

    @Test
    public void checkVariables_convertedFile_keepsRejectedLineAndUsesJarText() throws Exception {
        String original = "version: 10\n" + SERVER_20_BODY.replace("skipauto: 'Skip <time>'", "skipauto: 'Heliosares skip'");
        File file = write("pt-br.yml", original);
        load(file, JAR_20);
        String disk = Files.readString(file.toPath());
        assertTrue(disk, nonCommentLines(disk).contains("    skipauto: Heliosares skip"));
        assertEquals(Language.convert("Skip 5m"), Language.L.COMMAND__PURGE__SKIPAUTO.translate("5m"));
        assertEquals(WARNINGS.toString(), 1, count(MISSING_ONE + "\n  command.purge.skipauto: missing <time> (using the bundled pt-br text)"));
    }

    @Test
    public void checkVariables_warnsOncePerLoadNotPerTranslate() throws Exception {
        load(write("pt-br.yml", skipServer("Heliosares skip")), SKIP_JAR);
        String expected = MISSING_ONE + "\n  command.purge.skipauto: missing <time> (using the bundled pt-br text)";
        assertEquals(WARNINGS.toString(), 1, count(expected));
        Language.L.COMMAND__PURGE__SKIPAUTO.translate("1m");
        Language.L.COMMAND__PURGE__SKIPAUTO.translate("2m");
        Language.L.COMMAND__PURGE__SKIPAUTO.translate("3m");
        assertEquals(WARNINGS.toString(), 1, count(expected));
        Language.reload();
        assertEquals(WARNINGS.toString(), 2, count(expected));
        Language.L.COMMAND__PURGE__SKIPAUTO.translate("4m");
        assertEquals(WARNINGS.toString(), 2, count(expected));
        assertEquals(Language.convert("Skip 4m"), Language.L.COMMAND__PURGE__SKIPAUTO.translate("4m"));
    }
}
