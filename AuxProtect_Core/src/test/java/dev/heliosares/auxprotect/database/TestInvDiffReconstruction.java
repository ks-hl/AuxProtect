package dev.heliosares.auxprotect.database;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A replacement keeps the new item's own count instead of inheriting the previous item's, and a
 * slot emptied to zero stays empty.
 */
public class TestInvDiffReconstruction {

    private static final byte[] DIAMONDS = "diamond".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OTHER = "other".getBytes(StandardCharsets.UTF_8);
    private static final byte[] EMERALDS = "emerald".getBytes(StandardCharsets.UTF_8);

    @Test
    public void replacedItemKeepsItsOwnCount() {
        // Newest first: 64 emeralds replace 64 diamonds, and the replacement row carries no qty.
        List<InvDiffReconstruction.DiffRow> rows = List.of(
                new InvDiffReconstruction.DiffRow(0, null, null, EMERALDS),
                new InvDiffReconstruction.DiffRow(0, 64, null, DIAMONDS));

        Map<Integer, InvDiffReconstruction.SlotState> states = InvDiffReconstruction.reconstruct(rows);
        InvDiffReconstruction.SlotState state = states.get(0);

        assertArrayEquals("the newest row's item wins", EMERALDS, state.blob());
        assertNull("the previous row's count must not be borrowed", state.qty());
        assertEquals("the item keeps its own amount", 64,
                InvDiffReconstruction.resolveAmount(state.qty(), 64));
    }

    @Test
    public void slotEmptiedToZeroEndsEmpty() {
        List<InvDiffReconstruction.DiffRow> rows = List.of(
                new InvDiffReconstruction.DiffRow(0, 0, null, null),
                new InvDiffReconstruction.DiffRow(0, 64, null, EMERALDS));

        InvDiffReconstruction.SlotState state = InvDiffReconstruction.reconstruct(rows).get(0);
        assertTrue(state.emptied());
        assertNull(state.blob());
    }

    @Test
    public void unchangedSlotHasNoState() {
        assertTrue(InvDiffReconstruction.reconstruct(List.of()).isEmpty());
    }

    @Test
    public void aNewerCountOnlyRowOverridesTheItemRowsCount() {
        // 64 diamonds were given, then 32 removed: the newer count-only row (32) is the current count.
        List<InvDiffReconstruction.DiffRow> rows = List.of(
                new InvDiffReconstruction.DiffRow(3, 32, null, null),
                new InvDiffReconstruction.DiffRow(3, 64, null, DIAMONDS));

        InvDiffReconstruction.SlotState state = InvDiffReconstruction.reconstruct(rows).get(3);
        assertEquals(32, (int) state.qty());
        assertArrayEquals(DIAMONDS, state.blob());
        assertFalse(state.emptied());
    }

    @Test
    public void anOlderCountOnlyRowDoesNotOverrideTheItemRow() {
        List<InvDiffReconstruction.DiffRow> rows = List.of(
                new InvDiffReconstruction.DiffRow(3, 64, null, DIAMONDS),
                new InvDiffReconstruction.DiffRow(3, 10, null, null));

        InvDiffReconstruction.SlotState state = InvDiffReconstruction.reconstruct(rows).get(3);
        assertEquals(64, (int) state.qty());
        assertArrayEquals(DIAMONDS, state.blob());
    }

    @Test
    public void aNewerEmptyingWinsOverEverythingOlder() {
        List<InvDiffReconstruction.DiffRow> rows = List.of(
                new InvDiffReconstruction.DiffRow(3, 0, null, null),
                new InvDiffReconstruction.DiffRow(3, 64, null, DIAMONDS));

        assertTrue(InvDiffReconstruction.reconstruct(rows).get(3).emptied());
    }

    @Test
    public void countThenItemThenOlderItem() {
        List<InvDiffReconstruction.DiffRow> rows = List.of(
                new InvDiffReconstruction.DiffRow(3, 5, null, null),
                new InvDiffReconstruction.DiffRow(3, 16, null, DIAMONDS),
                new InvDiffReconstruction.DiffRow(3, 64, null, OTHER));

        InvDiffReconstruction.SlotState state = InvDiffReconstruction.reconstruct(rows).get(3);
        assertEquals(5, (int) state.qty());
        assertArrayEquals(DIAMONDS, state.blob());
    }

    @Test
    public void quantityOnlyRowsStillApplyTheirCount() {
        List<InvDiffReconstruction.DiffRow> rows = List.of(
                new InvDiffReconstruction.DiffRow(4, 32, null, null));

        InvDiffReconstruction.SlotState state = InvDiffReconstruction.reconstruct(rows).get(4);
        assertEquals(32, (int) state.qty());
        assertNull("the item stays whatever the base inventory had", state.blob());
    }
}
