package dev.heliosares.auxprotect.database.transfer;

import dev.heliosares.auxprotect.database.Table;
import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * File names an admin may type, and the prefix rules that identify AuxProtect tables.
 */
public class TestTransferNames {
    private static final File DIR = new File("/tmp/auxprotect-transfer");

    @Test
    public void resolve_validNames_arePlacedInDatabaseDirectory() {
        assertEquals(new File(DIR, "a.db"), TransferNames.resolve(DIR, "a"));
        assertEquals(new File(DIR, "a.db"), TransferNames.resolve(DIR, "a.db"));
        assertEquals(new File(DIR, "my-export_1.db"), TransferNames.resolve(DIR, "my-export_1"));
        assertEquals(new File(DIR, "backup.sqlite"), TransferNames.resolve(DIR, "backup.sqlite"));
    }

    @Test
    public void resolve_nameWithDot_doesNotGetDbAppended() {
        assertEquals(new File(DIR, "x.y.z"), TransferNames.resolve(DIR, "x.y.z"));
    }

    @Test
    public void resolve_invalidNames_throwWithMessage() {
        for (String name : new String[]{"../x", "a/b", "a\\b", ".hidden", "", "a..b", "sub/dir", "-flag", null}) {
            IllegalArgumentException e = assertThrows("expected " + name + " to be rejected",
                    IllegalArgumentException.class, () -> TransferNames.resolve(DIR, name));
            assertEquals("Invalid file name.", e.getMessage());
        }
    }

    @Test
    public void isAuxProtectTable_plainPrefix_acceptsCoreTablesAndRejectsOthers() {
        assertTrue(TransferNames.isAuxProtectTable("auxprotect_main", ""));
        assertTrue(TransferNames.isAuxProtectTable("AUXPROTECT_MAIN", ""));
        assertFalse("unrelated plugin tables must not be copied",
                TransferNames.isAuxProtectTable("otherplugin_x", ""));
        assertFalse("the migration lock table is never copied",
                TransferNames.isAuxProtectTable("auxprotect_migration_lock", ""));
        assertFalse("an interrupted migration's temporary table is never copied",
                TransferNames.isAuxProtectTable("auxprotect_uids_aptemp", ""));
    }

    @Test
    public void isAuxProtectTable_configuredPrefix_matchesPrefixedNamesOnly() {
        assertTrue(TransferNames.isAuxProtectTable("srv1_auxprotect_main", "srv1_"));
        assertTrue("the prefix may be given without its underscore",
                TransferNames.isAuxProtectTable("srv1_auxprotect_main", "srv1"));
        assertFalse("a bare table does not belong to a prefixed database",
                TransferNames.isAuxProtectTable("auxprotect_main", "srv1_"));
        assertFalse(TransferNames.isAuxProtectTable("srv1_auxprotect_migration_lock", "srv1_"));
        assertFalse(TransferNames.isAuxProtectTable("srv1_auxprotect_uids_aptemp", "srv1_"));
    }

    @Test
    public void baseName_configuredPrefix_stripsPrefixAndLowercases() {
        assertEquals("auxprotect_main", TransferNames.baseName("srv1_auxprotect_main", "srv1_"));
        assertEquals("auxprotect_main", TransferNames.baseName("SRV1_AUXPROTECT_MAIN", "srv1_"));
        assertEquals("auxprotect_main", TransferNames.baseName("auxprotect_main", ""));
        assertEquals("auxprotect_main", TransferNames.baseName("auxprotect_main", null));
    }

    @Test
    public void actualName_prefix_isCaseInsensitiveAndPrefixed() {
        assertEquals("srv1_auxprotect_main", TransferNames.actualName("auxprotect_main", "srv1_"));
        assertEquals("srv1_auxprotect_main", TransferNames.actualName("AUXPROTECT_MAIN", "srv1"));
        assertEquals("auxprotect_main", TransferNames.actualName("AUXPROTECT_MAIN", null));
    }

    @Test
    public void bookkeepingTableNames_matchTheTableEnum() {
        assertEquals(Table.AUXPROTECT_VERSION.name().toLowerCase(), TransferNames.VERSION_TABLE);
        assertEquals(Table.AUXPROTECT_LASTS.name().toLowerCase(), TransferNames.LASTS_TABLE);
        assertTrue(TransferNames.isBookkeepingTable("auxprotect_version", ""));
        assertTrue(TransferNames.isBookkeepingTable("srv_auxprotect_lasts", "srv_"));
        assertFalse(TransferNames.isBookkeepingTable("auxprotect_main", ""));
    }

    @Test
    public void normalizePrefix_matchesSQLManagerPrefixRule() {
        assertEquals("", TransferNames.normalizePrefix(null));
        assertEquals("", TransferNames.normalizePrefix(""));
        assertEquals("ap_", TransferNames.normalizePrefix("ap"));
        assertEquals("my_server_", TransferNames.normalizePrefix("my server"));
        assertEquals("ap_", TransferNames.normalizePrefix("ap_"));
    }
}
