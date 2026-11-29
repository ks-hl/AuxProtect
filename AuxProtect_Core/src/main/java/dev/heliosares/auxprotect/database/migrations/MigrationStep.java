package dev.heliosares.auxprotect.database.migrations;

import java.sql.SQLException;

/**
 * The contract every schema step implements: one schema version's migration, in the phases the
 * manager runs around the table creation. Not a step itself.
 *
 * <p>The manager plans the steps, takes the backup, holds the migration lock and stamps each
 * version after its post-table phase; a step only does its own work and must not stamp anything.
 */
public interface MigrationStep {

    /** The schema version this step migrates to. */
    int version();

    /** Whether this step has to run at all; a step that is no longer wanted can answer false. */
    default boolean necessary() {
        return true;
    }

    /**
     * Whether a run of this step is worth a pre-migration backup. A step that changes nothing a
     * backup could restore on SQLite, such as widening a column on MySQL, answers false.
     */
    default boolean warrantsBackup() {
        return true;
    }

    /** Whether {@link #preTable(MigrationContext)} has work to do. */
    default boolean hasPreTable() {
        return false;
    }

    /** Whether {@link #postTable(MigrationContext)} has work to do. */
    default boolean hasPostTable() {
        return false;
    }

    /** Runs before the schema is created, while only the existing tables are available. */
    default void preTable(MigrationContext ctx) throws SQLException {
    }

    /** Runs after the schema is created, when every table and column exists. */
    default void postTable(MigrationContext ctx) throws SQLException {
    }
}
