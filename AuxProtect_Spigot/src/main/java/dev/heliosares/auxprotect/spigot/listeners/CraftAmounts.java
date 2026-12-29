package dev.heliosares.auxprotect.spigot.listeners;

import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;

import java.util.Arrays;

/**
 * How many items a click on the result slot of a crafting menu makes.
 */
final class CraftAmounts {
    private CraftAmounts() {
    }

    /**
     * Whether a click on a result takes nothing, for example because the cursor is occupied.
     */
    static boolean makesNothing(InventoryAction action, ClickType click, boolean cursorHoldsItem) {
        return switch (action) {
            case NOTHING, COLLECT_TO_CURSOR, CLONE_STACK, UNKNOWN -> true;
            default -> cursorHoldsItem && (click == ClickType.DROP || click == ClickType.CONTROL_DROP);
        };
    }

    /**
     * The amount a shift-click makes: it repeats until an ingredient or the room for the result runs out.
     *
     * @param size          how many items one craft makes
     * @param space         how many more of them fit into the player's storage
     * @param smallestStack the smallest ingredient stack
     */
    static int shiftClick(int size, int space, int smallestStack) {
        // The last craft may fit only partly: the rest is dropped, but was made
        int craftsForSpace = (space + size - 1) / size;
        return Math.min(craftsForSpace, smallestStack) * size;
    }

    /**
     * The amount a click made that used up an ingredient stack from one amount to another.
     */
    static int used(int size, int before, int after) {
        return Math.max(1, before - after) * size;
    }

    /**
     * Splits an amount into full stacks and one with the rest.
     */
    static int[] stacks(int amount, int maxStack) {
        int[] stacks = new int[(amount + maxStack - 1) / maxStack];
        Arrays.fill(stacks, maxStack);
        int rest = amount % maxStack;
        if (rest != 0) stacks[stacks.length - 1] = rest;
        return stacks;
    }
}
