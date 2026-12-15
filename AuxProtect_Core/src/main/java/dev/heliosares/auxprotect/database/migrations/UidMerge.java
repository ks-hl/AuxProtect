package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;
import jakarta.annotation.Nullable;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Part of step 20. Turns the old (uid, uuid) table into the (id, value) table, merging rows whose
 * values differ only by case onto the lowest uid and repointing every reference at it.
 */
public final class UidMerge {

    public void run(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection connection = ctx.getConnection();
        IAuxProtect plugin = ctx.getPlugin();

        final String uids = Table.AUXPROTECT_UIDS.toString();
        final String temp = uids + "_aptemp";
        boolean tempExists = sql.tableExists(connection, temp);
        boolean oldShape = sql.tableExists(connection, uids)
                && sql.columnExists(connection, uids, "uid")
                && !sql.columnExists(connection, uids, "value");

        if (oldShape && !tempExists) {
            // Never drop an existing _aptemp: after a failed run it holds the only copy.
            plugin.info("Migrating the uids table");
            sql.dropIndexIfPresent(connection, uids, "idx_" + Table.AUXPROTECT_UIDS + "_hash");
            sql.execute(connection, "ALTER TABLE " + uids + " RENAME TO " + temp);
            tempExists = true;
        }
        if (!tempExists) return;

        sql.execute(connection, "CREATE TABLE IF NOT EXISTS " + uids + " (value VARCHAR(200) UNIQUE, id INTEGER PRIMARY KEY "
                + sql.autoincrement() + " UNIQUE)");
        // A previous run may have copied part of the table before failing; drop those rows so the
        // copy below is complete rather than partial.
        sql.execute(connection, "DELETE FROM " + uids + " WHERE id IN (SELECT uid FROM " + temp + ")");

        Map<Integer, Integer> remap = new LinkedHashMap<>();
        Set<Integer> canonical = new LinkedHashSet<>();
        sql.query(connection, "SELECT uid, lower(uuid) AS value FROM " + temp + " ORDER BY uid", rs -> {
            Map<String, Integer> seen = new HashMap<>();
            while (rs.next()) {
                int uid = rs.getInt("uid");
                Integer first = seen.putIfAbsent(rs.getString("value"), uid);
                if (first == null) {
                    canonical.add(uid);
                } else {
                    remap.put(uid, first);
                }
            }
            return null;
        });

        if (!remap.isEmpty()) {
            plugin.info("Merging " + remap.size() + " duplicate uids");
            for (Map.Entry<Integer, Integer> entry : remap.entrySet()) {
                repointUid(ctx, entry.getKey(), entry.getValue());
            }
        }

        List<Integer> ids = new ArrayList<>(canonical);
        for (int i = 0; i < ids.size(); i += 500) {
            StringBuilder in = new StringBuilder();
            for (int j = i; j < Math.min(ids.size(), i + 500); j++) {
                if (in.length() > 0) in.append(',');
                in.append(ids.get(j));
            }
            sql.execute(connection, "INSERT INTO " + uids + " (id, value) SELECT uid, uuid FROM " + temp
                    + " WHERE uid IN (" + in + ")");
        }

        int expected = sql.count(connection, temp) - remap.size();
        int actual = sql.count(connection, uids);
        if (actual < expected) {
            throw new IllegalStateException("Merging uids lost rows: " + temp + " holds " + expected
                    + " canonical rows but " + uids + " ended with " + actual);
        }
        sql.execute(connection, "DROP TABLE " + temp);
        plugin.info("Merged uids: " + actual + " rows");
    }

    private void repointUid(MigrationContext ctx, int from, int to) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection connection = ctx.getConnection();
        for (Table table : Table.values()) {
            if (table == Table.AUXPROTECT_UIDS || table == Table.AUXPROTECT_USERDATA_PENDINV) continue;
            String name = table.toString();
            if (!sql.tableExists(connection, name)) continue;
            if (sql.columnExists(connection, name, "uid")) {
                sql.execute(connection, "UPDATE " + name + " SET uid=? WHERE uid=?", to, from);
            }
            if (sql.columnExists(connection, name, "target_id")) {
                sql.execute(connection, "UPDATE " + name + " SET target_id=? WHERE target_id=?", to, from);
            }
            if (sql.columnExists(connection, name, "target_id2")) {
                sql.execute(connection, "UPDATE " + name + " SET target_id2=? WHERE target_id2=?", to, from);
            }
        }
        mergePendingInventory(ctx, from, to);
    }

    /**
     * userdata_pendinv is keyed by uid, so the two rows have to collapse into the newest one.
     */
    private void mergePendingInventory(MigrationContext ctx, int from, int to) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection connection = ctx.getConnection();
        final String pendinv = Table.AUXPROTECT_USERDATA_PENDINV.toString();
        if (!sql.tableExists(connection, pendinv)) return;
        Long fromTime = pendingInventoryTime(ctx, pendinv, from);
        if (fromTime == null) return;
        Long toTime = pendingInventoryTime(ctx, pendinv, to);
        if (toTime != null && toTime >= fromTime) {
            sql.execute(connection, "DELETE FROM " + pendinv + " WHERE uid=?", from);
            return;
        }
        if (toTime != null) {
            sql.execute(connection, "DELETE FROM " + pendinv + " WHERE uid=?", to);
        }
        sql.execute(connection, "UPDATE " + pendinv + " SET uid=? WHERE uid=?", to, from);
    }

    @Nullable
    private Long pendingInventoryTime(MigrationContext ctx, String pendinv, int uid) throws SQLException {
        return ctx.getSql().query(ctx.getConnection(), "SELECT time FROM " + pendinv + " WHERE uid=?",
                rs -> rs.next() ? rs.getLong(1) : null, uid);
    }
}
