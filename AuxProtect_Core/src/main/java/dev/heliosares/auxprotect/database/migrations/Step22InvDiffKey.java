package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Schema step 22. Keys auxprotect_invdiff by (uid, time, slot) so two slots of the same snapshot
 * can share a millisecond. Exact duplicates on that key are dropped and counted; the non-unique
 * (time, uid) index is kept because the purge deletes by time.
 */
public final class Step22InvDiffKey implements MigrationStep {
    private static final String INDEX_SUFFIX = "_time_uid";

    @Override
    public int version() {
        return 22;
    }

    @Override
    public boolean hasPostTable() {
        return true;
    }

    /**
     * The invdiff table definition, shared by a fresh install and the rebuild here so both produce
     * the same schema.
     */
    public static String createStatement(String table) {
        return "CREATE TABLE IF NOT EXISTS " + table + " (time BIGINT NOT NULL, uid INT NOT NULL, slot INT NOT NULL,"
                + " qty INT, blobid BIGINT, damage INT, PRIMARY KEY (uid, time, slot))";
    }

    /** The name of the non-unique (time, uid) index the purge relies on. */
    public static String indexName(String table) {
        return "idx_" + table + INDEX_SUFFIX;
    }

    @Override
    public void postTable(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection connection = ctx.getConnection();
        String table = Table.AUXPROTECT_INVDIFF.toString();
        if (!sql.tableExists(connection, table)) return;
        recoverFromTemp(ctx, table);
        // A crash between the RENAME swap and the drop leaves the replaced copy behind; once the
        // table is keyed the step short-circuits below, so it would otherwise stay forever.
        String old = table + "_apold";
        if (sql.tableExists(connection, old)) {
            sql.execute(connection, "DROP TABLE IF EXISTS " + old);
            ctx.getPlugin().info("Dropped the leftover " + old + " from an interrupted rebuild");
        }
        if (hasPrimaryKey(connection, table)) return;

        int withoutKey = sql.executeReturnRows(connection, "DELETE FROM " + table
                + " WHERE uid IS NULL OR time IS NULL OR slot IS NULL");
        int droppedDuplicates = 0;
        if (sql.isMySQL() && !hasDuplicates(sql, connection, table)) {
            // MySQL needs the ALTER when there is nothing to drop; a rebuild there would be wasted
            // work, but with duplicates the ADD PRIMARY KEY would fail, so those rebuild.
            sql.execute(connection, "ALTER TABLE " + table
                    + " MODIFY time BIGINT NOT NULL, MODIFY uid INT NOT NULL, MODIFY slot INT NOT NULL,"
                    + " ADD PRIMARY KEY (uid, time, slot)");
        } else {
            droppedDuplicates = rebuild(sql, connection, table);
        }
        sql.createIndexIfAbsent(connection, table, indexName(table), false, "time, uid");

        StringBuilder message = new StringBuilder("Keyed " + table + " by (uid, time, slot)");
        if (droppedDuplicates > 0) {
            message.append(", dropped ").append(droppedDuplicates).append(" duplicate rows");
        }
        if (withoutKey > 0) {
            message.append(", dropped ").append(withoutKey).append(" rows without uid, time or slot");
        }
        ctx.getPlugin().info(message.toString());
    }

    /**
     * Restores the table from the copy a crash left behind. The rebuild drops the old table before
     * it renames the copy into place, so an interrupted SQLite run can leave the copy as the only
     * data; the copy keeps the rows only when the table it was copied from is empty.
     */
    private static void recoverFromTemp(MigrationContext ctx, String table) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection connection = ctx.getConnection();
        String temp = table + "_aptemp";
        if (!sql.tableExists(connection, temp)) return;
        if (sql.count(connection, table) > 0) return;
        sql.execute(connection, "DROP TABLE " + table);
        if (sql.isMySQL()) {
            sql.execute(connection, "RENAME TABLE " + temp + " TO " + table);
        } else {
            sql.execute(connection, "ALTER TABLE " + temp + " RENAME TO " + table);
        }
        sql.createIndexIfAbsent(connection, table, indexName(table), false, "time, uid");
        ctx.getPlugin().info("Recovered " + table + " from " + temp
                + " (" + sql.count(connection, table) + " rows)");
    }

    /** Whether the table already has a primary key, whatever its columns are. */
    private static boolean hasPrimaryKey(Connection connection, String table) throws SQLException {
        try (ResultSet rs = connection.getMetaData().getPrimaryKeys(connection.getCatalog(), null, table)) {
            return rs.next();
        }
    }

    private static boolean hasDuplicates(SQLManager sql, Connection connection, String table) throws SQLException {
        return sql.query(connection, "SELECT 1 FROM " + table
                + " GROUP BY uid, time, slot HAVING COUNT(*) > 1 LIMIT 1", ResultSet::next);
    }

    /**
     * Copies the rows into a table with the new key, ignoring the ones that collide, and replaces
     * the old table with it. Returns the number of rows the new key rejected.
     */
    private int rebuild(SQLManager sql, Connection connection, String table) throws SQLException {
        String temp = table + "_aptemp";
        String old = table + "_apold";
        // A failed MySQL run can leave a partial copy behind; the old table is still the authority.
        // A run that died after the swap leaves only the replaced table, which would block the next
        // rename, so that goes too.
        sql.execute(connection, "DROP TABLE IF EXISTS " + temp);
        sql.execute(connection, "DROP TABLE IF EXISTS " + old);
        sql.execute(connection, createStatement(temp));
        int before = sql.count(connection, table);
        String insert = sql.isMySQL() ? "INSERT IGNORE" : "INSERT OR IGNORE";
        sql.execute(connection, insert + " INTO " + temp
                + " (time, uid, slot, qty, blobid, damage)"
                + " SELECT time, uid, slot, qty, blobid, damage FROM " + table + " ORDER BY time");
        int after = sql.count(connection, temp);
        if (sql.isMySQL()) {
            // MySQL renames every table of a multi-table RENAME TABLE in one statement, so there is
            // no moment with a missing invdiff, unlike DROP followed by RENAME.
            sql.execute(connection, "RENAME TABLE " + table + " TO " + old + ", " + temp + " TO " + table);
            sql.execute(connection, "DROP TABLE " + old);
        } else {
            sql.execute(connection, "DROP TABLE " + table);
            sql.execute(connection, "ALTER TABLE " + temp + " RENAME TO " + table);
        }
        return before - after;
    }
}
