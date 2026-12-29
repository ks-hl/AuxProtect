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

import static org.junit.Assert.assertArrayEquals;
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

    private static String expectedNewHeader(String locale, String oldFile) {
        String moved = oldFile == null ? "" : "# Your old language file was moved to lang/old/" + oldFile + ". If you had edited any\n"
                + "# messages, copy them into this file, but leave out the version: line.\n"
                + "#\n";
        return "# AuxProtect language overrides (" + locale + ")\n"
                + "#\n"
                + "# AuxProtect reads its messages from the plugin jar. To change a message, add its key\n"
                + "# here with your own text. Any message you leave out keeps AuxProtect's wording, and\n"
                + "# messages added in future versions appear without you doing anything.\n"
                + "#\n"
                + moved
                + "# Every key and its default text:\n"
                + "# https://github.com/ks-hl/AuxProtect/blob/main/AuxProtect_Package/src/main/resources/lang/" + locale + ".yml\n"
                + "#\n"
                + "# Example (remove the # and the space after it to use it):\n"
                + "# no-permission: '&cYou don''t have permission for that.'\n"
                + "#\n"
                + "# Most messages are inside sections. Copy the section lines above a message too:\n"
                + "# command:\n"
                + "#   help:\n"
                + "#     header: '&t----- &pAuxProtect Help &t- &p/$prefix <command> &t-----'\n";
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
        assertEquals(expectedNewHeader("pt-br", null), disk);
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

    private static final String JAR = COLORS
            + "no-permission: '&cYou do not have permission.'\n"
            + "command:\n  purge:\n    vacuum: Jar vacuum\n    skipauto: 'Skip <time>'\n";

    private static final String OLD_BODY = COLORS
            + "no-permission: '&cYou do not have permission.'\n"
            + "command:\n  purge:\n    vacuum: My vacuum\n    skipauto: 'Skip <time>'\n"
            + "removed-in-a-later-version: gone\n";

    private static String movedInfo(String oldFile) {
        return "Language files now hold only your own changes. Your old lang/pt-br.yml was moved to lang/old/" + oldFile
                + ". If you had edited any messages, copy them into the new file.";
    }

    private static long movedInfos() {
        return INFOS.stream().filter(i -> i.startsWith("Language files now hold only")).count();
    }

    private File old(String name) {
        return new File(new File(dir, "old"), name);
    }

    private void assertMoved(String version, String oldFile) throws Exception {
        byte[] original = ("# Old version comment\nversion: " + version + "\n" + OLD_BODY).getBytes(StandardCharsets.UTF_8);
        File file = new File(dir, "pt-br.yml");
        Files.write(file.toPath(), original);
        load(file, JAR);

        assertArrayEquals("moved file is byte-identical", original, Files.readAllBytes(old(oldFile).toPath()));
        assertEquals(expectedNewHeader("pt-br", oldFile), Files.readString(file.toPath()));
        assertEquals("Jar vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
        assertEquals(INFOS.toString(), 1, INFOS.stream().filter(movedInfo(oldFile)::equals).count());
        assertEquals(INFOS.toString(), 1, movedInfos());
        assertTrue(WARNINGS.toString(), WARNINGS.stream().noneMatch(w -> w.contains("does not use") || w.startsWith("Could not move")));
    }

    @Test
    public void reload_version10File_movesItAndUsesJarText() throws Exception {
        assertMoved("10", "pt-br.10.yml");
    }

    @Test
    public void reload_version99999File_movesItAndUsesJarText() throws Exception {
        assertMoved("99999", "pt-br.99999.yml");
    }

    @Test
    public void reload_versionWithPathCharacters_movesItInsideOldFolder() throws Exception {
        assertMoved("'../a:b'", "pt-br..._a_b.yml");
    }

    @Test
    public void reload_versionKeyWithoutValue_movesIt() throws Exception {
        assertMoved("", "pt-br.null.yml");
    }

    @Test
    public void reload_afterMove_changesNothing() throws Exception {
        File file = write("pt-br.yml", "version: 10\n" + OLD_BODY);
        load(file, JAR);
        byte[] afterFirst = Files.readAllBytes(file.toPath());
        Language.reload();
        assertArrayEquals("file unchanged", afterFirst, Files.readAllBytes(file.toPath()));
        assertArrayEquals(new String[]{"pt-br.10.yml"}, new File(dir, "old").list());
        assertEquals(INFOS.toString(), 1, movedInfos());
        assertEquals("Jar vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
    }

    @Test
    public void reload_oldNamesTaken_usesNextFreeNameAndOverwritesNothing() throws Exception {
        Files.createDirectory(new File(dir, "old").toPath());
        Files.writeString(old("pt-br.10.yml").toPath(), "first");
        assertMoved("10", "pt-br.10-2.yml");
        INFOS.clear();
        assertMoved("10", "pt-br.10-3.yml");
        assertEquals("first", Files.readString(old("pt-br.10.yml").toPath()));
    }

    @Test
    public void reload_editedLineCopiedIntoNewFile_isUsed() throws Exception {
        File file = write("pt-br.yml", "version: 10\n" + OLD_BODY);
        load(file, JAR);
        Files.writeString(file.toPath(), Files.readString(file.toPath()) + "command:\n  purge:\n    vacuum: My vacuum\n");
        Language.reload();
        assertEquals("My vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
        assertEquals("Skip 5m", Language.L.COMMAND__PURGE__SKIPAUTO.translate("5m"));
    }

    @Test
    public void reload_moveFails_leavesFileAndUsesItsValues() throws Exception {
        Files.writeString(new File(dir, "old").toPath(), "not a directory");
        String original = "version: 10\n" + OLD_BODY;
        File file = write("pt-br.yml", original);
        load(file, JAR);
        assertEquals(original, Files.readString(file.toPath()));
        assertEquals("My vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
        assertEquals(WARNINGS.toString(), 1, WARNINGS.stream().filter(w -> w.startsWith("Could not move lang/pt-br.yml to lang/old, so it was left as it is: ")).count());
        assertEquals(INFOS.toString(), 0, movedInfos());
    }

    @Test
    public void reload_versionFileWithoutJarCopy_leavesItUntouched() throws Exception {
        String original = "version: 3\n" + COLORS + "command:\n  purge:\n    vacuum: Own vacuum\n";
        File file = write("xx-yy.yml", original);
        Language.load(plugin, file, () -> null, realEnglish());
        assertEquals(original, Files.readString(file.toPath()));
        assertFalse("no old dir", new File(dir, "old").exists());
        assertEquals("Own vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
    }

    @Test
    public void newFileExamples_uncommented_overrideJarText() throws Exception {
        String edited = Language.newFileHeader("en-us", "en-us.10.yml")
                .replaceAll("(?m)^# (no-permission:|command:|  help:|    header:)", "$1")
                .replace("You don''t have permission for that.", "It''s mine")
                .replace("AuxProtect Help", "My Help");
        assertEquals(edited, 4, nonCommentLines(edited).size());
        Language.load(plugin, write("en-us.yml", edited), realEnglish(), realEnglish());
        assertEquals(Language.convert("&cIt's mine"), Language.L.NO_PERMISSION.translate());
        assertEquals(Language.convert("&t----- &pMy Help &t- &p/ap lookup &t-----"), Language.L.COMMAND__HELP__HEADER.translate("lookup"));
        assertTrue(WARNINGS.toString(), WARNINGS.isEmpty());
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

    private static final String BROKEN = COLORS + "command:\n  purge:\n    vacuum: 'hunter2' x\n";

    private static void assertSyntaxWarning() {
        List<String> lines = WARNINGS.stream().filter(w -> w.contains("syntax error")).toList();
        assertEquals(WARNINGS.toString(), 1, lines.size());
        assertTrue(lines.get(0), lines.get(0).startsWith("lang/pt-br.yml has a syntax error on line 7: "));
        assertTrue(lines.get(0), lines.get(0).endsWith(". Using AuxProtect's own messages."));
        assertFalse(lines.get(0), lines.get(0).contains("hunter2"));
    }

    @Test
    public void load_brokenServerFile_warnsAndUsesTheJarTexts() throws Exception {
        File file = write("pt-br.yml", BROKEN);
        load(file, COLORS + "command:\n  purge:\n    vacuum: Jar vacuum\n");
        assertSyntaxWarning();
        assertEquals("Jar vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
        assertEquals("the admin's file is left alone", BROKEN, Files.readString(file.toPath()));
    }

    @Test
    public void reload_fileBecameBroken_warnsAndUsesTheJarTexts() throws Exception {
        File file = write("pt-br.yml", COLORS + "command:\n  purge:\n    vacuum: Server vacuum\n");
        load(file, COLORS + "command:\n  purge:\n    vacuum: Jar vacuum\n");
        assertEquals("Server vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
        write("pt-br.yml", BROKEN);
        Language.reload();
        assertSyntaxWarning();
        assertEquals("Jar vacuum", Language.L.COMMAND__PURGE__VACUUM.translate());
    }
}
