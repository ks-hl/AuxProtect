package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.SQLException;

/**
 * Schema step 21. Widens every existing ablob column on MySQL. SQLite has no length cap and keeps
 * BLOB affinity for MEDIUMBLOB, so there is nothing to do there and the step warrants no backup.
 */
public final class Step21WidenBlobs implements MigrationStep {

    @Override
    public int version() {
        return 21;
    }

    @Override
    public boolean warrantsBackup() {
        return false;
    }

    @Override
    public boolean hasPostTable() {
        return true;
    }

    /**
     * The statement that widens an ablob column to MEDIUMBLOB. MySQL's BLOB holds at most 65535
     * bytes, which a single row of a large imported database exceeds, so the transfer import fails
     * with "Data too long for column 'ablob'". Modifying a column to the type it already has is
     * harmless, which keeps the step idempotent.
     */
    public static String widenBlobStatement(String table) {
        return "ALTER TABLE " + table + " MODIFY ablob MEDIUMBLOB";
    }

    @Override
    public void postTable(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        if (!sql.isMySQL()) return;
        for (Table table : Table.values()) {
            if (!table.hasBlob()) continue;
            String name = table.toString();
            if (!sql.tableExists(ctx.getConnection(), name)) continue;
            if (!sql.columnExists(ctx.getConnection(), name, "ablob")) continue;
            sql.execute(ctx.getConnection(), widenBlobStatement(name));
        }
    }
}
