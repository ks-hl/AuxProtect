package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;
import dev.kshl.kshlib.sql.SQLSet;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The optional, config-gated MigrateDataNormalization task recorded in the migration task set, not
 * a schema step. It moves the historical session addresses from data into target_id and records its
 * completion so later starts skip it.
 */
public final class DataNormalization {
    /**
     * Migration task id recorded in auxprotect_migration_tasks once the normalization ran.
     */
    public static final int DATA_NORMALIZATION = 1;

    private final SQLManager sql;
    private final SQLSet.Int migrationTaskSet;

    public DataNormalization(SQLManager sql, SQLSet.Int migrationTaskSet) {
        this.sql = sql;
        this.migrationTaskSet = migrationTaskSet;
    }

    public void run(MigrationContext ctx) throws SQLException {
        Connection connection = ctx.getConnection();
        IAuxProtect plugin = ctx.getPlugin();
        if (migrationTaskSet.contains(connection, DATA_NORMALIZATION)) {
            plugin.info("Data already normalized, skipping. You can unset \"MigrateDataNormalization\" in config.yml to remove this message.");
            return;
        }
        plugin.info("Normalizing data...");

        // Migrate IPs to UID
        {
            plugin.info("Normalizing a:session IPs. Creating temp index");

            sql.execute(connection, "CREATE INDEX idx_auxprotect_main_data ON " + Table.AUXPROTECT_MAIN + " (action_id,data)");

            plugin.info("Migrating IPs");
            while (true) {
                var toUpdate = sql.query(connection, "SELECT DISTINCT data FROM " + Table.AUXPROTECT_MAIN + " WHERE action_id=5 AND data IS NOT NULL LIMIT 10000", rs -> {
                    Set<String> newIDs = new HashSet<>();
                    while (rs.next()) {
                        String data = rs.getString("data");
                        if (data.startsWith("IP: ")) data = data.substring(4);
                        newIDs.add(data);
                    }
                    return newIDs;
                });
                if (toUpdate.isEmpty()) break;
                var toUpdateMap = sql.getUidManager().getOrInsertAll(connection, toUpdate);
                sql.executeBatch(connection, "UPDATE " + Table.AUXPROTECT_MAIN + " SET target_id=?,data=null WHERE action_id=5 AND (data=? OR data=?)", toUpdateMap.entrySet(), e -> List.of(e.getValue(), e.getKey(), "IP: " + e.getKey()));
            }

            plugin.info("Removing temp index");
            sql.execute(connection, sql.getDropIndexStatement("idx_auxprotect_main_data", Table.AUXPROTECT_MAIN.toString(), false));
        }

        plugin.info("Migration complete");
        migrationTaskSet.add(connection, DATA_NORMALIZATION);
        plugin.info("Completion state stored. You can unset \"MigrateDataNormalization\" in config.yml.");
    }
}
