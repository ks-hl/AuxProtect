package dev.heliosares.auxprotect.spigot;

import dev.heliosares.auxprotect.adapters.message.MessageBuilder;
import dev.heliosares.auxprotect.adapters.message.SpigotMessageBuilder;
import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.adapters.sender.SpigotSenderAdapter;
import dev.heliosares.auxprotect.api.AuxProtectAPI;
import dev.heliosares.auxprotect.core.APConfig;
import dev.heliosares.auxprotect.core.APPermission;
import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.core.PlatformType;
import dev.heliosares.auxprotect.core.UpdateNotice;
import dev.heliosares.auxprotect.database.DatabaseRunnable;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.SpigotDatabaseRunnable;
import dev.heliosares.auxprotect.database.SpigotSQLManager;
import dev.heliosares.auxprotect.database.StartRefusedException;
import dev.heliosares.auxprotect.database.Table;
import dev.heliosares.auxprotect.spigot.commands.ClaimInvCommand;
import dev.heliosares.auxprotect.spigot.listeners.AuctionHouseListener;
import dev.heliosares.auxprotect.spigot.listeners.ChestShopListener;
import dev.heliosares.auxprotect.spigot.listeners.CommandListener;
import dev.heliosares.auxprotect.spigot.listeners.CoreProtectListener;
import dev.heliosares.auxprotect.spigot.listeners.EconomyShopGUIListener;
import dev.heliosares.auxprotect.spigot.listeners.EntityListener;
import dev.heliosares.auxprotect.spigot.listeners.EssentialsListener;
import dev.heliosares.auxprotect.spigot.listeners.ExcellentCratesListener;
import dev.heliosares.auxprotect.spigot.listeners.InventoryListener;
import dev.heliosares.auxprotect.spigot.listeners.JobsListener;
import dev.heliosares.auxprotect.spigot.listeners.LootDispenseListener;
import dev.heliosares.auxprotect.spigot.listeners.MountListener;
import dev.heliosares.auxprotect.spigot.listeners.PaneListener;
import dev.heliosares.auxprotect.spigot.listeners.PlayerAuctionsListener;
import dev.heliosares.auxprotect.spigot.listeners.PlayerListener;
import dev.heliosares.auxprotect.spigot.listeners.ProjectileListener;
import dev.heliosares.auxprotect.spigot.listeners.ShopGUIPlusListener;
import dev.heliosares.auxprotect.spigot.listeners.WorldListener;
import dev.heliosares.auxprotect.spigot.scheduler.TaskScheduler;
import dev.heliosares.auxprotect.spigot.scheduler.TaskSchedulers;
import dev.heliosares.auxprotect.towny.TownyListener;
import dev.heliosares.auxprotect.towny.TownyManager;
import dev.heliosares.auxprotect.utils.MinecraftVersion;
import dev.heliosares.auxprotect.utils.Pane;
import dev.heliosares.auxprotect.utils.StackLog;
import dev.heliosares.auxprotect.utils.StackUtil;
import dev.heliosares.auxprotect.utils.UpdateChecker;
import dev.heliosares.auxprotect.utils.yaml.ConfigSyntaxException;
import dev.kshl.kshlib.exceptions.BusyException;
import dev.kshl.kshlib.function.ConnectionConsumer;
import jakarta.annotation.Nullable;
import lombok.Getter;
import lombok.Setter;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.stream.Collectors;

public class AuxProtectSpigot extends JavaPlugin implements IAuxProtect {
    public static final char BLOCK = 9608;
    private static final DateTimeFormatter ERROR_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    @Getter
    private static AuxProtectSpigot instance;
    private static SpigotSQLManager sqlManager;
    private final APConfig config = new APConfig();
    private final Set<String> hooks = new HashSet<>();
    private final HashMap<UUID, APPlayerSpigot> apPlayers = new HashMap<>();
    final Set<Integer> stackHashHistory = ConcurrentHashMap.newKeySet();
    public volatile UpdateChecker.Update update;
    private DatabaseRunnable dbRunnable;
    long lastCheckedForUpdate;
    private Economy econ;
    @Getter
    private ClaimInvCommand claiminvcommand;
    @Getter
    private APSCommand apcommand;
    private boolean isShuttingDown;
    private final StackLog stackLog = new StackLog();
    @Setter
    @Getter
    private boolean defaultChatLogging = true;
    @Getter
    private TaskScheduler taskScheduler;

