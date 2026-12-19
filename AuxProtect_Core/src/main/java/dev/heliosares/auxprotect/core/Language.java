package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.adapters.message.ColorTranslator;
import dev.heliosares.auxprotect.utils.yaml.YamlConfig;
import jakarta.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Language {
    private static File langFile;
    private static Supplier<InputStream> jarCopy;
    private static Supplier<InputStream> englishCopy;
    private static IAuxProtect plugin;
    private static YamlConfig lang;
    private static YamlConfig defaultLang;
    private static YamlConfig english;
    private static final Set<String> warnedKeys = ConcurrentHashMap.newKeySet();
    private static final Set<String> rejectedKeys = ConcurrentHashMap.newKeySet();
    private static final Pattern VARIABLE = Pattern.compile("<([a-zA-Z0-9_-]+)>");
    private static String c1;
    private static String c2;
    private static String c3;

    public static void load(IAuxProtect plugin, File langFile, Supplier<InputStream> jarCopy, Supplier<InputStream> englishCopy) throws IOException {
        Language.plugin = plugin;
        Language.langFile = langFile;
        Language.jarCopy = jarCopy;
        Language.englishCopy = englishCopy;
        reload();
    }

    /**
     * Test-only: forgets everything load() stored so other tests run with no language loaded.
     */
    static void unloadForTests() {
        plugin = null;
        lang = null;
        defaultLang = null;
        english = null;
        langFile = null;
        jarCopy = null;
        englishCopy = null;
        c1 = null;
        c2 = null;
        c3 = null;
        warnedKeys.clear();
        rejectedKeys.clear();
    }

    /**
     * Loads an in-memory config from the stream, or returns null when the resource does not exist.
     */
    @Nullable
    private static YamlConfig loadMemory(@Nullable InputStream in) throws IOException {
        if (in == null) return null;
        try (in) {
            YamlConfig config = new YamlConfig(null, () -> in);
            config.load();
            return config;
        }
    }

    /**
     * Where the bundled language files can be read, with every key and its default text.
     */
    static final String SOURCE_URL = "https://github.com/ks-hl/AuxProtect/blob/main/AuxProtect_Package/src/main/resources/lang/";

    /**
     * The comment-only text written to a server's language file when it does not exist yet.
     */
    static String newFileHeader(String locale) {
        return "# AuxProtect language overrides (" + locale + ")\n"
                + "#\n"
                + "# AuxProtect reads its messages from the plugin jar. To change a message, add its key\n"
                + "# here with your own text. Any message you leave out keeps AuxProtect's wording, and\n"
                + "# messages added in future versions appear without you doing anything.\n"
                + "#\n"
                + "# Every key and its default text:\n"
                + "# " + SOURCE_URL + locale + ".yml\n"
                + "#\n"
                + "# Example (remove the # at the start of the line to use it):\n"
                + "# no-permission: '&cYou don''t have permission for that.'\n";
    }

    private static String baseName() {
        return langFile.getName().replaceFirst("\\.yml$", "");
    }

    public static void reload() throws IOException {
        warnedKeys.clear();
        rejectedKeys.clear();
        english = loadMemory(englishCopy.get());
        defaultLang = loadMemory(jarCopy.get());

        if (!langFile.exists() && defaultLang != null) {
            File parent = langFile.getAbsoluteFile().getParentFile();
            if (parent != null) Files.createDirectories(parent.toPath());
            Files.writeString(langFile.toPath(), newFileHeader(baseName()), StandardCharsets.UTF_8);
        }

        if (langFile.exists()) {
            // No supplier: a supplier would make YamlConfig copy the jar's full file to disk.
            lang = new YamlConfig(langFile, null);
            lang.load();
            if (lang.get("version").isPresent() && defaultLang != null) convertToOverrides();
        } else {
            lang = null;
            plugin.warning("Language file lang/" + langFile.getName() + " not found. Using English.");
        }

        c1 = "&" + firstText("color.p");
        c2 = "&" + firstText("color.s");
        c3 = "&" + firstText("color.t");

        warnUnknownKeys();
        checkOverrideVariables();
    }

    /**
     * The comment block a converted language file starts with.
     */
    static String convertedHeader(String locale, String date, String backup) {
        return "# AuxProtect language overrides (" + locale + ")\n"
                + "#\n"
                + "# On " + date + " AuxProtect converted this file from a full copy of the language file\n"
                + "# to overrides only. Your original file is saved as lang/old/" + backup + ".\n"
                + "# Lines that matched AuxProtect's current text were removed, along with the version:\n"
                + "# line, the update: message and keys AuxProtect no longer uses.\n"
                + "# Every line left below replaces that message; delete a line to get AuxProtect's\n"
                + "# wording back. To keep an old message, copy its line from the saved file into this\n"
                + "# one. Copying the whole saved file back (without its version: line) brings back\n"
                + "# every old message, old wording included.\n"
                + "#\n"
                + "# Every key and its default text:\n"
                + "# " + SOURCE_URL + locale + ".yml\n";
    }

    /**
     * Turns an old full copy (one with a version key) into overrides only, after saving the original in lang/old.
     */
    private static void convertToOverrides() throws IOException {
        String base = baseName();
        String backupName = base + "." + String.valueOf(lang.get("version").orElse(null)) + ".yml";
        try {
            File oldDir = new File(langFile.getAbsoluteFile().getParentFile(), "old");
            Files.createDirectories(oldDir.toPath());
            Files.copy(langFile.toPath(), new File(oldDir, backupName).toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            plugin.warning("Could not save a copy of lang/" + langFile.getName() + " before converting it, so it was left as it is: " + e.getMessage());
            return;
        }

        for (String path : leafPaths(lang)) {
            if (shouldDropWhenConverting(path)) lang.set(path, null);
        }
        int kept = leafPaths(lang).size();
        String header = convertedHeader(base, LocalDate.now().toString(), backupName);
        if (kept == 0) {
            // Never save an empty config: it would write {} and break the first line an admin adds.
            Files.writeString(langFile.toPath(), header, StandardCharsets.UTF_8);
            lang = new YamlConfig(langFile, null);
            lang.load();
        } else {
            lang.save();
            String saved = Files.readString(langFile.toPath(), StandardCharsets.UTF_8);
            Files.writeString(langFile.toPath(), header + "\n" + saved, StandardCharsets.UTF_8);
        }
        plugin.info("Converted lang/" + langFile.getName() + " to overrides only: kept " + kept
                + " of your changes. The original is saved as lang/old/" + backupName + ".");
    }

    /**
     * Whether a leaf of an old full copy is dropped: version, update, dead keys and text equal to the jar copy.
     */
    private static boolean shouldDropWhenConverting(String path) {
        if (path.equals("version") || path.equals("update")) return true;
        Optional<Object> jarValue = defaultLang.get(path);
        boolean inEnglish = english != null && english.get(path).isPresent();
        if (jarValue.isEmpty()) return !inEnglish;
        return sameValue(lang.get(path).orElse(null), jarValue.get());
    }

    private static boolean sameValue(Object a, Object b) {
        if (a instanceof List<?> listA && b instanceof List<?> listB) {
            if (listA.size() != listB.size()) return false;
            for (int i = 0; i < listA.size(); i++) {
                if (!String.valueOf(listA.get(i)).equals(String.valueOf(listB.get(i)))) return false;
            }
            return true;
        }
        if (a instanceof List<?> || b instanceof List<?> || a instanceof Map<?, ?> || b instanceof Map<?, ?>)
            return false;
        return String.valueOf(a).equals(String.valueOf(b));
    }

    /**
     * Returns the first value of the key in the server file, the jar copy or English, or an empty string.
     */
    private static String firstText(String key) {
        for (YamlConfig config : new YamlConfig[]{lang, defaultLang, english}) {
            if (config == null) continue;
            Optional<String> value = APConfig.text(config, key);
            if (value.isPresent()) return value.get();
        }
        return "";
    }

    /**
     * Lists the path of every leaf of the config; a section is walked, a list is one leaf.
     */
    static List<String> leafPaths(YamlConfig config) {
        List<String> out = new ArrayList<>();
        collectLeaves(config.getData(), "", out);
        return out;
    }

    private static void collectLeaves(Map<String, Object> map, String prefix, List<String> out) {
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            String path = prefix + entry.getKey();
            if (entry.getValue() instanceof YamlConfig.DataMap section) {
                collectLeaves(section, path + ".", out);
            } else {
                out.add(path);
            }
        }
    }

    /**
     * Warns once per reload about keys in the server file that AuxProtect does not have.
     */
    private static void warnUnknownKeys() {
        if (lang == null) return;
        YamlConfig reference = defaultLang != null ? defaultLang : english;
        if (reference == null) return;
        List<String> unknown = new ArrayList<>();
        for (String path : leafPaths(lang)) {
            if (path.equals("version")) continue;
            if (reference.get(path).isEmpty()) unknown.add(path);
        }
        if (!unknown.isEmpty()) {
            plugin.warning("lang/" + langFile.getName() + " has keys AuxProtect does not use: " + String.join(", ", unknown));
        }
    }

    /**
     * Rejects overrides missing a variable their reference text uses and warns, once per load, about missing and unknown variables.
     */
    private static void checkOverrideVariables() {
        if (lang == null) return;
        List<String> missingLines = new ArrayList<>();
        List<String> unknownLines = new ArrayList<>();
        for (String path : leafPaths(lang)) {
            if (path.equals("version")) continue;
            Optional<String> override = APConfig.text(lang, path);
            if (override.isEmpty()) continue;
            String reference;
            String label;
            Optional<String> bundled = defaultLang == null ? Optional.empty() : APConfig.text(defaultLang, path);
            if (bundled.isPresent()) {
                reference = bundled.get();
                label = "the bundled " + getLocale() + " text";
            } else {
                Optional<String> fromEnglish = english == null ? Optional.empty() : APConfig.text(english, path);
                if (fromEnglish.isEmpty()) continue;
                reference = fromEnglish.get();
                label = "English";
            }
            String text = override.get();
            if (text.isBlank()) continue;

            Set<String> referenceVars = variablesIn(reference);
            Set<String> overrideVars = variablesIn(text);
            List<String> missing = new ArrayList<>();
            for (String name : referenceVars) {
                if (!name.equals("optional_s") && !overrideVars.contains(name)) missing.add("<" + name + ">");
            }
            if (!missing.isEmpty()) {
                rejectedKeys.add(path);
                missingLines.add("  " + path + ": missing " + String.join(", ", missing) + " (using " + label + ")");
                continue;
            }
            List<String> unknown = new ArrayList<>();
            for (String name : overrideVars) {
                if (!name.equals("optional_s") && !referenceVars.contains(name)) unknown.add("<" + name + ">");
            }
            if (!unknown.isEmpty()) unknownLines.add("  " + path + ": " + String.join(", ", unknown));
        }
        String file = "lang/" + langFile.getName() + ": ";
        if (!missingLines.isEmpty()) {
            String header = missingLines.size() == 1
                    ? file + "1 message is missing variables, so AuxProtect's own text is used for it. Add the variable or delete the line:"
                    : file + missingLines.size() + " messages are missing variables, so AuxProtect's own text is used for them. Add the variable or delete the line:";
            plugin.warning(header + "\n" + String.join("\n", missingLines));
        }
        if (!unknownLines.isEmpty()) {
            String header = unknownLines.size() == 1
                    ? file + "1 message has variables AuxProtect does not fill in; they will show as typed:"
                    : file + unknownLines.size() + " messages have variables AuxProtect does not fill in; they will show as typed:";
            plugin.warning(header + "\n" + String.join("\n", unknownLines));
        }
    }

    /**
     * Returns the distinct variable names written as &lt;name&gt; in the text, in order of first appearance.
     */
    static Set<String> variablesIn(String text) {
        Set<String> out = new LinkedHashSet<>();
        Matcher matcher = VARIABLE.matcher(text);
        while (matcher.find()) out.add(matcher.group(1));
        return out;
    }

    public static String getLocale() {
        if (langFile == null) return null;
        String name = langFile.getName();
        return name.endsWith(".yml") ? name.substring(0, name.length() - 4) : name.split("\\.")[0];
    }

    public static String translate(L l, Object... format) {
        return l.translate(format);
    }

    public static String convert(String s) {
        if (c1 != null)
            s = s.replace("&p", c1);
        if (c2 != null)
            s = s.replace("&s", c2);
        if (c3 != null)
            s = s.replace("&t", c3);
        s = s.replace("$prefix", plugin.getCommandAlias());
        return ColorTranslator.translateAlternateColorCodes(s);
    }

    public enum L {
        ACTIONS,
        ACTION_DISABLED,
        BACKUP_SQLITEONLY,
        COMMAND__AP__BACKUP_CREATED("file"),
        COMMAND__AP__DEVELOPED_BY,
        COMMAND__AP__EXPORT_EXISTS("file", "command"),
        COMMAND__AP__HELP,
        COMMAND__AP__IMPORT_EXISTS("command"),
        COMMAND__AP__IMPORT_MISSING("file"),
        COMMAND__AP__IMPORT_NOTDB,
        COMMAND__AP__IMPORT_VERSION("found", "expected"),
        COMMAND__AP__CONFIG_RELOADED,
        COMMAND__AP__LANG_RELOADED("locale"),
        COMMAND__AP__LANG_NOT_FOUND("file"),
        COMMAND__AP__TRANSFER_USAGE("usage"),
        COMMAND__AP__TRANSFER_STARTED("action", "file"),
        COMMAND__AP__TRANSFER_TABLE("table", "rows"),
        COMMAND__AP__TRANSFER_DONE("action", "file", "tables", "rows"),
        COMMAND__AP__TRANSFER_SKIPPED("tables"),
        COMMAND__AP__TRANSFER_MERGED("count"),
        COMMAND__AP__TRANSFER_PROGRESS("action", "done", "total", "percent", "table"),
        COMMAND__AP__TRANSFER_BADNAME,
        COMMAND__AP__TRANSFER_BUSY,
        COMMAND__AP__TRANSFER_NOTCONNECTED,
        COMMAND__AP__TRANSFER_FAILED("detail"),
        COMMAND__CLAIMINV__CANCELLED,
        COMMAND__CLAIMINV__CANCELLED_OTHER("target", "optional_s"),
        COMMAND__CLAIMINV__CLAIM_BUTTON__HOVER,
        COMMAND__CLAIMINV__CLAIM_BUTTON__LABEL,
        COMMAND__CLAIMINV__HEADER,
        COMMAND__CLAIMINV__OTHERHASNONE,
        COMMAND__CLAIMINV__YOUHAVENONE,
        COMMAND__HELP,
        COMMAND__HELP__HEADER("command"),
        COMMAND__INV__FORCE_RECOVERED("admin", "target", "optional_s", "time"),
        COMMAND__INV__ITEM_VIEWER,
        COMMAND__INV__NOTIFY_PLAYER("admin", "time"),
        COMMAND__INV__NOTIFY_PLAYER_CLAIM_BUTTON,
        COMMAND__INV__NOTIFY_PLAYER_CLAIM_HOVER,
        COMMAND__INV__NOTIFY_PLAYER_CLAIM_ALT,
        COMMAND__INV__NOTIFY_PLAYER_ENSURE_ROOM,
        COMMAND__INV__NOTIFY_PLAYER_WAITING,
        COMMAND__INV__PENDING_EXISTS("target"),
        COMMAND__INV__RECOVERED("admin", "target", "optional_s", "time"),
        COMMAND__INV__SUCCESS("target", "optional_s"),
        COMMAND__LOOKUP__ACTION_NEGATE,
        COMMAND__LOOKUP__ACTION_NONE,
        COMMAND__LOOKUP__ACTION_PERM("node"),
        COMMAND__LOOKUP__COUNT("results"),
        COMMAND__LOOKUP__INCOMPATIBLE_TABLES,
        COMMAND__LOOKUP__INVALID_TIME_PARAMETER("specifier"),
        COMMAND__LOOKUP__LOOKING,
        COMMAND__LOOKUP__NODATA,
        COMMAND__LOOKUP__NOPAGE,
        COMMAND__LOOKUP__NORESULTS,
        COMMAND__LOOKUP__NO_RESULTS_SELECTED,
        COMMAND__LOOKUP__PAGE_FOOTER("page_number", "page_count", "entry_count"),
        COMMAND__LOOKUP__PAGE_FOOTER_GROUPS("page_number", "page_count", "entry_count"),
        COMMAND__LOOKUP__PLAYBACK__STARTING,
        COMMAND__LOOKUP__PLAYBACK__STOPPED,
        COMMAND__LOOKUP__PLAYBACK__TOOLONG("limit"),
        COMMAND__LOOKUP__PLAYTIME__HEADER("target", "optional_s"),
        COMMAND__LOOKUP__PLAYTIME__HOVER("time", "minutes"),
        COMMAND__LOOKUP__PLAYTIME__NOUSER,
        COMMAND__LOOKUP__PLAYTIME__TOOLONG("days"),
        COMMAND__LOOKUP__PLAYTIME__TOOMANYUSERS,
        COMMAND__LOOKUP__RATING_WRONG,
        COMMAND__LOOKUP__TOOMANY("count", "max"),
        COMMAND__LOOKUP__UNKNOWN_WORLD("world"),
        COMMAND__LOOKUP__WRONG_FLAG("flag", "table"),
        COMMAND__PURGE__COMPLETE_COUNT("rows"),
        COMMAND__PURGE__ERROR,
        COMMAND__PURGE__NOPURGE,
        COMMAND__PURGE__NOTVACUUM("time"),
        COMMAND__PURGE__PURGING("table"),
        COMMAND__PURGE__SKIPAUTO("time"),
        COMMAND__PURGE__TABLE,
        COMMAND__PURGE__TIME,
        COMMAND__PURGE__VACUUM,
        COMMAND__SAVEINV__SUCCESS("target", "optional_s", "time"),
        COMMAND__SAVEINV__TOOSOON,
        COMMAND__TIME__CLICK_TO_COPY,
        COMMAND__TIME__EPOCH_TIME,
        COMMAND__TIME__FORMATTED,
        COMMAND__TIME__RELATIVE,
        COMMAND__TIME__RELATIVE_EXPANDED,
        COMMAND__TIME__SERVER_TIME,
        DATABASE_BUSY,
        ERROR,
        INACTIVE_ALERT("user", "inactive_minutes", "total_minutes"),
        INVALID_NOTENOUGH,
        INVALID_PARAMETER("invalid_parameter"),
        INVALID_SYNTAX,
        INV_RECOVER_MENU__BUTTON__CLOSE,
        INV_RECOVER_MENU__BUTTON__ENDER_CHEST,
        INV_RECOVER_MENU__BUTTON__FORCE__HOVER,
        INV_RECOVER_MENU__BUTTON__FORCE__LABEL,
        INV_RECOVER_MENU__BUTTON__FORCE_UNAVAILABLE__HOVER,
        INV_RECOVER_MENU__BUTTON__FORCE_UNAVAILABLE__LABEL,
        INV_RECOVER_MENU__BUTTON__RECOVER__HOVER,
        INV_RECOVER_MENU__BUTTON__RECOVER__LABEL,
        INV_RECOVER_MENU__BUTTON__XP__ERROR,
        INV_RECOVER_MENU__BUTTON__XP__HAD("xp"),
        INV_RECOVER_MENU__ENDER_HEADER("target", "optional_s", "time"),
        INV_RECOVER_MENU__MAIN_HEADER("target", "optional_s", "time"),
        INV_RECOVER_MENU__XP_ERROR,
        LOOKUP_PLAYERNOTFOUND("target"),
        LOOKUP_UNKNOWNACTION("action"),
        NOTPLAYERERROR,
        NO_PERMISSION,
        NO_PERMISSION_FLAG,
        NO_PERMISSION_NODE("node"),
        PLAYERNOTFOUND,
        PROTOCOLLIB_NOT_LOADED,
        RESULTS__CLICK_TO_COPY,
        RESULTS__CLICK_TO_COPY_TIME("time"),
        RESULTS__CLICK_TO_VIEW,
        RESULTS__GROUPING_OF("entry_count"),
        RESULTS__HEADER,
        RESULTS__PAGE__FIRST,
        RESULTS__PAGE__PREVIOUS,
        RESULTS__PAGE__NEXT,
        RESULTS__PAGE__LAST,
        RESULTS__REDACTED,
        RESULTS__TIME("time"),
        RESULTS__TIME_FROM_NOW("time"),
        RESULTS__TIME_NOW,
        RESULTS__VIEW,
        RESULTS__VIEW_INV,
        TRANSFER_MYSQLONLY,
        UNKNOWN_SUBCOMMAND,
        UPDATE("current_version", "new_version", "url"),
        XRAY_ALREADY_RATED,
        XRAY_CLICK_TO_CHANGE,
        XRAY_DONE,
        XRAY_NOTFOUND,
        XRAY_RATE_NOCHANGE,
        XRAY_RATE_WRITTEN,
        XRAY_TOOMANY,
        ;

        public final String name;
        private final String[] format;

        L(String... format) {
            this.format = format;
            this.name = super.toString().replace("__", ".").replace("_", "-").toLowerCase();
            if (format != null) for (String line : format) {
                if (!line.matches("[a-zA-Z0-9_-]+")) {
                    throw new IllegalArgumentException("Non alphanumeric translation key: " + line + " in " + name);
                }
            }
        }

        /**
         * Returns the variable names this message declares, in argument order; empty when it declares none.
         */
        List<String> variables() {
            return format == null ? List.of() : List.of(format);
        }

        @Override
        public String toString() {
            return translate();
        }

        public String translate(Object... format) {
            return translateSubcategory(null, format);
        }

        public String translateSubcategory(String subcategory, @Nullable Object... format) {
            String message = null;
            String name = this.name;
            if (subcategory != null && !subcategory.isEmpty()) {
                name += "." + subcategory.toLowerCase();
            }
            try {
                if (lang != null && !rejectedKeys.contains(name)) {
                    message = APConfig.text(lang, name).orElse(null);
                }
                if (message == null && defaultLang != null) {
                    message = APConfig.text(defaultLang, name).orElse(null);
                }
                if (message == null && english != null) {
                    message = APConfig.text(english, name).orElse(null);
                    if (message != null && !rejectedKeys.contains(name)) warnEnglish(name);
                }
                if (message == null) throw new IllegalArgumentException("Message not found: " + name);
                message = convert(message);


                if (format != null) {
                    if (this.format.length != format.length) {
                        throw new IllegalArgumentException("Mismatched format lengths " + this.format.length + "!=" + format.length);
                    }
                    for (int i = 0; i < format.length; i++) {
                        String key = '<' + this.format[i] + '>';
                        String var = format[i] == null ? "null" : format[i].toString();

                        message = message.replace(key, var);
                    }
                }
                return message.replace("\\n", "\n");
            } catch (IllegalArgumentException e) {
                if (plugin != null) plugin.warning("Failed to find lang `" + name + "`");
                StringBuilder out = new StringBuilder("[lang:" + name);
                if (format != null) {
                    for (Object part : format) {
                        out.append(", ").append(part);
                    }
                }
                return out + "]";
            }
        }

        public List<String> translateList() {
            return translateSubcategoryList(null);
        }

        public List<String> translateSubcategoryList(String subcategory) {
            List<String> message = null;
            String name = this.name;
            if (subcategory != null && !subcategory.isEmpty()) {
                name += "." + subcategory.toLowerCase();
            }
            if (lang != null) {
                message = lang.getStringList(name).orElse(null);
            }
            if ((message == null || message.isEmpty()) && defaultLang != null) {
                message = defaultLang.getStringList(name).orElse(null);
            }
            if ((message == null || message.isEmpty()) && english != null) {
                message = english.getStringList(name).orElse(null);
                if (message != null && !message.isEmpty()) warnEnglish(name);
            }

            if (message == null || message.isEmpty()) {
                return null;
            }
            return message.stream().map(Language::convert).toList();
        }
    }

    /**
     * Warns once per key per load that English text was used, unless the locale is en-us.
     */
    private static void warnEnglish(String name) {
        if (plugin == null || "en-us".equals(getLocale())) return;
        if (warnedKeys.add(name)) {
            plugin.warning("Lang file " + getLocale() + " has no '" + name + "'; using English.");
        }
    }

    public static String getOptionalS(String name) {
        if (name == null) return "";
        if (name.toLowerCase().endsWith("s")) return "";
        return "s";
    }
}
