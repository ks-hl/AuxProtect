package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Part of step 20. Adds the missing ablob column to every blob table, so rows can carry their
 * payload inline instead of behind a blob id.
 */
public final class BlobColumns {

    public void run(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection connection = ctx.getConnection();
        for (Table table : Table.values()) {
            if (!table.hasBlob()) continue;
            String name = table.toString();
            if (!sql.tableExists(connection, name)) continue;
            if (sql.columnExists(connection, name, "ablob")) continue;
            sql.execute(connection, "ALTER TABLE " + name + " ADD COLUMN ablob MEDIUMBLOB");
        }
    }
}
