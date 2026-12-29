package dev.heliosares.auxprotect.velocity;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ConsoleCommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import dev.heliosares.auxprotect.AuxProtectVersion;
import dev.heliosares.auxprotect.adapters.message.MessageBuilder;
import dev.heliosares.auxprotect.adapters.message.VelocityMessageBuilder;
import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.adapters.sender.VelocitySenderAdapter;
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
import dev.heliosares.auxprotect.database.MissingDriver;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.StartRefusedException;
import dev.heliosares.auxprotect.utils.StackLog;
import dev.heliosares.auxprotect.utils.StackUtil;
import dev.heliosares.auxprotect.utils.UpdateChecker;
import dev.heliosares.auxprotect.utils.yaml.ConfigSyntaxException;
import dev.kshl.kshlib.exceptions.BusyException;
import dev.kshl.kshlib.function.ConnectionConsumer;
import jakarta.annotation.Nullable;
import lombok.Getter;
import lombok.Setter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

@Plugin(id = "auxprotect", name = "AuxProtect", version = AuxProtectVersion.VERSION, url = "https://github.com/ks-hl/AuxProtect")
public final class AuxProtectVelocity implements IAuxProtect {
    public volatile UpdateChecker.Update update;
    private static final DateTimeFormatter ERROR_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    private static AuxProtectVelocity instance;
    private final APConfig config = new APConfig();
    private final HashMap<UUID, APPlayerVelocity> apPlayers = new HashMap<>();
    final Set<Integer> stackHashHistory = new HashSet<>();
    private static final String COMMAND_ALIAS_OLD = "apb";
    private volatile DatabaseRunnable dbRunnable;
    private final List<ScheduledTask> timers = new CopyOnWriteArrayList<>();
    @Getter
    private volatile SQLManager sqlManager;
    private boolean isShuttingDown;
    private final StackLog stackLog = new StackLog();
    private volatile boolean enabled;
    private final ProxyServer server;
    @Getter
    private final Logger logger;
    private final Path dataDirectory;
    @Setter
    @Getter
    private boolean defaultChatLogging = true;