    public static String getLabel(Object o) {
        if (o == null) {
            return "#null";
        }
        if (o instanceof UUID) {
            return "$" + o;
        }
        if (o instanceof Player) {
            return "$" + ((Player) o).getUniqueId();
        }
        if (o instanceof Entity) {
            return "#" + ((Entity) o).getType().name().toLowerCase(Locale.ROOT);
        }
        if (o instanceof Container) {
            return "#" + ((Container) o).getBlock().getType().toString().toLowerCase(Locale.ROOT);
        }
        if (o instanceof Block) {
            return "#" + ((Block) o).getType().toString().toLowerCase(Locale.ROOT);
        }
        if (o instanceof Material) {
            return o.toString().toLowerCase(Locale.ROOT);
        }
        return "#null";
    }

    protected APSCommand createAPSCommand() {
        return new APSCommand(this);
    }

    @Override
    public void onEnable() {
        taskScheduler = TaskSchedulers.create(this);
        AuxProtectAPI.setInstance(instance = this);
        if (taskScheduler.isFolia()) {
            info("Using Folia schedulers");
        }
        getServer().getServicesManager().register(IAuxProtect.class, this, this, ServicePriority.Normal);
        this.saveDefaultConfig();

        try {
            config.load(this, new File(this.getRootDirectory(), "config.yml"), () -> getResource("config.yml"));
        } catch (ConfigSyntaxException e1) {
            warning(e1.getMessage() + ". AuxProtect is disabled until it is fixed.");
            setEnabled(false);
            return;
        } catch (IOException e1) {
            warning("Failed to load config");
            print(e1);
        }

        try {
            Language.load(this);
        } catch (FileNotFoundException e1) {
            warning("Language file not found");
        } catch (IOException e1) {
            warning("Failed to load lang");
            print(e1);
        }

        if (UpdateChecker.isDevelopmentBuild(getDescription().getVersion())) {
            warning("AuxProtect " + getDescription().getVersion() + " is a development build. The update checker is disabled.");
        }

        debug("Compatibility version: " + MinecraftVersion.current(), 1);

        String user = null;
        String pass = null;
        File sqliteFile = null;
        if (getAPConfig().isMySQL()) {
            user = getAPConfig().getUser();
            pass = getAPConfig().getPass();
        } else {
            sqliteFile = new File(getDataFolder(), "database/auxprotect.db");
            if (!sqliteFile.getParentFile().exists()) {
                if (!sqliteFile.getParentFile().mkdirs()) {
                    this.getLogger().severe("Failed to create database directory. Disabling");
                    this.setEnabled(false);
                    return;
                }
            }
            if (!sqliteFile.exists()) {
                try {
                    if (!sqliteFile.createNewFile()) {
                        throw new IOException();
                    }
                } catch (IOException e) {
                    this.getLogger().severe("Failed to create database file. Disabling");
                    this.setEnabled(false);
                    return;
                }
            }
        }

        try {
            sqlManager = newSQLManager(getAPConfig().getHost() + ":" + getAPConfig().getPort(), getAPConfig().getDatabase(), getAPConfig().getTablePrefix(), sqliteFile, user, pass);
        } catch (ClassNotFoundException e) {
            warning("No driver for SQL found. Disabling");
            setEnabled(false);
            throw new RuntimeException(e);
        } catch (SQLException | IOException e) {
            warning("Failed to create database instance");
            setEnabled(false);
            throw new RuntimeException(e);
        }

        taskScheduler.runAsync(this::initDatabase);

        dbRunnable = new SpigotDatabaseRunnable(this, sqlManager);
        taskScheduler.runAsyncTimer(dbRunnable, 60, 5);

        getServer().getPluginManager().registerEvents(new ProjectileListener(this), this);
        getServer().getPluginManager().registerEvents(new EntityListener(this), this);
        getServer().getPluginManager().registerEvents(new InventoryListener(this), this);
        getServer().getPluginManager().registerEvents(new PlayerListener(this), this);
        getServer().getPluginManager().registerEvents(new PaneListener(this), this);
        getServer().getPluginManager().registerEvents(new WorldListener(this), this);
        getServer().getPluginManager().registerEvents(new CommandListener(this), this);
        registerIfPresent("org.bukkit.event.entity.EntityMountEvent", () -> new MountListener(this));
        registerIfPresent("org.bukkit.event.block.BlockDispenseLootEvent", () -> new LootDispenseListener(this));
        if (taskScheduler.isFolia()) {
            getServer().getPluginManager().registerEvents(TaskSchedulers.createFoliaRespawnListener(this), this);
        }

        // this feels cursed to run setupEconomy() like this...
        Telemetry.reportHook(this, "Vault", setupEconomy());

        if (!hook(() -> new ShopGUIPlusListener(this), "ShopGuiPlus")) {
            EntryAction.SHOP_SGP.setEnabled(false);
        }
        if (!hook(() -> new EconomyShopGUIListener(this), "EconomyShopGUI", "EconomyShopGUI-Premium")) {
            EntryAction.SHOP_ESG.setEnabled(false);
        }
        if (!hook(() -> new ChestShopListener(this), "ChestShop")) {
            EntryAction.SHOP_CS.setEnabled(false);
        }

        boolean auctionHook = hook(() -> new AuctionHouseListener(this), "AuctionHouse");
        if (hook(() -> new PlayerAuctionsListener(this), "PlayerAuctions")) auctionHook = true;
        if (!auctionHook) {
            EntryAction.AUCTIONBUY.setEnabled(false);
            EntryAction.AUCTIONLIST.setEnabled(false);
        }
        if (!hook(() -> new JobsListener(this), "Jobs")) {
            EntryAction.JOBS.setEnabled(false);
        }
        if (!hook(() -> new EssentialsListener(this), "Essentials")) {
            EntryAction.PAY.setEnabled(false);
        }
        if (!hook(() -> new TownyListener(this), "Towny")) {
            for (EntryAction action : EntryAction.values()) {
                if (action.getTable() == Table.AUXPROTECT_TOWNY) {
                    action.setEnabled(false);
                }
            }
            EntryAction.TOWNYNAME.setEnabled(false);
        }
        if (!hook(() -> new ExcellentCratesListener(this), "ExcellentCrates")) {
            EntryAction.CRATEOPEN.setEnabled(false);
            EntryAction.CRATEREWARD.setEnabled(false);
        }
        if (!hook(() -> new CoreProtectListener(this), "CoreProtect")) {
            EntryAction.ROLLBACK.setEnabled(false);
            EntryAction.RESTORE.setEnabled(false);
        }

        Objects.requireNonNull(this.getCommand("claiminv")).setExecutor(claiminvcommand = new ClaimInvCommand(this));
        Objects.requireNonNull(this.getCommand("auxprotect")).setExecutor((apcommand = createAPSCommand()));
        Objects.requireNonNull(this.getCommand("auxprotect")).setTabCompleter(apcommand);

        taskScheduler.runGlobalLater(() -> {
            checkcommand("auxprotect");
            checkcommand(getCommandAlias());
            checkcommand("claiminv");
        }, 60);

        if (!isPrivate()) {
            EntryAction.ALERT.setEnabled(false);
            EntryAction.CENSOR.setEnabled(false);
            EntryAction.IGNOREABANDONED.setEnabled(false);
            EntryAction.VEIN.setEnabled(false);
        }

        // This is a patch for when reloading the plugin, online players will receive
        // immediate periodic logs
        for (Player player : Bukkit.getOnlinePlayers()) {
            this.getAPPlayer(player).logHotbarSlot();
            PlayerListener.logLogin(this, player);
            if (taskScheduler.isFolia()) {
                startPlayerTasks(player);
            }
        }

        if (taskScheduler.isFolia()) {
            // The per-player timers start on each player's own scheduler in startPlayerTasks.
            taskScheduler.runAsyncTimer(this::logMigrationStatus, 40, 20);
        } else {
            ReentrantLock playerTickLock = new ReentrantLock();
            taskScheduler.runAsyncTimer(() -> {
                if (!isEnabled() || sqlManager == null || !sqlManager.isConnected()) {
                    return;
                }
                if (!playerTickLock.tryLock()) return;
                try {
                    for (Player player : getServer().getOnlinePlayers()) {
                        tickPlayer(player);
                    }
                } finally {
                    playerTickLock.unlock();
                }
            }, 40, 4);
            AtomicBoolean running = new AtomicBoolean();
            taskScheduler.runAsyncTimer(() -> {
                if (!isEnabled() || sqlManager == null) return;
                logMigrationStatus();

                if (running.get() || !sqlManager.isConnected()) return;
                running.set(true);
                try {
                    List<APPlayerSpigot> players;
                    // Make a new list to not tie up other calls to apPlayers
                    synchronized (apPlayers) {
                        players = new ArrayList<>(apPlayers.values());
                    }
                    for (APPlayerSpigot apPlayer : players) {
                        if (!apPlayer.getPlayer().isOnline()) {
                            continue;
                        }
                        tickDiffInventory(apPlayer);
                    }
                } finally {
                    running.set(false);
                }
            }, 40, 20);
        }

        // Towny balances are polled once for the server, not per player; on Paper this was already off the main thread.
        taskScheduler.runAsyncTimer(() -> {
            if (!isEnabled() || sqlManager == null || !sqlManager.isReady()) return;
            TownyManager towny = getTownyManager();
            if (towny != null) towny.run();
        }, 40, 4);

        taskScheduler.runAsyncTimer(this::checkForUpdates, 20, 10 * 20);

        dbRunnable.add(new DbEntry("#console", EntryAction.PLUGINLOAD, true, "AuxProtect", ""));
    }

