package dev.heliosares.auxprotect.utils;

import dev.heliosares.auxprotect.adapters.message.ClickEvent;
import dev.heliosares.auxprotect.adapters.message.GenericComponent;
import dev.heliosares.auxprotect.adapters.message.MessageBuilder;
import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.api.AuxProtectAPI;
import dev.heliosares.auxprotect.core.APConfig;
import dev.heliosares.auxprotect.core.APPermission;
import dev.heliosares.auxprotect.core.APPlayer;
import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.PlatformType;
import dev.heliosares.auxprotect.database.DatabaseRunnable;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.kshl.kshlib.exceptions.BusyException;
import jakarta.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public class TestPlugin implements IAuxProtect, AutoCloseable {
    private final File dataFolder;
    private final SQLManager sql;
    private final APConfig apConfig;
    private final DatabaseRunnable dbRunnable;
    private final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(10);
    private StackLog stackLog = new StackLog();
    private final RecordingMessageBuilder messageBuilder = new RecordingMessageBuilder();

    public TestPlugin(String hostAndPort, String database, String prefix, File sqliteFile, String user, String pass) throws ClassNotFoundException, SQLException, BusyException, IOException {
        this(hostAndPort, database, prefix, sqliteFile, user, pass, "");
    }

    /**
     * Writes {@code extraConfig} after the default config, so a test can switch on support keys.
     */
    public TestPlugin(String hostAndPort, String database, String prefix, File sqliteFile, String user, String pass, String extraConfig) throws ClassNotFoundException, SQLException, BusyException, IOException {
        dataFolder = Files.createTempDirectory("auxprotect-test-").toFile();
        SQLManager createdSql = null;
        boolean apiInstanceSet = false;
        try {
            AuxProtectAPI.setInstance(this);
            apiInstanceSet = true;

            File configFile = new File(dataFolder, "config.yml");
            Files.writeString(configFile.toPath(), "Indexing: true\n" + extraConfig);
            APConfig createdConfig = new APConfig();
            apConfig = createdConfig;
            createdConfig.load(this, configFile, null);

            File databaseFile = sqliteFile == null ? new File(dataFolder, "database.db") : sqliteFile;
            // ConnectionManager opens SQLite whenever it is given a file, so the MySQL path must
            // pass null; the file only exists for the SQLite branch.
            createdSql = new SQLManager(this, hostAndPort, database, prefix,
                    hostAndPort == null ? databaseFile : null, user, pass);
            sql = createdSql;
            createdSql.init();

            DatabaseRunnable createdDbRunnable = new DatabaseRunnable(this, createdSql);
            executor.scheduleAtFixedRate(createdDbRunnable, 50, 50, TimeUnit.MILLISECONDS);
            dbRunnable = createdDbRunnable;
        } catch (IOException | SQLException | ClassNotFoundException | RuntimeException | Error e) {
            executor.shutdownNow();
            if (createdSql != null) createdSql.close();
            if (apiInstanceSet) AuxProtectAPI.clearInstance(this);
            deleteDataFolder();
            throw e;
        }
    }

    /**
     * Flushes the async entry queue so tests can assert without sleeping.
     */
    public void drain() {
        dbRunnable.run(false);
    }

    /**
     * Runs the shutdown flush (forced) once.
     */
    public void drainForShutdown() {
        dbRunnable.run(true);
    }

    /**
     * Stops the periodic queue drain so a test can inspect the queue without racing it.
     */
    public void pauseQueue() {
        executor.shutdownNow();
    }

    @Override
    public void close() {
        executor.shutdownNow();
        sql.close();
        AuxProtectAPI.clearInstance(this);
        deleteDataFolder();
    }

    private void deleteDataFolder() {
        try (var paths = Files.walk(dataFolder.toPath())) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }

    @Override
    public File getDataFolder() {
        return dataFolder;
    }

    @Override
    public InputStream getResource(String string) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void info(String msg) {
        System.out.println(msg);
    }

    @Override
    public void debug(String msg) {
        info("[DEBUG] " + msg);
    }

    @Override
    public void debug(String msg, int verb) {
        debug(msg);
    }

    @Override
    public void warning(String msg) {
        System.err.println(msg);
    }

    @Override
    public void print(Throwable t) {
        t.printStackTrace();
    }

    @Override
    public PlatformType getPlatform() {
        return PlatformType.SPIGOT;
    }

    @Override
    public SQLManager getSqlManager() {
        return sql;
    }

    @Override
    public APConfig getAPConfig() {
        return apConfig;
    }

    @Override
    public void add(DbEntry dbEntry) {
        dbRunnable.add(dbEntry);
    }

    @Override
    public void runAsync(Runnable run) {
        executor.submit(run);
    }

    @Override
    public void runSync(Runnable runnable) {
        runnable.run();
    }

    @Override
    public String getCommandPrefix() {
        return null;
    }

    @Override
    public String getCommandAlias() {
        return null;
    }

    @Override
    public SenderAdapter getConsoleSender() {
        return null;
    }

    @Nullable
    @Override
    public SenderAdapter getSenderAdapter(String name) {
        return null;
    }

    @Override
    public boolean isShuttingDown() {
        return false;
    }

    @Override
    public boolean isHooked(String name) {
        return false;
    }

    @Override
    public File getRootDirectory() {
        return null;
    }

    @Override
    public String getPlatformVersion() {
        return null;
    }

    @Override
    public String getPluginVersion() {
        return null;
    }

    @Override
    public APPlayer<?> getAPPlayer(SenderAdapter sender) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int queueSize() {
        return dbRunnable == null ? 0 : dbRunnable.queueSize();
    }

    @Override
    public String getStackLog() {
        return stackLog.toString();
    }

    /**
     * Replaces the stack log the dump prints, so a test can control its length.
     */
    public void setStackLog(String stackLog) {
        this.stackLog = new StackLog();
        this.stackLog.add(stackLog);
    }

    @Override
    public List<String> getPluginList() {
        return List.of("AuxProtect 1.4-pre1 (enabled)", "Vault 1.7.3 (enabled)");
    }

    @Override
    public Set<String> listPlayers() {
        return null;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public void addRemoveEntryListener(Consumer<DbEntry> consumer, boolean add) {
        dbRunnable.addRemoveEntryListener(consumer, add);
    }

    @Override
    public void broadcast(String msg, APPermission node) {

    }

    @Override
    public boolean doesWorldExist(String world) {
        return false;
    }

    @Override
    public Set<String> getWorlds() {
        return Set.of();
    }

    @Override
    public boolean isPrimaryThread() {
        return false;
    }

    @Override
    public MessageBuilder getMessageBuilder() {
        return messageBuilder;
    }

    /**
     * Every component line sent through the message builder, in order.
     */
    public List<SentMessage> getSentMessages() {
        return messageBuilder.messages;
    }

    /**
     * One sent component line with the click event its last clicked component carries.
     */
    public record SentMessage(String text, ClickEvent.Action clickAction, String clickValue) {
    }

    private static final class RecordingMessageBuilder extends MessageBuilder {
        private final List<SentMessage> messages = new ArrayList<>();

        @Override
        protected void send(SenderAdapter<?, ?> to, List<GenericComponent> line) {
            StringBuilder text = new StringBuilder();
            ClickEvent.Action clickAction = null;
            String clickValue = null;
            for (GenericComponent component : line) {
                text.append(component.getText());
                ClickEvent click = component.getClickEvent();
                if (click != null) {
                    clickAction = click.getAction();
                    clickValue = click.getValue();
                }
            }
            messages.add(new SentMessage(text.toString(), clickAction, clickValue));
        }
    }

    @Override
    public Set<String> getEntityTypes() {
        return Set.of();
    }

    @Override
    public Set<String> getItemTypes() {
        return Set.of();
    }

    @Override
    public boolean isPrivate() {
        return false;
    }

    @Override
    public void setDefaultChatLogging(boolean enabled) {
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

    /**
     * A plain sender for offline command tests. A permission ending in {@code *} matches every node
     * below that prefix, the way a server permission plugin expands it.
     */
    public static final class TestSender extends SenderAdapter<Object, IAuxProtect> {
        private final boolean console;
        private final UUID uuid;
        private final Set<String> permissions;
        private final List<String> messages = new ArrayList<>();

        public TestSender(boolean console, UUID uuid, Set<String> permissions) {
            super(null, null);
            this.console = console;
            this.uuid = uuid;
            this.permissions = permissions;
        }

        /**
         * Every message this sender was sent, in order.
         */
        public List<String> getMessages() {
            return messages;
        }

        @Override
        public String getName() {
            return console ? "#console" : "Tester";
        }

        @Override
        public UUID getUniqueId() {
            return uuid;
        }

        @Override
        public boolean hasPermission(String node) {
            if (permissions.contains(node)) return true;
            for (String permission : permissions) {
                if (permission.endsWith("*")
                        && node.startsWith(permission.substring(0, permission.length() - 1))) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public void executeCommand(String command) {
        }

        @Override
        public boolean isConsole() {
            return console;
        }

        @Override
        protected void sendMessageRaw_(String message) {
            messages.add(message);
        }
    }
}
