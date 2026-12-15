package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Part of step 20. Resolves every longterm name into a uid and drops the old target and target_hash
 * columns once the rows point at the uid table.
 */
public final class LongtermRewrite {

    public void run(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection connection = ctx.getConnection();
        final String longterm = Table.AUXPROTECT_LONGTERM.toString();
        if (!sql.tableExists(connection, longterm)) return;
        if (!sql.columnExists(connection, longterm, "target_id")) {
            sql.execute(connection, "ALTER TABLE " + longterm + " ADD COLUMN target_id INTEGER");
        }
        if (sql.columnExists(connection, longterm, "target")) {
            ctx.getPlugin().info("Migrating longterm targets to uids");
            sql.createIndexIfAbsent(connection, longterm, "idx_auxprotect_longterm_target", false, "target");
            while (true) {
                Set<String> batch = sql.query(connection, "SELECT DISTINCT target FROM " + longterm
                        + " WHERE target IS NOT NULL LIMIT 10000", rs -> {
                    Set<String> targets = new HashSet<>();
                    while (rs.next()) {
                        targets.add(rs.getString(1));
                    }
                    return targets;
                });
                if (batch.isEmpty()) break;
                Map<String, Integer> ids = new LinkedHashMap<>();
                for (String target : batch) {
                    ids.put(target, ctx.getOrInsertUid(target));
                }
                sql.executeBatch(connection, "UPDATE " + longterm + " SET target_id=?, target=NULL WHERE target=?",
                        ids.entrySet(), entry -> java.util.List.of(entry.getValue(), entry.getKey()));
            }
            sql.dropIndexIfPresent(connection, longterm, "idx_auxprotect_longterm_target");
            sql.execute(connection, "ALTER TABLE " + longterm + " DROP COLUMN target");
        }
        if (sql.columnExists(connection, longterm, "target_hash")) {
            sql.execute(connection, "ALTER TABLE " + longterm + " DROP COLUMN target_hash");
        }
    }
}