    /**
     * Starts the periodic per-player timers on the player's own scheduler; Folia only.
     */
    public void startPlayerTasks(Player player) {
        taskScheduler.runForTimer(player, () -> {
            if (!isEnabled() || sqlManager == null || !sqlManager.isConnected()) return;
            tickPlayer(player);
        }, 40, 4);
        taskScheduler.runForTimer(player, () -> {
            if (!isEnabled() || sqlManager == null || !sqlManager.isConnected()) return;
            APPlayerSpigot apPlayer = getAPPlayer(player);
            if (!apPlayer.getPlayer().isOnline()) return;
            tickDiffInventory(apPlayer);
        }, 40, 20);
    }

    private void tickPlayer(Player player) {
        if (!player.isOnline()) return;
        try {
            periodicPlayerTick(getAPPlayer(player));
        } catch (Throwable t) {
            warning("An error occurred processing player tick for " + player.getName());
            print(t);
        }
    }

    private void tickDiffInventory(APPlayerSpigot apPlayer) {
        if (config.getInventoryDiffInterval() > 0) {
            if (System.currentTimeMillis() - apPlayer.lastLoggedInventoryDiff >= config.getInventoryDiffInterval()) {
                apPlayer.tickDiffInventory();
            }
        }
    }

    /**
     * Registers a listener only when this server has the event class its handlers need.
     */
    private void registerIfPresent(String eventClassName, Supplier<Listener> listener) {
        try {
            Class.forName(eventClassName);
        } catch (ClassNotFoundException e) {
            info("Not logging events of " + eventClassName.substring(eventClassName.lastIndexOf('.') + 1)
                    + ": this server version does not have it.");
            return;
        }
        getServer().getPluginManager().registerEvents(listener.get(), this);
    }

