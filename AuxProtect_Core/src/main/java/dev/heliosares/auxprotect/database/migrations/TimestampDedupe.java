package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Snowflake;
import dev.heliosares.auxprotect.database.Table;
import jakarta.annotation.Nullable;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Part of step 20. Gives every row in a table a unique timestamp without inventing values:
 * duplicates are moved to counters that are free within their own millisecond, so playback order
 * and every original millisecond survive.
 *
 * <p>auxprotect_invdiff is excluded because it is not an entry table and rows written before v20
 * may share a millisecond; step 22 keys it by (uid, time, slot).
 */
public final class TimestampDedupe {
    /** MySQL-only column used to target rows by a stable id while deduplicating. */
    private static final String HELPER_COLUMN = "ap_migration_row";

    public void run(MigrationContext ctx) throws SQLException {
        for (Table table : Table.values()) {
            if (!table.hasAPEntries()) continue;
            if (!ctx.getSql().tableExists(ctx.getConnection(), table.toString())) continue;
            deduplicateTable(ctx, table);
        }
    }

    private void deduplicateTable(MigrationContext ctx, Table table) throws SQLException {
        SQLManager sql = ctx.getSql();
        // A table can carry the helper column from a run that died after adding it, with or without
        // duplicates left to resolve. Clearing it before the check lets a duplicate-free table lose
        // the column too.
        dropHelperColumn(ctx, table, null);

        boolean duplicate = sql.query(ctx.getConnection(), "SELECT 1 FROM " + table
                + " GROUP BY time HAVING COUNT(*) > 1 LIMIT 1", ResultSet::next);
        if (!duplicate) return;

        ctx.getPlugin().info("Fixing duplicate timestamps in " + table);
        final boolean mysql = sql.isMySQL();
        if (mysql) {
            // MySQL has no rowid, so an auto-increment helper column is used to target the rows.
            sql.execute(ctx.getConnection(), "ALTER TABLE " + table + " ADD COLUMN " + HELPER_COLUMN + " BIGINT AUTO_INCREMENT UNIQUE");
        }
        final String idColumn = mysql ? HELPER_COLUMN : "rowid";

        // The cleanup runs again below for the column this run added, but it must never hide the
        // failure that brought us here: the primary is captured first and the cleanup failure is
        // attached to it instead of replacing it.
        Throwable primary = null;
        try {
            List<long[]> updates = new ArrayList<>();
            String plan = dedupePlanQuery(idColumn, table.toString(), Snowflake.COUNTER_FACTOR, mysql);
            sql.query(ctx.getConnection(), plan, rs -> {
                while (rs.next()) {
                    if (rs.getInt("ap_group") < 2) continue;
                    long time = rs.getLong("ap_time");
                    long millisecond = time / Snowflake.COUNTER_FACTOR;
                    // Every duplicate is placed after the highest counter already used in its
                    // millisecond; the row number keeps two separate duplicate groups apart.
                    long newTime = rs.getLong("ap_max") + rs.getLong("ap_rn");
                    if (newTime / Snowflake.COUNTER_FACTOR != millisecond) {
                        throw new IllegalStateException("No free timestamp left in millisecond " + millisecond
                                + " of " + table + "; the largest duplicate group is " + rs.getInt("ap_group")
                                + ", which does not fit in " + Snowflake.COUNTER_FACTOR + " counters");
                    }
                    updates.add(new long[]{rs.getLong("ap_id"), newTime});
                }
                return null;
            });

            sql.executeBatch(ctx.getConnection(), "UPDATE " + table + " SET time=? WHERE " + idColumn + "=?",
                    updates, update -> List.of(update[1], update[0]));
            ctx.getPlugin().info("Moved " + updates.size() + " duplicate timestamps in " + table);

            if (sql.query(ctx.getConnection(), "SELECT 1 FROM " + table + " GROUP BY time HAVING COUNT(*) > 1 LIMIT 1", ResultSet::next)) {
                throw new IllegalStateException("Duplicate timestamps remain in " + table);
            }
        } catch (SQLException | RuntimeException | Error e) {
            primary = e;
            throw e;
        } finally {
            dropHelperColumn(ctx, table, primary);
        }
    }

    /**
     * Drops the dedupe helper column when the database still carries it, and only then: MySQL 8 has no
     * {@code DROP COLUMN IF EXISTS}. SQLite never adds the column, so this is a no-op cleanup there.
     *
     * <p>A failure here is a warning, never the reason the run fails: the dedupe result is already
     * correct, and when something else is already propagating ({@code primary}) the failure is
     * attached to it as suppressed rather than replacing it.
     */
    private void dropHelperColumn(MigrationContext ctx, Table table, @Nullable Throwable primary) {
        SQLManager sql = ctx.getSql();
        try {
            if (!sql.columnExists(ctx.getConnection(), table.toString(), HELPER_COLUMN)) return;
            sql.execute(ctx.getConnection(), "ALTER TABLE " + table + " DROP COLUMN " + HELPER_COLUMN);
        } catch (SQLException e) {
            ctx.getPlugin().warning("Unable to remove the " + HELPER_COLUMN + " helper column from " + table
                    + "; it will be retried on the next start: " + e.getMessage());
            if (primary != null) {
                primary.addSuppressed(e);
            }
        }
    }

    /**
     * MySQL 8 evaluates {@code /} as decimal division, so {@code time / factor} yields a fraction and
     * a neighbour in the same millisecond no longer shares the partition. {@code DIV} truncates there;
     * SQLite's {@code /} on integers already truncates. The Java side divides by the same rule.
     */
    public static String dedupePlanQuery(String idColumn, String table, int factor, boolean mysql) {
        String divide = mysql ? " DIV " : " / ";
        return """
                SELECT %1$s AS ap_id, time AS ap_time,
                       MAX(time) OVER (PARTITION BY time%4$s%2$d) AS ap_max,
                       ROW_NUMBER() OVER (PARTITION BY time%4$s%2$d ORDER BY time, uid) AS ap_rn,
                       COUNT(*) OVER (PARTITION BY time) AS ap_group
                FROM %3$s
                WHERE time%4$s%2$d IN (
                    SELECT time%4$s%2$d FROM %3$s GROUP BY time%4$s%2$d HAVING COUNT(*) > 1
                )""".formatted(idColumn, factor, table, divide);
    }
}
