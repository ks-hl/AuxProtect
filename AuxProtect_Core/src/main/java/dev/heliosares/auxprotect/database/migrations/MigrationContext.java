package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.database.MigrationManager;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Infrastructure for every migration step, not a step itself: it carries the database, the
 * migration connection, the plugin and the progress counters the manager turns into its progress
 * line, and runs the test failure hook when one is installed.
 */
public final class MigrationContext {
    private final SQLManager sql;
    private final Connection connection;
    private final IAuxProtect plugin;
    private int complete;
    private int total;
    private int startVersion;
    private boolean shopRowsPending;

    public MigrationContext(SQLManager sql, Connection connection, IAuxProtect plugin) {
        this.sql = sql;
        this.connection = connection;
        this.plugin = plugin;
    }

    /**
     * Sets the schema version the database had when this upgrade began.
     */
    public void setStartVersion(int v) {
        this.startVersion = v;
    }

    /**
     * The schema version the database had when this upgrade began; 0 when no upgrade is running.
     */
    public int getStartVersion() {
        return startVersion;
    }

    /**
     * Sets whether old shop rows still have to be converted, including after a restarted upgrade.
     */
    public void setShopRowsPending(boolean pending) {
        this.shopRowsPending = pending;
    }

    /**
     * Whether old shop rows still have to be converted by step 20.
     */
    public boolean isShopRowsPending() {
        return shopRowsPending;
    }

    public SQLManager getSql() {
        return sql;
    }

    public Connection getConnection() {
        return connection;
    }

    public IAuxProtect getPlugin() {
        return plugin;
    }

    public int getComplete() {
        return complete;
    }

    public int getTotal() {
        return total;
    }

    /**
     * Resets the progress counters before a phase starts.
     */
    public void setProgress(int complete, int total) {
        this.complete = complete;
        this.total = total;
    }

    /**
     * Advances the progress counter by one unit of work.
     */
    public void incrementComplete() {
        complete++;
    }

    /**
     * Runs the test failure hook when one is installed; production never installs one, so this is a
     * no-op there.
     */
    public void runFailureHook() throws SQLException {
        MigrationManager.MigrateRunnable hook = MigrationManager.getFailureHook();
        if (hook != null) {
            hook.run();
        }
    }

    /**
     * The KshLib id manager is not initialized while the migration runs, so uids are inserted
     * directly. Values are unique at this point, so a plain insert is safe.
     */
    public int getOrInsertUid(String value) throws SQLException {
        sql.execute(connection, sql.getInsertOrIgnore() + " INTO " + Table.AUXPROTECT_UIDS + " (value) VALUES (?)", value);
        return sql.query(connection, "SELECT id FROM " + Table.AUXPROTECT_UIDS + " WHERE value=? LIMIT 1",
                rs -> rs.next() ? rs.getInt(1) : -1, value);
    }
}
