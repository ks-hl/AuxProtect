package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Part of step 20. Moves the chat message body from the old target column into data and adds the
 * target_id column the rest of the schema uses.
 */
public final class ChatRewrite {

    public void run(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection connection = ctx.getConnection();
        final String chat = Table.AUXPROTECT_CHAT.toString();
        if (!sql.tableExists(connection, chat)) return;
        if (!sql.columnExists(connection, chat, "data")) {
            if (sql.isMySQL()) {
                sql.execute(connection, "ALTER TABLE " + chat + " CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci");
                sql.execute(connection, "ALTER TABLE " + chat + " ADD COLUMN data LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci");
            } else {
                sql.execute(connection, "ALTER TABLE " + chat + " ADD COLUMN data LONGTEXT");
            }
        }
        if (!sql.columnExists(connection, chat, "target_id")) {
            sql.execute(connection, "ALTER TABLE " + chat + " ADD COLUMN target_id INTEGER");
        }
        if (sql.columnExists(connection, chat, "target")) {
            // data may already exist from a partially completed run and still be empty.
            sql.execute(connection, "UPDATE " + chat + " SET data=target WHERE (data IS NULL OR data='') AND target IS NOT NULL");
            sql.execute(connection, "ALTER TABLE " + chat + " DROP COLUMN target");
            ctx.getPlugin().info("Moved chat targets into data");
        }
    }
}
