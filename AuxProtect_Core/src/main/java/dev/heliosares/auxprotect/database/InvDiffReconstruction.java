package dev.heliosares.auxprotect.database;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Rebuilds one inventory slot from its diff rows.
 *
 * <p>A diff row describes what changed in a slot: the quantity after the change, the damage value and
 * the serialised item. Reading rows newest first, the newest row that carries an item decides the
 * slot's item and damage. Its count is the count of a newer count-only row for the slot when there is
 * one, otherwise its own quantity. Versions before 2.1 stored no quantity for a replacement that keeps
 * the count, and the stored item always has amount 1, so such a row means "the same count as before":
 * the count of the next older row that has one, or the base snapshot's when there is none. A quantity
 * of zero or less ends the slot empty.
 *
 * <p>Kept free of SQL and of Bukkit types so it can be tested directly; the blobs are already
 * decoded by the caller.
 */
public final class InvDiffReconstruction {

    private InvDiffReconstruction() {
    }

    /**
     * A single diff row, as read from the database.
     */
    public record DiffRow(int slot, Integer qty, Integer damage, byte[] blob) {
    }

    /**
     * The state a slot ends up in. With {@code baseCount} the count is the one the base snapshot had in the slot and
     * qty is null.
     */
    public record SlotState(Integer qty, Integer damage, byte[] blob, boolean baseCount) {
        private SlotState(Integer qty, Integer damage, byte[] blob) {
            this(qty, damage, blob, false);
        }

        /**
         * A quantity of zero (or less) means the slot was emptied.
         */
        public boolean emptied() {
            return qty != null && qty <= 0;
        }
    }

    /**
     * @param newestFirst diff rows ordered newest first
     * @return the final state of every slot that has diff rows
     */
    public static Map<Integer, SlotState> reconstruct(List<DiffRow> newestFirst) {
        Map<Integer, SlotState> states = new LinkedHashMap<>();
        Map<Integer, SlotState> quantityOnly = new LinkedHashMap<>();

        for (int i = 0; i < newestFirst.size(); i++) {
            DiffRow row = newestFirst.get(i);
            if (states.containsKey(row.slot())) {
                continue; // already decided by a newer row
            }
            if (row.qty() != null && row.qty() <= 0) {
                states.put(row.slot(), new SlotState(row.qty(), row.damage(), null));
                continue;
            }
            if (row.blob() != null) {
                SlotState newer = quantityOnly.remove(row.slot());
                Integer qty = newer != null ? newer.qty() : row.qty();
                if (qty == null) qty = olderCount(newestFirst, i);
                states.put(row.slot(), new SlotState(qty, row.damage(), row.blob(), qty == null));
                continue;
            }
            if (row.qty() != null) {
                quantityOnly.putIfAbsent(row.slot(), new SlotState(row.qty(), row.damage(), null));
            }
        }

        // Slots that only ever changed count keep the item they already had.
        quantityOnly.forEach(states::putIfAbsent);
        return states;
    }

    /**
     * The count the slot had before the row at the index, or null when no older row holds one.
     */
    private static Integer olderCount(List<DiffRow> newestFirst, int index) {
        int slot = newestFirst.get(index).slot();
        for (DiffRow older : newestFirst.subList(index + 1, newestFirst.size())) {
            // An empty slot cannot be replaced by the same count; if it is stored that way, one item is there.
            if (older.slot() == slot && older.qty() != null) return Math.max(1, older.qty());
        }
        return null;
    }

    /**
     * The amount the slot's item ends up with, given what the base snapshot held in the slot.
     */
    public static int resolveAmount(SlotState state, int baseAmount) {
        return state.qty() == null ? baseAmount : state.qty();
    }
}