    @Inject
    public AuxProtectVelocity(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    public static IAuxProtect getInstance() {
        return instance;
    }

    public static String getLabel(Object o) {
        if (o instanceof UUID) {
            return "$" + o;
        }
        if (o instanceof Player player) {
            return getLabel(player.getUniqueId());
        }
        if (o instanceof ConsoleCommandSource) {
            return "#console";
        }
        return "#null";
    }

    @Subscribe
    public void onProxyInitialization(ProxyInitializeEvent event) {

        AuxProtectAPI.setInstance(instance = this);
        enabled = true;
        try {
            config.load(this, new File(this.getDataFolder(), "config.yml"), () -> getResource("config.yml"));
        } catch (ConfigSyntaxException e1) {
            warning(e1.getMessage() + ". AuxProtect is disabled until it is fixed.");
            onProxyShutdown(null);
            return;
        } catch (Exception e1) {
            warning("Failed to load config");
            print(e1);
            onProxyShutdown(null);
            return;
        }
        try {
            Language.load(this);
        } catch (FileNotFoundException e1) {
            warning("Language file not found");
        } catch (Exception e1) {
            warning("Failed to load lang");
            print(e1);
        }

        if (UpdateChecker.isDevelopmentBuild(getPluginVersion())) {
            warning("AuxProtect " + getPluginVersion() + " is a development build. The update checker is disabled.");
        }

        File sqliteFile = null;
        String hostAndPort = null;
        String database = null;
        String user = null;
        String pass = null;
        if (getAPConfig().isMySQL()) {
            hostAndPort = getAPConfig().getHost() + ":" + getAPConfig().getPort();
            database = getAPConfig().getDatabase();
            user = getAPConfig().getUser();
            pass = getAPConfig().getPass();
        } else {
            sqliteFile = new File(getDataFolder(), "database/auxprotect.db");
            if (!sqliteFile.getParentFile().exists()) {
                if (!sqliteFile.getParentFile().mkdirs()) {
                    this.getLogger().severe("Failed to create database directory.");
                    onProxyShutdown(null);
                    return;
                }
            }
            if (!sqliteFile.exists()) {
                try {
                    if (!sqliteFile.createNewFile()) {
                        throw new IOException();
                    }
                } catch (IOException e) {
                    this.getLogger().severe("Failed to create database file.");
                    onProxyShutdown(null);
                    return;
                }
            }
        }
        try {
            sqlManager = new SQLManager(this, hostAndPort, database, getAPConfig().getTablePrefix(), sqliteFile, user, pass);
        } catch (ClassNotFoundException | SQLException | IOException | RuntimeException | LinkageError e) {
            failStart(e);
            return;
        }

        dbRunnable = new DatabaseRunnable(this, sqlManager);

        // Only now: a proxy whose database could not be set up must not keep commands or listeners.
        server.getCommandManager().register(getCommandPrefix(), new APVCommand(this, this.getCommandPrefix()), getCommandAlias(), COMMAND_ALIAS_OLD);
        server.getEventManager().register(this, new APVListener(this));
        if (getAPConfig().shouldCheckForUpdates() && UpdateChecker.isCheckable(getPluginVersion())) {
            timers.add(server.getScheduler().buildTask(this, this::checkForUpdates).delay(20, TimeUnit.SECONDS).repeat(1, TimeUnit.HOURS).schedule());
        }
        timers.add(server.getScheduler().buildTask(this, dbRunnable).repeat(250, TimeUnit.MILLISECONDS).schedule());

        add(new DbEntry("#console", EntryAction.PLUGINLOAD, true, "AuxProtect", ""));

        SQLManager starting = sqlManager;
        runAsync(() -> {
            try {
                starting.init();
                if (!config.isSkipRowCount()) starting.count();
            } catch (Exception | LinkageError e) {
                failStart(e);
            }
        });
    }

    /**
     * Says once why the database cannot be used and shuts AuxProtect down.
     */
    private void failStart(Throwable e) {
        boolean mysql = getAPConfig().isMySQL();
        StartRefusedException refused = StartRefusedException.in(e);
        if (MissingDriver.isCause(e, mysql)) {
            getLogger().severe(mysql
                    ? "AuxProtect cannot use MySQL on this proxy: no MySQL driver (com.mysql.cj.jdbc.Driver) was found, and Velocity does not include one. Install a plugin that provides it, or set MySQL.use to false."
                    : "AuxProtect cannot use SQLite on this proxy: no SQLite driver was found, and Velocity does not include one. Install a plugin that provides it.");
        } else {
            if (refused != null) warning(refused.getMessage());
            else print(e);
            getLogger().severe(mysql
                    ? "Failed to connect to the MySQL database " + getAPConfig().getDatabase() + " at " + getAPConfig().getHost() + ":" + getAPConfig().getPort() + ". Disabling."
                    : "Failed to connect to SQL database. Disabling.");
        }
        onProxyShutdown(null);
    }

    @Subscribe
    public synchronized void onProxyShutdown(ProxyShutdownEvent event) {
        enabled = false;
        isShuttingDown = true;
        server.getEventManager().unregisterListeners(this);
        for (String command : List.of(getCommandPrefix(), getCommandAlias(), COMMAND_ALIAS_OLD)) {
            server.getCommandManager().unregister(command);
        }
        if (dbRunnable != null) {
            if (sqlManager != null && sqlManager.isReady()) {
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
        // Last, because cancelling interrupts a timer that is still writing.
        timers.forEach(ScheduledTask::cancel);
        timers.clear();
        info("Done disabling.");
        AuxProtectAPI.clearInstance(this);
    }

    private void logFinalEntries() {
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
    public boolean isShuttingDown() {
        return isShuttingDown;
    }

    @Override
    public File getDataFolder() {
        return dataDirectory.toFile();
    }

    @Override
    public InputStream getResource(String string) {
        return getClass().getClassLoader().getResourceAsStream(string);
    }

    @Override
    public void info(String string) {
        this.getLogger().info(string);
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

    @Override
    public void warning(String message) {
        getLogger().warning(message);
        logToStackLog("[WARNING] " + message);
    }

    @Override
    public void print(Throwable t) {
        getLogger().log(Level.WARNING, t.getMessage(), t);
        String stack = StackUtil.format(t, 3);
        if (stackHashHistory.add(stack.hashCode())) {
            stack = StackUtil.format(t, 20);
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
        return PlatformType.VELOCITY;
    }

    @Override
    public APConfig getAPConfig() {
        return config;
    }

    @Override
    public void add(DbEntry dbEntry) {
        // An event can still be in flight after a failed start or a shutdown.
        DatabaseRunnable runnable = dbRunnable;
        if (runnable != null) runnable.add(dbEntry);
    }

    @Override
    public void runAsync(Runnable run) {
        server.getScheduler().buildTask(this, run).schedule();
    }

    @Override
    public void runSync(Runnable run) {
        runAsync(run);
    }

    @Override
    public String getCommandPrefix() {
        return "auxprotectvelocity";
    }

    @Override
    public String getCommandAlias() {
        return "apv";
    }

    private void checkForUpdates() {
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
        UpdateChecker.Update previous = update;
        update = newUpdate;
        if (previous != null && previous.version().equals(newUpdate.version())) return;
        tellAboutUpdate(getConsoleSender());
        for (Player player : server.getAllPlayers()) {
            VelocitySenderAdapter sender = new VelocitySenderAdapter(this, player);
            if (APPermission.ADMIN.hasPermission(sender)) tellAboutUpdate(sender);
        }
    }

    /**
     * Tells the sender about the update found by the last check, if any.
     */
    public void tellAboutUpdate(SenderAdapter<?, ?> sender) {
        UpdateChecker.Update local = this.update;
        if (local == null) return;
        if (sender.isConsole()) {
            sender.sendLang(Language.L.UPDATE, getPluginVersion(), local.version(), local.url());
            return;
        }
        runAsync(() -> {
            try {
                if (UpdateNotice.isDismissed(this, sender.getUniqueId(), local.version())) return;
            } catch (Exception e) {
                print(e);
            }
            UpdateNotice.send(this, sender, getPluginVersion(), local);
        });
    }

    @Override
    public VelocitySenderAdapter getConsoleSender() {
        return new VelocitySenderAdapter(this, this.getProxy().getConsoleCommandSource());
    }

    @Nullable
    @Override
    public VelocitySenderAdapter getSenderAdapter(String name) {
        return server.getPlayer(name).map(player -> new VelocitySenderAdapter(this, player)).orElse(null);
    }

    @Override
    public boolean isHooked(String name) {
        // TODO Future implementation
        return false;
    }

    @Override
    public File getRootDirectory() {
        return getDataFolder();
    }

    @Override
    public String getPlatformVersion() {
        return getProxy().getVersion().getVersion();
    }

    @Override
    public String getPluginVersion() {
        return getPlugin().map(plugin -> plugin.getDescription().getVersion().orElse("!blank")).orElse("!plugin not found");
    }

    @Override
    public List<String> getPluginList() {
        return server.getPluginManager().getPlugins().stream()
                .map(container -> container.getDescription().getName().orElse(container.getDescription().getId()) + " "
                        + container.getDescription().getVersion().orElse("unknown") + " (enabled)")
                .collect(Collectors.toList());
    }

    public Optional<PluginContainer> getPlugin() {
        return this.server.getPluginManager().getPlugin("auxprotect");
    }

    @Override
    public APPlayerVelocity getAPPlayer(SenderAdapter<?, ?> sender) {
        if (!(sender.getSender() instanceof Player player)) return null;
        synchronized (apPlayers) {
            return apPlayers.compute(sender.getUniqueId(), (k, apPlayer) -> {
                // Ensures the APPlayer's Player instance is the most recent
                if (apPlayer != null && apPlayer.getPlayer().isActive()) {
                    return apPlayer;
                }
                return new APPlayerVelocity(this, player);
            });
        }
    }

    public void removeOfflineAPPlayers(UUID uuid) {
        synchronized (apPlayers) {
            apPlayers.remove(uuid);
            apPlayers.values().removeIf(apPlayer -> !apPlayer.getPlayer().isActive());
        }
    }

    @Override
    public int queueSize() {
        DatabaseRunnable runnable = dbRunnable;
        return runnable == null ? 0 : runnable.queueSize();
    }

    @Override
    public Set<String> listPlayers() {
        return server.getAllPlayers().stream().map(Player::getUsername).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public void addRemoveEntryListener(Consumer<DbEntry> consumer, boolean add) {
        DatabaseRunnable runnable = dbRunnable;
        if (runnable != null) runnable.addRemoveEntryListener(consumer, add);
    }

    @Override
    public void broadcast(String msg, APPermission node) {
        server.getAllPlayers().stream().filter(player -> player.hasPermission(node.node)).forEach(player -> player.sendMessage(Component.text(msg)));
    }

    @Override
    public boolean doesWorldExist(String world) {
        return false;
    }

    @Override
    public Set<String> getWorlds() {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean isPrimaryThread() {
        return false;
    }

    @Override
    public MessageBuilder getMessageBuilder() {
        return new VelocityMessageBuilder();
    }

    @Override
    public Set<String> getEntityTypes() {
        throw new UnsupportedOperationException();
    }

    @Override
    public Set<String> getItemTypes() {
        throw new UnsupportedOperationException();
    }

    public String formatMoney(double d) {
        if (!Double.isFinite(d) || Double.isNaN(d)) {
            return "$NaN";
        }
        if (Math.abs(d) <= 1E-6) {
            return "$0";
        }

        return "$" + (Math.round(d * 100) / 100.0);
    }

    public ProxyServer getProxy() {
        return server;
    }

    public static String toString(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @Override
    public boolean isPrivate() {
        return false;
    }
}