    private String lastMigrationStatus;
    private long lastMigrationStatusTime;

    private synchronized void logMigrationStatus() {
        if (sqlManager == null) return;
        String migrationStatus = sqlManager.getMigrationStatus();
        if (migrationStatus == null) {
            lastMigrationStatus = null;
            return;
        }
        long now = System.currentTimeMillis();
        if (!migrationStatus.equals(lastMigrationStatus) || now - lastMigrationStatusTime >= 30_000L) {
            lastMigrationStatus = migrationStatus;
            lastMigrationStatusTime = now;
            info(migrationStatus);
        }
    }

    private void checkForUpdates() {
        // A development build never asks for updates, whatever the config says.
        if (!UpdateChecker.isCheckable(getPluginVersion())) return;
        if (config.shouldCheckForUpdates() && System.currentTimeMillis() - lastCheckedForUpdate > 1000 * 60 * 60) {
            lastCheckedForUpdate = System.currentTimeMillis();
            debug("Checking for updates...", 1);
            Optional<UpdateChecker.Update> found;
            try {
                found = UpdateChecker.check(getPluginVersion());
            } catch (IOException e) {
                debug("Update check failed: " + e, 1);
                return;
            }
            if (found.isEmpty()) {
                update = null;
                return;
            }
            UpdateChecker.Update newUpdate = found.get();
            debug("New Version: " + newUpdate.version() + " Current Version: " + getPluginVersion(), 1);
            boolean announce = update == null || !update.version().equals(newUpdate.version());
            update = newUpdate;
            if (announce) {
                for (Player player : Bukkit.getOnlinePlayers()) {
                    if (APPermission.ADMIN.hasPermission(new SpigotSenderAdapter(AuxProtectSpigot.this, player))) {
                        AuxProtectSpigot.this.tellAboutUpdate(player);
                    }
                }
                AuxProtectSpigot.this.tellAboutUpdate(Bukkit.getConsoleSender());
            }
        }
    }

