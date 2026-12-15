package dev.heliosares.auxprotect.utils;

import dev.heliosares.auxprotect.core.Parameters;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.Table;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class TestEntryActionSchema {
    @Test
    public void testEntryActionSchema() {
        EntryAction.values(); // just need to access the class because it's self-validating upon static initialization
    }

    @Test
    public void getAction_swing_roundTripsNameIdAndTable() {
        assertAction(EntryAction.SWING, "swing", 269);
    }

    @Test
    public void getAction_hotbar_roundTripsNameIdAndTable() {
        assertAction(EntryAction.HOTBAR, "hotbar", 270);
    }

    @Test
    public void lookupAction_isSingleStateOnTheLookupTable() {
        assertEquals("lookup", EntryAction.LOOKUP.toString());
        assertEquals("single-state action", 1600, EntryAction.LOOKUP.getId(false));
        assertEquals("single-state action", 1600, EntryAction.LOOKUP.getId(true));
        assertSame(Table.AUXPROTECT_LOOKUPS, EntryAction.LOOKUP.getTable());
        assertSame(EntryAction.LOOKUP, EntryAction.getAction("lookup"));
        assertSame(EntryAction.LOOKUP, EntryAction.getAction(Table.AUXPROTECT_LOOKUPS, 1600));
        assertEquals("auxprotect.admin", EntryAction.LOOKUP.getNode());
    }

    @Test
    public void rollbackAction_isSingleStateOnTheMainTable() {
        assertMainAction(EntryAction.ROLLBACK, "rollback", 145);
    }

    @Test
    public void restoreAction_isSingleStateOnTheMainTable() {
        assertMainAction(EntryAction.RESTORE, "restore", 146);
    }

    @Test
    public void parseEntryActions_swingAndHotbar_returnsBothInSpam() throws Exception {
        Map<EntryAction, Integer> parsed = Parameters.parseEntryActions("swing,hotbar");
        assertEquals(2, parsed.size());
        assertEquals(Integer.valueOf(0), parsed.get(EntryAction.SWING));
        assertEquals(Integer.valueOf(0), parsed.get(EntryAction.HOTBAR));
        assertSame(Table.AUXPROTECT_SPAM, EntryAction.SWING.getTable());
        assertSame(Table.AUXPROTECT_SPAM, EntryAction.HOTBAR.getTable());
    }

    private static void assertMainAction(EntryAction action, String name, int id) {
        assertSame(action, EntryAction.getAction(name));
        assertEquals(name, action.toString());
        assertEquals("single-state action", id, action.getId(false));
        assertEquals("single-state action", id, action.getId(true));
        assertSame(Table.AUXPROTECT_MAIN, action.getTable());
        assertSame(action, EntryAction.getAction(Table.AUXPROTECT_MAIN, id));
        assertEquals("auxprotect.lookup.action." + name, action.getNode());
    }

    private static void assertAction(EntryAction action, String name, int id) {
        assertSame(action, EntryAction.getAction(name));
        assertEquals(name, action.toString());
        assertEquals("id", id, action.getId(false));
        assertEquals("single-state actions use one id for both states", id, action.getId(true));
        assertSame(Table.AUXPROTECT_SPAM, action.getTable());
        assertSame(action, EntryAction.getAction(Table.AUXPROTECT_SPAM, id));
        assertEquals("auxprotect.lookup.action." + name, action.getNode());
    }
}
