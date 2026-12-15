package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Replays old schema step 12: bucket use, logged in the main table as action ids 10 (off) and 11 (on),
 * moves to the inventory table as the bucket action.
 *
 * <p>Only databases below schema 12 run it, so stray 10/11 rows in a newer database are left alone, as the
 * 1.3.3 upgrade leaves them. It runs before the tables are created so the moved rows are in the inventory
 * table before step 20's duplicate-timestamp phase.
 */
public final class Step12BucketRows implements MigrationStep {

    @Override
    public int version() {
        return 12;
    }

    @Override
    public boolean hasPreTable() {
        return true;
    }

    @Override
    public void preTable(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection c = ctx.getConnection();
        String main = Table.AUXPROTECT_MAIN.toString();
        String inventory = Table.AUXPROTECT_INVENTORY.toString();
        if (!sql.tableExists(c, main) || !sql.tableExists(c, inventory)) return;
        sql.execute(c, "INSERT INTO " + inventory + " (time, uid, action_id, world_id, x, y, z, target_id, data) "
                + "SELECT time, uid, CASE action_id WHEN 10 THEN " + EntryAction.BUCKET.id + " ELSE "
                + EntryAction.BUCKET.idPos + " END, world_id, x, y, z, target_id, data FROM " + main
                + " WHERE action_id IN (10, 11)");
        int n = sql.executeReturnRows(c, "DELETE FROM " + main + " WHERE action_id IN (10, 11)");
        if (n > 0) ctx.getPlugin().info("Moved " + n + " bucket entries to the inventory table");
    }
}
