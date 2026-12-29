package dev.heliosares.auxprotect.spigot;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.core.TelemetryBuckets;
import dev.heliosares.auxprotect.database.SQLManager;

import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;

public class Telemetry {
    private static final ConcurrentHashMap<String, Boolean> hooks = new ConcurrentHashMap<>();

    /**
     * The last measured latency bucket, null when there is none; charts are collected on the main thread, where queries are refused.
     */
    private static volatile String latency;

    private static void measureLatency(AuxProtectSpigot plugin) {
        plugin.runAsync(() -> {
            SQLManager sql = plugin.getSqlManager();
            if (sql != null && sql.isMySQL()) latency = TelemetryBuckets.latency(sql.measureLatency(10, 3000));
        });
    }

    public static void init(AuxProtectSpigot plugin, int pluginId) {
        measureLatency(plugin);
        Metrics metrics = new Metrics(plugin, pluginId);

        metrics.addCustomChart(new Metrics.SingleLineChart("entries", () -> (int) Math.min(Integer.MAX_VALUE, plugin.getSqlManager().getCount())));

        metrics.addCustomChart(new Metrics.SimplePie("private", () -> {
            if (plugin.isPrivate()) {
                return "Private";
            }
            if (plugin.getAPConfig().isDonor()) {
                return "Donor";
            }
            return "Public";
        }));

        metrics.addCustomChart(new Metrics.SimplePie("mysql", () -> plugin.getSqlManager().isMySQL() ? "MySQL" : "SQLite"));

        metrics.addCustomChart(new Metrics.SimplePie("db-version", () -> plugin.getSqlManager().getVersion() + ""));

        metrics.addCustomChart(new Metrics.SimplePie("db-original-version", () -> plugin.getSqlManager().getOriginalVersion() + ""));

        metrics.addCustomChart(new Metrics.SimplePie("updatechecker", () -> plugin.getAPConfig().shouldCheckForUpdates() ? "Enabled" : "Disabled"));

        metrics.addCustomChart(new Metrics.SimplePie("rowCount", () -> TelemetryBuckets.rows(plugin.getSqlManager().getCount(), plugin.getAPConfig().isSkipRowCount())));

        metrics.addCustomChart(new Metrics.DrilldownPie("databaseServer", () -> {
            TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(plugin.getSqlManager().isMySQL(), plugin.getSqlManager().getServerVersion());
            return Map.of(s.type(), Map.of(s.version(), 1));
        }));

        metrics.addCustomChart(new Metrics.SimplePie("indexing", () -> plugin.getAPConfig().isIndexing() ? "Enabled" : "Disabled"));

        metrics.addCustomChart(new Metrics.SimplePie("autoPurgeRetention", () -> TelemetryBuckets.autoPurge(plugin.getAPConfig().getAutoPurgePeriodicity() > 0, plugin.getAPConfig().getAutoPurgeDefaultInterval(), plugin.getAPConfig().isAutoPurgePerTable())));

        metrics.addCustomChart(new Metrics.SimplePie("language", () -> TelemetryBuckets.language(Language.getLocale())));

        metrics.addCustomChart(new Metrics.SimplePie("mysqlLatency", () -> {
            String last = latency;
            measureLatency(plugin);
            return last;
        }));

        for (Entry<String, Boolean> entry : hooks.entrySet()) {
            metrics.addCustomChart(new Metrics.SimplePie(entry.getKey(), () -> entry.getValue() ? "Enabled" : "Disabled"));
        }

    }

    public static void reportHook(IAuxProtect plugin, String name, boolean state) {
        if (state) {
            plugin.info(name + " hooked");
        } else {
            plugin.debug(name + " not hooked");
        }
        hooks.put(TelemetryBuckets.hookChartId(name), state);
    }
}
