package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Replays old schema step 7: the item-diff blob table gets a hash column holding {@code Arrays.hashCode}
 * of each blob, which the blob lookup uses.
 *
 * <p>It runs before the tables are created because the table creation indexes the hash column. Rows are
 * read in pages with a keyset cursor and written in one batch per page; rows with a NULL blob keep a NULL hash.
 */
public final class Step7InvDiffBlobHash implements MigrationStep {
    private static final int PAGE_SIZE = 1000;
    private final int pageSize;

    public Step7InvDiffBlobHash() {
        this(PAGE_SIZE);
    }

    public Step7InvDiffBlobHash(int pageSize) {
        if (pageSize <= 0) throw new IllegalArgumentException("pageSize must be positive");
        this.pageSize = pageSize;
    }

    @Override
    public int version() {
        return 7;
    }

    @Override
    public boolean hasPreTable() {
        return true;
    }

    private record Hashed(long blobid, int hash) {
    }

    @Override
    public void preTable(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection c = ctx.getConnection();
        String table = Table.AUXPROTECT_INVDIFFBLOB.toString();
        if (!sql.tableExists(c, table) || !sql.columnExists(c, table, "blobid") || !sql.columnExists(c, table, "ablob"))
            return;
        if (!sql.columnExists(c, table, "hash")) sql.execute(c, "ALTER TABLE " + table + " ADD COLUMN hash INT");
        int count;
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM " + table + " WHERE hash IS NULL AND ablob IS NOT NULL");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            count = rs.getInt(1);
        }
        if (count == 0) return;
        ctx.setProgress(0, count);
        long cursor = Long.MIN_VALUE;
        int done = 0;
        while (true) {
            List<Hashed> page = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT blobid, ablob FROM " + table
                    + " WHERE hash IS NULL AND ablob IS NOT NULL AND blobid > ? ORDER BY blobid LIMIT " + pageSize)) {
                ps.setLong(1, cursor);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) page.add(new Hashed(rs.getLong("blobid"), Arrays.hashCode(rs.getBytes("ablob"))));
                }
            }
            if (page.isEmpty()) break;
            sql.executeBatch(c, "UPDATE " + table + " SET hash=? WHERE blobid=?", page, row -> List.of(row.hash(), row.blobid()));
            for (int i = 0; i < page.size(); i++) ctx.incrementComplete();
            done += page.size();
            cursor = page.get(page.size() - 1).blobid();
            if (page.size() < pageSize) break;
        }
        if (done > 0) ctx.getPlugin().info("Hashed " + done + " item blobs in " + table);
    }
}
