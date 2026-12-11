package dev.heliosares.auxprotect.database;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class TestLookupActionMapping {
    @Test
    public void defaultActionId_tablesWithoutActionColumn_mapToTheirAction() {
        assertEquals(EntryAction.COMMAND.id, LookupManager.defaultActionId(Table.AUXPROTECT_COMMANDS));
        assertEquals(EntryAction.CHAT.id, LookupManager.defaultActionId(Table.AUXPROTECT_CHAT));
        assertEquals(EntryAction.VEIN.id, LookupManager.defaultActionId(Table.AUXPROTECT_XRAY));
        assertEquals(EntryAction.LOOKUP.id, LookupManager.defaultActionId(Table.AUXPROTECT_LOOKUPS));
    }

    @Test
    public void defaultActionId_mainTable_isMinusOne() {
        assertEquals(-1, LookupManager.defaultActionId(Table.AUXPROTECT_MAIN));
    }
}
