package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Replays old schema step 8: the invblob table gets blobid/ablob/hash columns, and the inventory table
 * gets blobid/damage/qty and links its snapshots by blobid instead of the hasblob flag.
 *
 * <p>It runs before the tables are created because the blob table creation indexes blobid and hash, which
 * fails on the old (time, blob) layout, and because step 20 scales inventory.time, so the link blobid=time
 * has to be copied while both are still milliseconds.
 */
public final class Step8LegacyBlobLayout implements MigrationStep {

    @Override
    public int version() {
        return 8;
    }

    @Override
    public boolean hasPreTable() {
        return true;
    }

    @Override
    public void preTable(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection c = ctx.getConnection();
        boolean mysql = sql.isMySQL();
        String invblob = Table.AUXPROTECT_INVBLOB.toString();
        String inventory = Table.AUXPROTECT_INVENTORY.toString();
        if (sql.tableExists(c, invblob)) {
            if (sql.columnExists(c, invblob, "time") && !sql.columnExists(c, invblob, "blobid")) {
                sql.execute(c, mysql ? "ALTER TABLE " + invblob + " CHANGE COLUMN time blobid BIGINT"
                        : "ALTER TABLE " + invblob + " RENAME COLUMN time TO blobid");
            }
            if (sql.columnExists(c, invblob, "blob") && !sql.columnExists(c, invblob, "ablob")) {
                sql.execute(c, mysql ? "ALTER TABLE " + invblob + " CHANGE COLUMN `blob` ablob MEDIUMBLOB"
                        : "ALTER TABLE " + invblob + " RENAME COLUMN `blob` TO ablob");
            }
            if (!sql.columnExists(c, invblob, "hash")) {
                sql.execute(c, "ALTER TABLE " + invblob + " ADD COLUMN hash INT");
            }
        }
        if (sql.tableExists(c, inventory)) {
            if (!sql.columnExists(c, inventory, "blobid"))
                sql.execute(c, "ALTER TABLE " + inventory + " ADD COLUMN blobid BIGINT");
            if (!sql.columnExists(c, inventory, "damage"))
                sql.execute(c, "ALTER TABLE " + inventory + " ADD COLUMN damage INT");
            if (!sql.columnExists(c, inventory, "qty"))
                sql.execute(c, "ALTER TABLE " + inventory + " ADD COLUMN qty INT");
            if (sql.columnExists(c, inventory, "hasblob")) {
                sql.execute(c, "UPDATE " + inventory + " SET blobid=time WHERE hasblob=1");
                sql.execute(c, "UPDATE " + inventory + " SET hasblob=NULL WHERE hasblob IS NOT NULL");
            }
        }
    }
}
