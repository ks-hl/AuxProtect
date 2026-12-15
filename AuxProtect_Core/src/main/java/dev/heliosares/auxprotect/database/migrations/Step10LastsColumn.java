package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Replays old schema step 10: the lasts table's key column is called name.
 *
 * <p>It runs before the tables are created because the table creation inserts into lasts (name) and
 * would fail on the old column, which the creation code ignores, leaving later reads of name broken.
 */
public final class Step10LastsColumn implements MigrationStep {

    @Override
    public int version() {
        return 10;
    }

    @Override
    public boolean hasPreTable() {
        return true;
    }

    @Override
    public void preTable(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection c = ctx.getConnection();
        String lasts = Table.AUXPROTECT_LASTS.toString();
        if (sql.tableExists(c, lasts) && sql.columnExists(c, lasts, "key") && !sql.columnExists(c, lasts, "name")) {
            sql.execute(c, sql.isMySQL() ? "ALTER TABLE " + lasts + " CHANGE COLUMN `key` name SMALLINT"
                    : "ALTER TABLE " + lasts + " RENAME COLUMN `key` TO name");
        }
    }
}