    private void checkcommand(String commandlbl) {
        PluginCommand command = getCommand(commandlbl);
        if (command == null || !command.getPlugin().equals(AuxProtectSpigot.this)) {
            String output = "Command '" + commandlbl + "' taken by ";
            if (command == null) {
                output += "an unknown plugin.";
            } else {
                output += command.getPlugin().getName() + ".";
            }
            warning(output);
            if (config.isOverrideCommands()) {
                warning("Attempting to re-register tab completer.");
                Objects.requireNonNull(getCommand("auxprotect")).setTabCompleter(apcommand);
                Objects.requireNonNull(getCommand(getCommandAlias())).setTabCompleter(apcommand);
            } else {
                warning("If this is causing issues, try enabling 'OverrideCommands' in the config.");
            }

        }
    }

    protected SpigotSQLManager newSQLManager(String hostAndPort, String database, String tablePrefix, File sqliteFile, String user, String pass) throws ClassNotFoundException, SQLException, IOException {
        return new SpigotSQLManager(this, hostAndPort, database, tablePrefix, sqliteFile, user, pass);
    }

    protected void periodicPlayerTick(APPlayerSpigot apPlayer) {
        if (!apPlayer.getPlayer().isOnline()) {
            debug(apPlayer.getPlayer().getName() + " not online");
            return;
        }

        if (config.getInventoryInterval() > 0) {
            if (System.currentTimeMillis() - apPlayer.lastLoggedInventory >= config.getInventoryInterval()) {
                apPlayer.logInventory("periodic");
            }
        }

        if (config.getMoneyInterval() > 0) {
            if (System.currentTimeMillis() - apPlayer.lastLoggedMoney >= config.getMoneyInterval()) {
                if (taskScheduler.isFolia() && getEconomy() != null) {
                    // On Folia this tick runs on the player's region thread and an economy plugin's balance lookup may block, so it runs async.
                    apPlayer.lastLoggedMoney = System.currentTimeMillis();
                    Player player = apPlayer.getPlayer();
                    Location at = player.getLocation();
                    taskScheduler.runAsync(() -> PlayerListener.logMoney(AuxProtectSpigot.this, player, "periodic", at));
                } else {
                    PlayerListener.logMoney(AuxProtectSpigot.this, apPlayer.getPlayer(), "periodic");
                }
            }
        }

        if (config.getPosInterval() > 0) {
            if (apPlayer.lastMoved > apPlayer.lastLoggedPos && System.currentTimeMillis() - apPlayer.lastLoggedPos >= config.getPosInterval()) {
                apPlayer.logPos(apPlayer.getPlayer().getLocation());
            } else if (config.doLogIncrementalPosition()) {
                apPlayer.tickDiffPos();
            }
        }

        if (System.currentTimeMillis() - apPlayer.lastCheckedMovement >= 1000) {
            apPlayer.lastCheckedMovement = System.currentTimeMillis();
            apPlayer.move();
        }
    }

