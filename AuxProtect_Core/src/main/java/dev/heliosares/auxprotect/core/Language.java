package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.adapters.message.ColorTranslator;
import dev.heliosares.auxprotect.api.AuxProtectAPI;
import dev.heliosares.auxprotect.utils.yaml.YamlConfig;
import jakarta.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

public class Language {
    private static File langFile;
    private static Supplier<InputStream> jarCopy;
    private static Supplier<InputStream> englishCopy;
    private static IAuxProtect plugin;
    private static YamlConfig lang;
    private static YamlConfig defaultLang;
    private static YamlConfig english;
    private static final Set<String> warnedKeys = ConcurrentHashMap.newKeySet();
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

    public static void reload() throws IOException {
        warnedKeys.clear();
        english = loadMemory(englishCopy.get());
        defaultLang = loadMemory(jarCopy.get());

        if (langFile.exists() || defaultLang != null) {
            lang = new YamlConfig(langFile, jarCopy);
            lang.load();
        } else {
            lang = null;
            plugin.warning("Language file lang/" + langFile.getName() + " not found. Using English.");
        }

        if (lang != null && defaultLang != null) {
            int resourceVersion = defaultLang.getInt("version").orElse(0);
            int fileVersion = lang.getInt("version").orElse(0);

            if (resourceVersion > 0 && resourceVersion > fileVersion) {
                String baseName = langFile.getName().replaceFirst("\\.yml$", "");
                String backupName = baseName + "." + fileVersion + ".yml";
                boolean saved = false;
                try {
                    File oldDir = new File(langFile.getAbsoluteFile().getParentFile(), "old");
                    Files.createDirectories(oldDir.toPath());
                    Files.copy(langFile.toPath(), new File(oldDir, backupName).toPath(),
                            StandardCopyOption.REPLACE_EXISTING);
                    saved = true;
                    plugin.info("Saved your old language file as lang/old/" + backupName);
                } catch (IOException e) {
                    plugin.warning("Could not save a copy of the old language file: " + e.getMessage());
                }
                if (saved) {
                    AuxProtectAPI.info("Resetting language file from v" + fileVersion + " to v" + resourceVersion);
                    lang.delete();
                    lang.load();
                }
            }
        }

        YamlConfig colors = lang != null ? lang : english;
        if (colors != null) {
            c1 = "&" + APConfig.text(colors, "color.p").orElse("");
            c2 = "&" + APConfig.text(colors, "color.s").orElse("");
            c3 = "&" + APConfig.text(colors, "color.t").orElse("");
        }

        if (lang != null && defaultLang != null) {
            for (L l : L.values()) {
                if (lang.get(l.name).filter(o ->
                        o instanceof String str && !str.isEmpty() ||
                                o instanceof Collection<?> c && !c.isEmpty() ||
                                o instanceof YamlConfig.DataMap dataMap && !dataMap.isEmpty()
                ).isEmpty()) {
                    if (defaultLang.get(l.name).isEmpty()) continue; // English fills this at runtime only
                    lang.set(l.name, defaultLang.get(l.name).orElse(null));
                    plugin.warning("Lang file does not contain " + l.name);
                }
            }
            if (lang.hasUnsavedChanges()) lang.save();
        }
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
        UPDATE("current_version", "new_version"),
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
                if (lang != null) {
                    message = APConfig.text(lang, name).orElse(null);
                }
                if (message == null && defaultLang != null) {
                    message = APConfig.text(defaultLang, name).orElse(null);
                }
                if (message == null && english != null) {
                    message = APConfig.text(english, name).orElse(null);
                    if (message != null) warnEnglish(name);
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
