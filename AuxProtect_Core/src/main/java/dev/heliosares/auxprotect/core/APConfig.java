package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;
import dev.heliosares.auxprotect.utils.KeyUtil;
import dev.heliosares.auxprotect.utils.TimeUtil;
import dev.heliosares.auxprotect.utils.yaml.YamlConfig;
import lombok.Getter;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Scanner;
import java.util.function.Supplier;

public class APConfig {

    private IAuxProtect plugin;
    @Getter
    private boolean inventoryOnWorldChange;
    private boolean checkforupdates;
    @Getter
    private long posInterval;
    @Getter
    private long inventoryInterval;
    @Getter
    private long inventoryDiffInterval;
    @Getter
    private long moneyInterval;
    @Getter
    private long townBankInterval;
    @Getter
    private long nationBankInterval;
    @Getter
    private boolean overrideCommands;
    private boolean logIncrementalPosition;
    private boolean disableVacuum;
    @Getter
    private boolean consoleSQL;
    @Getter
    private boolean sessionLogIP;
    @Getter
    private boolean skipRowCount;
    @Getter
    private int migrationBackupRetentionDays;
    @Getter
    private boolean skipMigrationBackup;
    @Getter
    private boolean migrationFreeSpaceCheck;
    @Getter
    private List<String> hiddenCommandArguments;
    private KeyUtil key;
    @Getter
    private YamlConfig config;
    private File file;
    private Supplier<InputStream> streamSupplier;
    @Getter
    private int debug;
    private boolean mysql;
    @Getter
    private String host;
    @Getter
    private String port;
    @Getter
    private String user;
    @Getter
    private String pass;
    @Getter
    private String database;
    private String tablePrefix;
    @Getter
    private long autoPurgePeriodicity;
    /**
     * The parsed AutoPurge.default retention in milliseconds, -1 when it is off or invalid.
     */
    @Getter
    private long autoPurgeDefaultInterval;
    /**
     * Whether AutoPurge is enabled, the default retention is off, and at least one table has its own retention.
     * The lookups table's built-in 90d retention does not count: it applies even when the owner set no table.
     */
    @Getter
    private boolean autoPurgePerTable;
    @Getter
    private boolean demoMode;
    @Getter
    private boolean sanitizeUnicode;
    @Getter
    private boolean indexing;
    @Getter
    private boolean migrateDataNormalization;

    /**
     * Reads a value as text, also when the file holds a number or boolean (such as a numeric password).
     */
    static Optional<String> text(YamlConfig config, String key) {
        return config.get(key)
                .filter(o -> o instanceof String || o instanceof Number || o instanceof Boolean)
                .map(String::valueOf);
    }

    public void load(IAuxProtect plugin, File file, Supplier<InputStream> streamSupplier) throws IOException {
        this.plugin = plugin;
        this.file = file;
        this.streamSupplier = streamSupplier;
        this.config = new YamlConfig(file, streamSupplier);
        reload();
    }

    public void reload() throws IOException {
        config.load();
        loadKey(plugin);
        this.debug = config.getInt("debug").orElse(0);
        checkforupdates = config.getBoolean("checkforupdates").orElse(true);
        mysql = config.getBoolean("MySQL.use").orElse(false);
        if (mysql) {
            user = text(config, "MySQL.username").orElse("");
            pass = text(config, "MySQL.password").orElse("");
            host = text(config, "MySQL.host").orElse("localhost");
            port = text(config, "MySQL.port").orElse("3306");
            database = text(config, "MySQL.database").orElse("database");
            tablePrefix = text(config, "MySQL.table-prefix").orElse("");
        } else {
            disableVacuum = config.getBoolean("disablevacuum").orElse(false);
        }
        consoleSQL = config.getBoolean("ConsoleSQLCommands").orElse(false);
        if (plugin.getPlatform().getLevel() == PlatformType.Level.SERVER) {
            overrideCommands = config.getBoolean("OverrideCommands").orElse(false);
            inventoryOnWorldChange = config.getBoolean("Actions.inventory.WorldChange").orElse(false);
            posInterval = config.getLong("Actions.pos.Interval").orElse(10000L);
            inventoryInterval = config.getLong("Actions.inventory.Interval").orElse(3600000L);
            inventoryDiffInterval = config.getLong("Actions.inventory.Diff-Interval").orElse(0L);
            moneyInterval = config.getLong("Actions.money.Interval").orElse(60000L);
            // The shipped keys are townbalance/nationbalance; townbank/nationbank are the old names.
            townBankInterval = config.getLong("Actions.townbalance.Interval")
                    .or(() -> config.getLong("Actions.townbank.Interval")).orElse(5000L);
            nationBankInterval = config.getLong("Actions.nationbalance.Interval")
                    .or(() -> config.getLong("Actions.nationbank.Interval")).orElse(5000L);
            logIncrementalPosition = config.getBoolean("Actions.pos.Incremental").orElse(false);
        }
        sanitizeUnicode = config.getBoolean("SanitizeUnicode").orElse(false);
        sessionLogIP = config.getBoolean("Actions.session.LogIP").orElse(true);
        hiddenCommandArguments = config.getStringList("Actions.command.Hide-Arguments")
                .orElse(List.of("login", "l", "log", "register", "reg", "changepassword", "changepass", "cp", "unregister", "2fa", "changepw"));
        skipRowCount = config.getBoolean("SkipRowCount").orElse(false);
        migrationBackupRetentionDays = config.getInt("MigrationBackupRetentionDays").orElse(30);
        skipMigrationBackup = config.getBoolean("SkipMigrationBackup").orElse(false);
        migrationFreeSpaceCheck = config.getBoolean("MigrationFreeSpaceCheck").orElse(true);
        for (EntryAction action : EntryAction.values()) {
            if (!action.exists()) {
                action.setEnabled(false);
                continue;
            }
            if (action == EntryAction.USERNAME) {
                action.setEnabled(true);
                continue;
            }
            boolean enabled = config.getBoolean("Actions." + action.toString().toLowerCase(Locale.ROOT) + ".Enabled").orElse(true);
            boolean priority = config.getBoolean("Actions." + action.toString().toLowerCase(Locale.ROOT) + ".LowestPriority").orElse(false);
            action.setEnabled(enabled);
            action.setLowestpriority(priority);
            config.set("Actions." + action.toString().toLowerCase(Locale.ROOT) + ".Enabled", enabled);
        }

        autoPurgePeriodicity = 0;
        if (config.getBoolean("AutoPurge.Enabled").orElse(false)) {
            String periodicity = config.get("AutoPurge.periodicity").map(String::valueOf).orElse("3d");
            try {
                autoPurgePeriodicity = TimeUtil.stringToMillis(periodicity);
            } catch (NumberFormatException e) {
                plugin.warning("AutoPurge.periodicity '" + periodicity + "' is not a valid time; using 3d.");
                autoPurgePeriodicity = Duration.ofDays(3).toMillis();
            }
        }
        moveTurkishPurgeKeys();
        long autopurgeinterval = getAutoPurgeInterval("default", -1, "default");
        autoPurgeDefaultInterval = autopurgeinterval;
        autoPurgePerTable = false;
        for (Table table : Table.values()) {
            if (table.exists(plugin) && table.canPurge()) {
                long purge = getAutoPurgeInterval("Table." + table.getName(), autopurgeinterval,
                        table == Table.AUXPROTECT_LOOKUPS ? "90d" : "default");
                if (getAutoPurgePeriodicity() > 0 && autopurgeinterval <= 0 && purge > 0
                        && table != Table.AUXPROTECT_LOOKUPS) {
                    autoPurgePerTable = true;
                }
                if (getAutoPurgePeriodicity() > 0) { // Checking here instead of at the beginning allows defaults to be set at first
                    // run
                    table.setAutoPurgeInterval(purge);
                }
            }
        }
        demoMode = config.getBoolean("demomode").orElse(false);
        indexing = config.getBoolean("Indexing").orElse(false);
        migrateDataNormalization = config.getBoolean("MigrateDataNormalization").orElse(false);
        config.save();
    }

