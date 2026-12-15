package dev.heliosares.auxprotect.database;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Rebuilds one inventory slot from its diff rows.
 *
 * <p>A diff row describes what changed in a slot: the quantity after the change (null when the
 * count was not part of the change, which is the case for a replacement that keeps the same count),
 * the damage value and the serialised item. Reading rows newest first, the newest row that carries an
 * item decides the slot's item and damage. Its count is the count of a newer count-only row for the
 * slot when there is one, otherwise its own quantity (possibly null). A count from a row older than
 * the item row is never used, because that would give a replaced item the previous item's amount.
 * A quantity of zero or less ends the slot empty.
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
     * The state a slot ends up in. A null qty means "leave the item's own amount alone".
     */
    public record SlotState(Integer qty, Integer damage, byte[] blob) {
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

        for (DiffRow row : newestFirst) {
            if (states.containsKey(row.slot())) {
                continue; // already decided by a newer row
            }
            if (row.qty() != null && row.qty() <= 0) {
                states.put(row.slot(), new SlotState(row.qty(), row.damage(), null));
                continue;
            }
            if (row.blob() != null) {
                // The row's own quantity, even when that is null: a replacement that keeps its
                // count is logged without one.
                SlotState newer = quantityOnly.remove(row.slot());
                Integer qty = newer != null ? newer.qty() : row.qty();
                states.put(row.slot(), new SlotState(qty, row.damage(), row.blob()));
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
     * The item's amount to use: the diff's quantity when it has one, otherwise its own amount.
     */
    public static int resolveAmount(Integer qty, int ownAmount) {
        return qty == null ? ownAmount : qty;
    }
}
