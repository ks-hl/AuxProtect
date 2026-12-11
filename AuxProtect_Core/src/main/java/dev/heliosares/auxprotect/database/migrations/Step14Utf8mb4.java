package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * Replays old schema step 14: converts the tables that held text in the old layouts to utf8mb4 on MySQL.
 *
 * <p>Releases before 1.2.8 created every table in the server default character set. It runs before the
 * tables are created so the text columns are utf8mb4 before step 20 rewrites chat and longterm. Nothing
 * happens on SQLite.
 */
public final class Step14Utf8mb4 implements MigrationStep {
    private static final List<Table> TABLES = List.of(Table.AUXPROTECT_MAIN, Table.AUXPROTECT_SPAM,
            Table.AUXPROTECT_LONGTERM, Table.AUXPROTECT_INVENTORY, Table.AUXPROTECT_COMMANDS, Table.AUXPROTECT_CHAT,
            Table.AUXPROTECT_TOWNY, Table.AUXPROTECT_API, Table.AUXPROTECT_XRAY);

    @Override
    public int version() {
        return 14;
    }

    @Override
    public boolean necessary() {
        return true;
    }

    @Override
    public boolean hasPreTable() {
        return true;
    }

    @Override
    public void preTable(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        if (!sql.isMySQL()) return;
        Connection c = ctx.getConnection();
        for (Table table : TABLES) {
            String name = table.toString();
            if (!sql.tableExists(c, name)) continue;
            String collation = null;
            try (PreparedStatement ps = c.prepareStatement("SELECT TABLE_COLLATION FROM information_schema.TABLES "
                    + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?")) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) collation = rs.getString(1);
                }
            }
            if (collation != null && collation.startsWith("utf8mb4")) continue;
            sql.execute(c, "ALTER TABLE " + name + " CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci");
            ctx.getPlugin().info("Converted " + name + " to utf8mb4");
        }
    }
}
