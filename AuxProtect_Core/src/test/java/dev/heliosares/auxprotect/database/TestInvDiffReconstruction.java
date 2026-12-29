package dev.heliosares.auxprotect.database;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A replacement stored without a count keeps the count the slot had, and a slot emptied to zero stays empty.
 */
public class TestInvDiffReconstruction {

    private static final byte[] DIAMONDS = "diamond".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OTHER = "other".getBytes(StandardCharsets.UTF_8);
    private static final byte[] EMERALDS = "emerald".getBytes(StandardCharsets.UTF_8);

    private static InvDiffReconstruction.SlotState slotZero(InvDiffReconstruction.DiffRow... newestFirst) {
        return InvDiffReconstruction.reconstruct(List.of(newestFirst)).get(0);
    }

    @Test
    public void swapWithoutCount_takesTheCountOfTheOlderRow() {
        InvDiffReconstruction.SlotState state = slotZero(
                new InvDiffReconstruction.DiffRow(0, null, 7, EMERALDS),
                new InvDiffReconstruction.DiffRow(1, 9, null, OTHER),
                new InvDiffReconstruction.DiffRow(0, 5, 3, DIAMONDS));

        assertArrayEquals("the newest row's item wins", EMERALDS, state.blob());
        assertEquals(7, (int) state.damage());
        assertEquals(5, InvDiffReconstruction.resolveAmount(state, 64));
    }

    @Test
    public void twoSwapsWithoutCount_takeTheLastKnownCount() {
        InvDiffReconstruction.SlotState state = slotZero(
                new InvDiffReconstruction.DiffRow(0, null, null, EMERALDS),
                new InvDiffReconstruction.DiffRow(0, null, null, DIAMONDS),
                new InvDiffReconstruction.DiffRow(0, 12, null, null),
                new InvDiffReconstruction.DiffRow(0, 5, null, OTHER));
        assertArrayEquals(EMERALDS, state.blob());
        assertEquals(12, InvDiffReconstruction.resolveAmount(state, 64));
    }

    @Test
    public void swapWithoutCount_followedByACountChange_usesTheNewerCount() {
        InvDiffReconstruction.SlotState state = slotZero(
                new InvDiffReconstruction.DiffRow(0, 3, null, null),
                new InvDiffReconstruction.DiffRow(0, null, null, EMERALDS),
                new InvDiffReconstruction.DiffRow(0, 5, null, DIAMONDS));
        assertArrayEquals(EMERALDS, state.blob());
        assertEquals(3, InvDiffReconstruction.resolveAmount(state, 64));
    }

    @Test
    public void swapWithoutCount_withOnlyTheSnapshotBefore_usesTheSnapshotsCount() {
        InvDiffReconstruction.SlotState state = slotZero(new InvDiffReconstruction.DiffRow(0, null, null, EMERALDS));
        assertTrue(state.baseCount());
        assertArrayEquals(EMERALDS, state.blob());
        assertEquals(64, InvDiffReconstruction.resolveAmount(state, 64));
    }

    @Test
    public void swapWithoutCount_afterAnEmptySlot_isOneItem() {
        InvDiffReconstruction.SlotState state = slotZero(
                new InvDiffReconstruction.DiffRow(0, null, null, EMERALDS),
                new InvDiffReconstruction.DiffRow(0, 0, null, null));
        assertEquals(1, InvDiffReconstruction.resolveAmount(state, 64));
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
