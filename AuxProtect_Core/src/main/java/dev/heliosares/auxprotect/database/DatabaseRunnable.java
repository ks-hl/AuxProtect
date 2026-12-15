package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.IAuxProtect;
import jakarta.annotation.Nonnull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

public class DatabaseRunnable implements Runnable {
    @Nonnull
    private final SQLManager sqlManager;
    @Nonnull
    private final IAuxProtect plugin;
    private long lastWarn = 0;
    private long lockedSince;

    public DatabaseRunnable(@Nonnull IAuxProtect plugin, @Nonnull SQLManager sqlManager) {
        this.sqlManager = sqlManager;
        this.plugin = plugin;
    }

    public void add(DbEntry entry) {
        if (!entry.getAction().isEnabled()) {
            return;
        }
        Table table = entry.getAction().getTable();
        if (table == null) {
            return;
        }
        table.queue.add(entry);
        List<Consumer<DbEntry>> snapshot;
        synchronized (listeners) {
            snapshot = new ArrayList<>(listeners);
        }
        for (Consumer<DbEntry> listener : snapshot) {
            try {
                listener.accept(entry);
            } catch (Throwable t) {
                plugin.warning("Entry listener " + listener.getClass().getName() + " threw: " + t);
                plugin.print(t);
            }
        }
    }

    public int queueSize() {
        Optional<Integer> opt = Arrays.stream(Table.values()).map(t -> t.queue.size()).reduce(Integer::sum);
        return opt.orElse(0);
    }

    @Override
    public void run() {
        if (!plugin.isEnabled() || !sqlManager.isConnected()) {
            return;
        }
        if (lockedSince > 0) {
            long locked = System.currentTimeMillis() - lockedSince;
            if (locked > 120000 && System.currentTimeMillis() - lastWarn > 600000) {
                lastWarn = System.currentTimeMillis();
                plugin.warning("Overlapping logging windows by " + locked + " ms.");
            }
            if (locked < 300000) {
                return;
            }
            if (System.currentTimeMillis() - lastWarn > 600000) {
                lastWarn = System.currentTimeMillis();
                plugin.warning("Overlapping logging windows by 5 minutes, continuing.");
            }
        }
        run(false);
    }

    public synchronized void run(boolean force) {
        // Logging is deliberately paused while a transfer copies or replaces the tables.
        if (sqlManager.isTransferring()) {
            return;
        }
        lockedSince = System.currentTimeMillis();
        try {
            checkCache(force);
            sqlManager.tick(force);
        } catch (Throwable e) {
            plugin.print(e);
        } finally {
            lockedSince = 0;
        }
    }

    protected void checkCache(boolean force) {
    }

    private final Set<Consumer<DbEntry>> listeners = new HashSet<>();

    public void addRemoveEntryListener(Consumer<DbEntry> consumer, boolean add) {
        synchronized (listeners) {
            if (add) listeners.add(consumer);
            else listeners.remove(consumer);
        }
    }

}