    protected void initDatabase() {
        try {
            sqlManager.init();
            if (!config.isSkipRowCount()) sqlManager.count();
        } catch (Exception e) {
            StartRefusedException refused = StartRefusedException.in(e);
            if (refused != null) warning(refused.getMessage());
            else print(e);
            String msg = getAPConfig().isMySQL()
                    ? "Failed to connect to the MySQL database " + getAPConfig().getDatabase() + " at " + getAPConfig().getHost() + ":" + getAPConfig().getPort() + ". Disabling."
                    : "Failed to connect to SQL database. Disabling.";
            getLogger().severe(msg);
            setEnabled(false);
            return;
        }

        long lastloaded = 0;
        try {
            lastloaded = sqlManager.getLast(SQLManager.LastKeys.TELEMETRY);
        } catch (SQLException | BusyException ignored) {
        }
        long delay = 15 * 20;
        if (System.currentTimeMillis() - lastloaded > 1000 * 60 * 60) {
            debug("Initializing telemetry. THIS MESSAGE WILL DISPLAY REGARDLESS OF WHETHER BSTATS CONFIG IS ENABLED. THIS DOES NOT INHERENTLY MEAN ITS ENABLED", 3);
        } else {
            debug("Delaying telemetry initialization to avoid rate-limiting. THIS MESSAGE WILL DISPLAY REGARDLESS OF WHETHER BSTATS CONFIG IS ENABLED. THIS DOES NOT INHERENTLY MEAN ITS ENABLED", 3);
            delay = (1000 * 60 * 60 - (System.currentTimeMillis() - lastloaded)) / 50;
        }

        taskScheduler.runGlobalLater(() -> Telemetry.init(AuxProtectSpigot.this, 14232), delay);

    }

    private boolean hook(Supplier<Listener> listener, String... names) {
        boolean hook;
        try {
            Plugin plugin = null;
            for (String name : names) {
                plugin = getPlugin(name);
                if (plugin != null) {
                    break;
                }
            }
            hook = plugin != null && plugin.isEnabled();
            if (hook) {
                getServer().getPluginManager().registerEvents(listener.get(), this);
                hooks.add(plugin.getName());
            }
        } catch (Exception e) {
            warning("Exception while hooking " + names[0]);
            print(e);
            hook = false;
        }
        Telemetry.reportHook(this, names[0], hook);
        return hook;
    }

    public boolean isHooked(String name) {
        return hooks.contains(name);
    }