    /**
     * Moves purge times stored under a table name with a dotless i to the right key.
     *
     * <p>A Turkish-language Java wrote those keys and obeyed them, so their value wins.
     */
    private void moveTurkishPurgeKeys() {
        for (Table table : Table.values()) {
            String right = "AutoPurge.Table." + table.getName();
            String old = "AutoPurge.Table." + SQLManager.dotless(table.getName());
            if (old.equals(right)) continue;
            Object value = config.get(old).orElse(null);
            if (value == null) continue;
            config.set(right, value);
            config.set(old, null);
        }
    }

    /**
     * The purge interval for one config key, written back as {@code missingDefault} when the key is
     * absent so the shipped value is visible in config.yml.
     */
    private long getAutoPurgeInterval(String table, long autopurgeinterval, String missingDefault) {
        String interval = text(config, "AutoPurge." + table).orElse(null);
        if (interval == null) interval = missingDefault;
        config.set("AutoPurge." + table, interval);
        if (interval.equalsIgnoreCase("off") || interval.equals("-1") || interval.equals("0")) {
            return -1;
        }
        if (interval.equalsIgnoreCase("default") && autopurgeinterval >= Table.MIN_PURGE_INTERVAL) {
            return autopurgeinterval;
        }
        try {
            long time = TimeUtil.stringToMillis(interval);
            if (time >= Table.MIN_PURGE_INTERVAL || time == 0) {
                return time;
            } else {
                plugin.warning("Auto purge interval for '" + table + "' too short: '" + interval + "', min 2w");
            }
        } catch (NumberFormatException e) {
            plugin.warning("Error in config, (AutoPurge." + table + "=" + interval + ")");
        }
        return -1;
    }

    private void loadKey(IAuxProtect plugin) {
        String key = null;
        try (Scanner sc = new Scanner(new File(plugin.getRootDirectory(), "donorkey.txt"))) {
            key = sc.nextLine();
        } catch (Exception ignored) {
        }
        if (key != null) {
            this.key = new KeyUtil(key);
        }

        if (this.key != null) {
            if (this.key.isMalformed()) {
                plugin.info("Invalid donor key");
                return;
            }
            if (isDonor()) {
                plugin.info("Valid donor key!");
                return;
            }
        }
        plugin.info("No donor key");
    }

    public boolean shouldCheckForUpdates() {
        return checkforupdates;
    }

    public boolean isDonor() {
        if (key == null)
            return false;
        return key.isValid();
    }

    public String getKeyHolder() {
        return key.getKeyHolder();
    }

    public void setDebug(int debug) throws IOException {
        // A fresh copy of the file, so edits that were not reloaded yet stay in it.
        YamlConfig onDisk = new YamlConfig(file, streamSupplier).load();
        onDisk.set("debug", debug);
        onDisk.save();
        config.set("debug", debug);
        this.debug = debug;
    }

    public boolean isMySQL() {
        return mysql;
    }

    public String getTablePrefix() {
        if (!mysql) {
            return null;
        }
        return tablePrefix;
    }

    public boolean doLogIncrementalPosition() {
        return logIncrementalPosition;
    }

    public boolean doDisableVacuum() {
        return disableVacuum;
    }

}
