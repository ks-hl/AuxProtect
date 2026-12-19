package dev.heliosares.auxprotect.database.migrations;

import java.sql.SQLException;

/**
 * Schema step 20. Versions 16-19 never shipped, so a database at 15-19 starts here; step 20 folds
 * their phases and is idempotent, so a start that dies half way through simply runs the same phases
 * again.
 *
 * <p>A database that started below schema 15 also converts its old shop rows after the longterm rewrite; the start is remembered in the migration task table, so a restart after a failure still converts them.
 *
 * <p>Before the tables are created it scales the timestamps and resolves duplicate ones. After they
 * exist it adds the blob columns, merges uids, rewrites chat and longterm, normalizes the historical
 * session addresses, runs the test failure hook and finally enforces one timestamp per row.
 */
public final class Step20 implements MigrationStep {

    @Override
    public int version() {
        return 20;
    }

    @Override
    public boolean hasPreTable() {
        return true;
    }

    @Override
    public boolean hasPostTable() {
        return true;
    }

    @Override
    public void preTable(MigrationContext ctx) throws SQLException {
        // Order matters: dedupe works on scaled values, so it must run after scaling.
        new TimestampScaling().run(ctx);
        new TimestampDedupe().run(ctx);
    }

    @Override
    public void postTable(MigrationContext ctx) throws SQLException {
        new BlobColumns().run(ctx);
        new UidMerge().run(ctx);
        new ChatRewrite().run(ctx);
        new LongtermRewrite().run(ctx);
        if (ctx.isShopRowsPending() || (ctx.getStartVersion() > 0 && ctx.getStartVersion() < 15))
            new ShopRowConversion().run(ctx);
        new SessionNormalization().run(ctx);
        ctx.runFailureHook();
        new UniqueTime().run(ctx);
    }
}
