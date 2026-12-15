package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Snowflake;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Part of step 20. Scales every timestamp exactly once, into the snowflake domain the rest of the
 * migration works in; the magnitude guard makes a second run a no-op.
 */
public final class TimestampScaling {
    /**
     * Times below this are raw milliseconds; anything above is already a scaled snowflake.
     */
    private static final long UNSCALED_LIMIT = 100_000_000_000_000L;

    public void run(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection connection = ctx.getConnection();
        for (Table table : Table.values()) {
            if (!table.hasAPEntries() && table != Table.AUXPROTECT_INVDIFF) continue;
            if (!sql.tableExists(connection, table.toString())) continue;
            int rows = sql.executeReturnRows(connection, "UPDATE " + table + " SET time=time*? WHERE time<?",
                    Snowflake.COUNTER_FACTOR, UNSCALED_LIMIT);
            if (rows > 0) {
                ctx.getPlugin().info("Scaled " + rows + " timestamps in " + table);
            }
        }
    }
}
