package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.PlatformType;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * MySQL's BLOB type caps a value at 65535 bytes, so a row of a large SQLite database does not fit
 * and the transfer import fails with "Data too long for column 'ablob'". Every table that stores an
 * ablob therefore has to declare it as MEDIUMBLOB. SQLite has no length cap and keeps BLOB
 * affinity for the type, so the same DDL serves both.
 */
public class TestBlobColumnType {

    @Test
    public void getColumns_everyBlobTable_declaresMediumBlob() {
        int checked = 0;
        for (Table table : Table.values()) {
            if (!table.hasBlob()) continue;
            checked++;
            assertEquals(table + ": ablob column type", "MEDIUMBLOB",
                    table.getColumns(PlatformType.SPIGOT).get("ablob"));
        }
        assertTrue("the loop must check at least one blob table", checked > 0);
    }

    @Test
    public void getColumns_isMediumBlobOnEveryPlatform() {
        for (Table table : Table.values()) {
            if (!table.hasBlob()) continue;
            for (PlatformType platform : new PlatformType[]{PlatformType.SPIGOT, PlatformType.VELOCITY}) {
                assertEquals(table + ": ablob column type on " + platform, "MEDIUMBLOB",
                        table.getColumns(platform).get("ablob"));
            }
        }
    }
}
