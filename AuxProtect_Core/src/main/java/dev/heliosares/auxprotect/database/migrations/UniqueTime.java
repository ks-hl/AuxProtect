package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Part of step 20. After dedupe every entry table can carry a unique index on time. A table that
 * already has one, or that is keyed by time, is left alone; the post-migration index pass later
 * drops a duplicate unique index from a table whose time is the primary key.
 */
public final class UniqueTime {

    public void run(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection connection = ctx.getConnection();
        for (Table table : Table.values()) {
            if (!table.hasAPEntries()) continue;
            String name = table.toString();
            if (!sql.tableExists(connection, name)) continue;
            String index = "uidx_" + table + "_time";
            if (sql.indexExists(connection, name, index)) continue;
            if (sql.timeIsPrimaryKey(connection, name)) continue;
            sql.createIndexIfAbsent(connection, name, index, true, "time");
            ctx.getPlugin().info("Enforced a unique timestamp on " + name);
        }
    }
}
