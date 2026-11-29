package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.adapters.message.GenericBuilder;
import dev.heliosares.auxprotect.adapters.message.MessageBuilder;
import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.SQLManager;
import jakarta.annotation.Nullable;

import java.io.File;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

public interface IAuxProtect {

    File getDataFolder();

    InputStream getResource(String string);

    void info(String msg);

    void debug(String msg);

    void debug(String msg, int verb);

    void warning(String msg);

    void print(Throwable t);

    PlatformType getPlatform();

    SQLManager getSqlManager();

    APConfig getAPConfig();

    void add(DbEntry dbEntry);

    void runAsync(Runnable run);

    void runSync(Runnable runnable);

    String getCommandPrefix();

    String getCommandAlias();

    SenderAdapter<?, ?> getConsoleSender();

    @Nullable
    SenderAdapter<?, ?> getSenderAdapter(String name);

    boolean isShuttingDown();

    boolean isHooked(String name);

    File getRootDirectory();

    String getPlatformVersion();

    String getPluginVersion();

    /** Installed plugins as {@code name version (enabled|disabled)} lines. */
    List<String> getPluginList();

    @Nullable
    APPlayer<?> getAPPlayer(SenderAdapter<?, ?> sender);

    String formatMoney(double amount);

    int queueSize();

    String getStackLog();

    Set<String> listPlayers();

    boolean isEnabled();

    void addRemoveEntryListener(Consumer<DbEntry> consumer, boolean add);

    void broadcast(String msg, APPermission node);

    boolean doesWorldExist(String world);

    Set<String> getWorlds();

    boolean isPrimaryThread();

    MessageBuilder getMessageBuilder();
    Set<String> getEntityTypes();
    Set<String> getItemTypes();
    boolean isPrivate();
    void setDefaultChatLogging(boolean enabled);
}