    private Plugin getPlugin(String name) {
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
            if (plugin.getName().equalsIgnoreCase(name)) {
                return plugin;
            }
        }
        return null;
    }

    protected APPlayerSpigot newAPPlayer(Player player) {
        return new APPlayerSpigot(this, player);
    }

    public APPlayerSpigot getAPPlayer(Player player) {
        synchronized (apPlayers) {
            return apPlayers.compute(player.getUniqueId(), (k, apPlayer) -> {
                // Ensures the APPlayer's Player instance is the most recent
                if (apPlayer != null && apPlayer.getPlayer().isOnline()) {
                    return apPlayer;
                }
                return newAPPlayer(player);
            });
        }
    }

    public void removeOfflineAPPlayers(Player player) {
        synchronized (apPlayers) {
            apPlayers.remove(player.getUniqueId());
            apPlayers.values().removeIf(apPlayer -> !apPlayer.getPlayer().isOnline());
        }
    }

    public void tellAboutUpdate(CommandSender sender) {
        UpdateChecker.Update local = this.update;
        if (local == null) return;
        SpigotSenderAdapter adapter = new SpigotSenderAdapter(this, sender);
        if (!(sender instanceof Player player)) {
            adapter.sendLang(Language.L.UPDATE, getPluginVersion(), local.version(), local.url());
            return;
        }
        // The dismissal lookup reads the database, so it never runs on the main thread.
        runAsync(() -> {
            try {
                if (UpdateNotice.isDismissed(this, player.getUniqueId(), local.version())) return;
            } catch (Exception e) {
                print(e);
            }
            UpdateNotice.send(this, adapter, getPluginVersion(), local);
        });
    }

    private void logFinalEntries() {
        // The server fires no quit event for a plugin that is already disabled.
        for (Player player : Bukkit.getOnlinePlayers()) {
            try {
                PlayerListener.logLogout(this, player);
            } catch (Throwable t) {
                warning("Could not log the logout of " + player.getName());
                print(t);
            }
        }
        dbRunnable.add(new DbEntry("#console", EntryAction.PLUGINLOAD, false, "AuxProtect", ""));
        try {
            info("Logging final entries... (If you are reloading the plugin, this may cause lag)");
            sqlManager.markAsShuttingDown();
            sqlManager.execute((ConnectionConsumer) connection -> dbRunnable.run(true), 30000L);
            int left = dbRunnable.queueSize();
            if (left > 0) warning(left + " queued entries could not be written before shutdown and were lost.");
        } catch (BusyException e) {
            warning("Database busy, " + dbRunnable.queueSize() + " queued entries were lost.");
        } catch (SQLException | RuntimeException e) {
            warning("Error while logging final entries, " + dbRunnable.queueSize() + " queued entries were lost.");
            print(e);
        }
    }

    @Override
    public void onDisable() {
        // The claim-menu save in Pane.shutdown() writes on this thread, which KshLib refuses until shutdown is marked.
        if (sqlManager != null) sqlManager.markAsShuttingDown();
        Pane.shutdown();
        isShuttingDown = true;
        if (dbRunnable != null) {
            if (sqlManager.isReady()) {
                logFinalEntries();
            } else if (dbRunnable.queueSize() > 0) {
                warning("The database never became ready; " + dbRunnable.queueSize() + " queued entries were lost.");
            }
            dbRunnable = null;
        }
        if (sqlManager != null) {
            sqlManager.close();
            sqlManager = null;
        }
        if (taskScheduler != null) {
            taskScheduler.cancelAll();
        }
        info("Done disabling.");
        getServer().getServicesManager().unregisterAll(this);
        AuxProtectAPI.clearInstance(this);
    }

    @Override
    public boolean isShuttingDown() {
        return isShuttingDown;
    }

    private boolean setupEconomy() {
        if (getServer().getPluginManager().getPlugin("Vault") == null) {
            return false;
        }
        RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
        if (rsp == null) {
            return false;
        }
        econ = rsp.getProvider();
        return true;
    }

    @Override
    public boolean doesWorldExist(String world) {
        return world != null && Bukkit.getWorld(world) != null;
    }

    @Override
    public Set<String> getWorlds() {
        return Bukkit.getWorlds().stream().map(World::getName).collect(Collectors.toSet());
    }

    @Override
    public boolean isPrimaryThread() {
        return Bukkit.isPrimaryThread();
    }

    @Override
    public MessageBuilder getMessageBuilder() {
        return new SpigotMessageBuilder();
    }

    @Override
    public Set<String> getEntityTypes() {
        return Arrays.stream(EntityType.values()).map(EntityType::toString).collect(Collectors.toSet());
    }

    @Override
    public Set<String> getItemTypes() {
        return Arrays.stream(Material.values()).map(Material::toString).collect(Collectors.toSet());
    }

    @Override
    public boolean isPrivate() {
        return false;
    }

    @Override
    public void info(String string) {
        string = ChatColor.stripColor(string);
        this.getLogger().info(string);
        logToStackLog("[INFO] " + string);
    }

    @Override
    public void debug(String string) {
        debug(string, 1);
    }

    @Override
    public void debug(String string, int verbosity) {
        if (getAPConfig().getDebug() >= verbosity) {
            this.info("DEBUG" + verbosity + ": " + string);
        }
    }

    public SpigotSQLManager getSqlManager() {
        return sqlManager;
    }

    public Economy getEconomy() {
        return econ;
    }

    @Override
    public void warning(String message) {
        getLogger().warning(message);
        logToStackLog("[WARNING] " + message);
    }

    @Override
    public void print(Throwable t) {
        getLogger().log(Level.WARNING, t.getMessage(), t);
        String stack = StackUtil.format(t, Integer.MAX_VALUE);
        if (!stackHashHistory.add(stack.hashCode())) {
            stack = StackUtil.format(t, 3);
        }
        logToStackLog(stack);
    }

    private void logToStackLog(String msg) {
        stackLog.add("[" + LocalDateTime.now().format(ERROR_TIME_FORMAT) + "] " + msg);
    }

    @Override
    public String getStackLog() {
        return stackLog.toString();
    }

    @Override
    public PlatformType getPlatform() {
        return PlatformType.SPIGOT;
    }

    public APConfig getAPConfig() {
        return config;
    }

    @Override
    public void add(DbEntry entry) {
        dbRunnable.add(entry);
    }

    @Override
    public void runAsync(Runnable run) {
        taskScheduler.runAsync(run);
    }

    @Override
    public void runSync(Runnable run) {
        taskScheduler.runGlobal(run);
    }

    public int queueSize() {
        return dbRunnable.queueSize();
    }

    @Override
    public String getCommandPrefix() {
        return "auxprotect";
    }

    @Override
    public SpigotSenderAdapter getConsoleSender() {
        return new SpigotSenderAdapter(this, this.getServer().getConsoleSender());
    }

    @Nullable
    @Override
    public SpigotSenderAdapter getSenderAdapter(String name) {
        Player target = getServer().getPlayer(name);
        if (target == null) return null;
        return new SpigotSenderAdapter(this, target);
    }

    @Override
    public File getRootDirectory() {
        return getDataFolder();
    }

    @Override
    public String getPlatformVersion() {
        return getServer().getVersion();
    }

    @Override
    public String getPluginVersion() {
        return this.getDescription().getVersion();
    }

    @Override
    public List<String> getPluginList() {
        return Arrays.stream(Bukkit.getPluginManager().getPlugins())
                .map(plugin -> plugin.getName() + " " + plugin.getDescription().getVersion()
                        + (plugin.isEnabled() ? " (enabled)" : " (disabled)"))
                .collect(Collectors.toList());
    }

    @Override
    public APPlayerSpigot getAPPlayer(SenderAdapter<?, ?> sender) {
        if (!(sender.getSender() instanceof Player player)) return null;
        return getAPPlayer(player);
    }

    @Override
    public String formatMoney(double amount) {
        if (econ != null) return econ.format(amount);

        if (!Double.isFinite(amount) || Double.isNaN(amount)) {
            return "$NaN";
        }
        if (Math.abs(amount) <= 1E-6) {
            return "$0";
        }

        return "$" + (Math.round(amount * 100) / 100.0);
    }

    @Override
    public Set<String> listPlayers() {
        return getServer().getOnlinePlayers().stream().map(Player::getName).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public void addRemoveEntryListener(Consumer<DbEntry> consumer, boolean add) {
        dbRunnable.addRemoveEntryListener(consumer, add);
    }

    @Override
    public void broadcast(String msg, APPermission node) {
        // Bukkit.broadcast only reaches players subscribed to the permission, which leaves out operators.
        List<CommandSender> receivers = new ArrayList<>(Bukkit.getOnlinePlayers());
        receivers.add(Bukkit.getConsoleSender());
        for (CommandSender receiver : receivers) {
            if (receiver.hasPermission(node.node)) receiver.sendMessage(msg);
        }
    }

    @Override
    public String getCommandAlias() {
        return "ap";
    }

    public TownyManager getTownyManager() {
        return getSqlManager().getTownyManager();
    }

}
