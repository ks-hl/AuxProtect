package dev.heliosares.auxprotect.database.migrations;

/**
 * A schema version whose old work is done by a later phase, kept so the version is still stamped in order.
 */
public final class SupersededStep implements MigrationStep {
    private final int version;
    private final String replacedBy;

    public SupersededStep(int version, String replacedBy) {
        this.version = version;
        this.replacedBy = replacedBy;
    }

    @Override
    public int version() {
        return version;
    }

    @Override
    public boolean necessary() {
        return true;
    }

    /**
     * Describes which later phase does this version's work.
     */
    public String replacedBy() {
        return replacedBy;
    }
}
