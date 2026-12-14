package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Part of step 20. Historical session rows carry the address in data (bare or behind an "IP: "
 * prefix) while new rows put it in target_id; without this an IP lookup silently misses everything
 * logged before the upgrade. Non-address data (such as Velocity's CANCELLED) is left in data. The guard
 * keeps a second run a no-op.
 */
public final class SessionNormalization {
    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Pattern IPV6 = Pattern.compile("^\\[?[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*(%[A-Za-z0-9_.-]+)?\\]?$");

    public void run(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection connection = ctx.getConnection();
        final String main = Table.AUXPROTECT_MAIN.toString();
        if (!sql.tableExists(connection, main)) return;
        if (!sql.columnExists(connection, main, "data") || !sql.columnExists(connection, main, "target_id")) return;

        int moved = 0;
        long cursor = Long.MIN_VALUE;
        while (true) {
            Map<Long, String> rows = new LinkedHashMap<>();
            sql.query(connection, "SELECT time, data FROM " + main
                            // 1.3.3 stored 0 (or -1) for "no target", never NULL, so the guard has to
                            // cover both forms; a normalised row has a positive target_id.
                            + " WHERE action_id=? AND (target_id IS NULL OR target_id<=0) AND data IS NOT NULL AND data<>'' AND time > ? ORDER BY time LIMIT 1000",
                    rs -> {
                        while (rs.next()) {
                            rows.put(rs.getLong(1), rs.getString(2));
                        }
                        return null;
                    }, EntryAction.SESSION.idPos, cursor);
            if (rows.isEmpty()) break;
            for (long time : rows.keySet()) cursor = Math.max(cursor, time);

            Map<String, List<Long>> byAddress = new LinkedHashMap<>();
            List<Long> unusable = new ArrayList<>();
            for (Map.Entry<Long, String> entry : rows.entrySet()) {
                String address = entry.getValue().startsWith("IP: ")
                        ? entry.getValue().substring(4).trim()
                        : entry.getValue().trim();
                if (address.isEmpty()) {
                    unusable.add(entry.getKey());
                } else if (IPV4.matcher(address).matches() || IPV6.matcher(address).matches()) {
                    byAddress.computeIfAbsent(address, k -> new ArrayList<>()).add(entry.getKey());
                }
            }

            if (!unusable.isEmpty()) {
                sql.execute(connection, "UPDATE " + main + " SET data=NULL WHERE time IN (" + inList(unusable) + ")");
            }
            for (Map.Entry<String, List<Long>> entry : byAddress.entrySet()) {
                int uid = ctx.getOrInsertUid(entry.getKey());
                // Ids rather than a join on LONGTEXT: the address is resolved once and the rows are
                // then found by their primary key.
                for (int i = 0; i < entry.getValue().size(); i += 400) {
                    List<Long> chunk = entry.getValue().subList(i, Math.min(entry.getValue().size(), i + 400));
                    sql.execute(connection, "UPDATE " + main + " SET target_id=?, data=NULL WHERE time IN (" + inList(chunk) + ")", uid);
                }
                moved += entry.getValue().size();
            }
        }
        if (moved > 0) {
            ctx.getPlugin().info("Moved " + moved + " historical session addresses to uids");
        }
    }

    private static String inList(List<Long> values) {
        StringBuilder out = new StringBuilder();
        for (Long value : values) {
            if (out.length() > 0) out.append(',');
            out.append(value);
        }
        return out.toString();
    }
}
