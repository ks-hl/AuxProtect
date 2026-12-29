package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Snowflake;
import dev.heliosares.auxprotect.database.Table;
import jakarta.annotation.Nullable;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Locale;

/**
 * Part of step 20. Gives every row in a table a unique timestamp without inventing values:
 * duplicates are moved to counters that are free within their own millisecond, so playback order
 * and every original millisecond survive.
 *
 * <p>auxprotect_invdiff is excluded because it is not an entry table and rows written before v20
 * may share a millisecond; step 22 keys it by (uid, time, slot).
 */
public final class TimestampDedupe {
    private static final String SQLITE_PLAN = "ap_dedupe_plan";
    private final int chunkSize;

    public TimestampDedupe() {
        this(1_000_000);
    }

    public TimestampDedupe(int chunkSize) {
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("chunkSize must be greater than 0: " + chunkSize);
        }
        this.chunkSize = chunkSize;
    }

    /**
     * MySQL-only column used to target rows by a stable id while deduplicating.
     */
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
            applyPlan(ctx, table, mysql, idColumn);

            if (sql.query(ctx.getConnection(), "SELECT 1 FROM " + table + " GROUP BY time HAVING COUNT(*) > 1 LIMIT 1", ResultSet::next)) {
                throw new IllegalStateException("Duplicate timestamps remain in " + table);
            }
        } catch (SQLException | RuntimeException | Error e) {
            primary = e;
            throw e;
        } finally {
            dropPlanTable(ctx);
            dropHelperColumn(ctx, table, primary);
        }
    }

    private static String planName(MigrationContext ctx) {
        return ctx.getSql().isMySQL() ? ctx.getSql().getTablePrefix() + "auxprotect_dedupe_plan" : SQLITE_PLAN;
    }

    /**
     * Computes the plan inside the database and applies it in chunks, so memory use does not grow.
     */
    private void applyPlan(MigrationContext ctx, Table table, boolean mysql, String idColumn) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection connection = ctx.getConnection();
        final int f = Snowflake.COUNTER_FACTOR;
        final String divide = mysql ? " DIV " : " / ";
        final String t = table.toString();
        final String plan = planName(ctx);
        sql.execute(connection, "DROP TABLE IF EXISTS " + (mysql ? "" : "temp.") + plan);
        sql.execute(connection, mysql
                ? "CREATE TABLE " + plan + " (id BIGINT NOT NULL PRIMARY KEY, new_time BIGINT NOT NULL)"
                : "CREATE TEMP TABLE " + plan + " (id INTEGER PRIMARY KEY, new_time INTEGER NOT NULL)");
        sql.execute(connection, "INSERT INTO " + plan + " SELECT ap_id, ap_max + ap_rn FROM ("
                + dedupePlanQuery(idColumn, t, f, mysql) + ") ap_plan WHERE ap_group >= 2");

        Long overflow = sql.query(connection, "SELECT t.time FROM " + plan + " p JOIN " + t
                        + " t ON t." + idColumn + " = p.id WHERE p.new_time" + divide + f + " <> t.time" + divide + f + " LIMIT 1",
                rs -> rs.next() ? rs.getLong(1) : null);
        if (overflow != null) {
            long group = sql.query(connection, "SELECT COUNT(*) FROM " + t + " WHERE time = ?",
                    rs -> rs.next() ? rs.getLong(1) : 0L, overflow);
            throw new IllegalStateException("No free timestamp left in millisecond " + (overflow / f)
                    + " of " + table + "; the largest duplicate group is " + group
                    + ", which does not fit in " + f + " counters");
        }

        int total = sql.query(connection, "SELECT COUNT(*) FROM " + plan, rs -> rs.next() ? rs.getInt(1) : 0);
        ctx.setProgress(0, total);
        final String update = mysql
                ? "UPDATE " + t + " t JOIN " + plan + " p ON t." + idColumn + " = p.id SET t.time = p.new_time"
                + " WHERE p.id > ? AND p.id <= ?"
                : "UPDATE " + t + " SET time = (SELECT new_time FROM " + plan + " WHERE id = " + t + ".rowid)"
                + " WHERE rowid IN (SELECT id FROM " + plan + " WHERE id > ? AND id <= ?)";
        long moved = 0;
        long last = Long.MIN_VALUE;
        while (true) {
            Long bound = sql.query(connection, "SELECT MAX(id) FROM (SELECT id FROM " + plan
                    + " WHERE id > ? ORDER BY id LIMIT ?) ap_chunk", rs -> {
                if (!rs.next()) return null;
                long v = rs.getLong(1);
                return rs.wasNull() ? null : v;
            }, last, chunkSize);
            if (bound == null) break;
            moved += sql.executeReturnRows(connection, update, last, bound);
            last = bound;
            ctx.setProgress((int) moved, total);
        }
        ctx.getPlugin().info("Moved " + moved + " duplicate timestamps in " + table);
    }

    private void dropPlanTable(MigrationContext ctx) {
        try {
            ctx.getSql().execute(ctx.getConnection(), "DROP TABLE IF EXISTS "
                    + (ctx.getSql().isMySQL() ? "" : "temp.") + planName(ctx));
        } catch (SQLException e) {
            ctx.getPlugin().warning("Unable to remove the temporary dedupe plan: " + e.getMessage());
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
        return String.format(Locale.ROOT, """
                SELECT %1$s AS ap_id, time AS ap_time,
                       MAX(time) OVER (PARTITION BY time%4$s%2$d) AS ap_max,
                       ROW_NUMBER() OVER (PARTITION BY time%4$s%2$d ORDER BY time, uid) AS ap_rn,
                       COUNT(*) OVER (PARTITION BY time) AS ap_group
                FROM %3$s
                WHERE time%4$s%2$d IN (
                    SELECT time%4$s%2$d FROM %3$s GROUP BY time%4$s%2$d HAVING COUNT(*) > 1
                )""", idColumn, factor, table, divide);
    }
}
