package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Replays old schema step 11: position rows carry an increment column, 0 for rows logged before it existed.
 *
 * <p>It runs before the tables are created so the column exists when the position table is indexed and read.
 */
public final class Step11PositionIncrement implements MigrationStep {

    @Override
    public int version() {
        return 11;
    }

    @Override
    public boolean hasPreTable() {
        return true;
    }

    @Override
    public void preTable(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection c = ctx.getConnection();
        String position = Table.AUXPROTECT_POSITION.toString();
        if (sql.tableExists(c, position) && !sql.columnExists(c, position, "increment")) {
            sql.execute(c, "ALTER TABLE " + position + " ADD COLUMN increment TINYINT");
            sql.execute(c, "UPDATE " + position + " SET increment=0 WHERE increment IS NULL");
        }
    }
}
