package dev.heliosares.auxprotect.spigot.listeners;

import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The logged amount is what a click on the crafting result makes.
 */
class TestCraftAmounts {
    private static final int EMPTY_STORAGE = 36 * 64;

    @Test
    void shiftClick_tenLogs_makesAllPlanks() {
        assertEquals(40, CraftAmounts.shiftClick(4, EMPTY_STORAGE, 10));
    }

    @Test
    void shiftClick_limitedSpace_countsTheCraftThatFitsPartly() {
        assertEquals(8, CraftAmounts.shiftClick(4, 8, 10));
        assertEquals(8, CraftAmounts.shiftClick(4, 5, 10));
        assertEquals(4, CraftAmounts.shiftClick(4, 1, 10));
    }

    @Test
    void shiftClick_fullInventory_makesNothing() {
        assertEquals(0, CraftAmounts.shiftClick(4, 0, 10));
    }

    @Test
    void shiftClick_fireworks_threePerCraft() {
        assertEquals(15, CraftAmounts.shiftClick(3, EMPTY_STORAGE, 5));
    }

    @Test
    void used_craftedOnceOrRepeatedly_countsTheIngredient() {
        assertEquals(4, CraftAmounts.used(4, 10, 9));
        assertEquals(40, CraftAmounts.used(4, 10, 0));
    }

    @Test
    void used_ingredientNotReduced_isOneCraft() {
        assertEquals(4, CraftAmounts.used(4, 10, 10));
        assertEquals(4, CraftAmounts.used(4, 10, 12));
    }

    @Test
    void stacks_fullStacks_haveNoEmptyLastStack() {
        assertArrayEquals(new int[]{64, 64}, CraftAmounts.stacks(128, 64));
        assertArrayEquals(new int[]{64}, CraftAmounts.stacks(64, 64));
    }

    @Test
    void stacks_rest_isTheLastStack() {
        assertArrayEquals(new int[]{64, 64, 2}, CraftAmounts.stacks(130, 64));
        assertArrayEquals(new int[]{3}, CraftAmounts.stacks(3, 64));
    }

    @Test
    void stacks_unstackableItem_isOneEach() {
        assertArrayEquals(new int[]{1}, CraftAmounts.stacks(1, 1));
        assertArrayEquals(new int[]{1, 1, 1}, CraftAmounts.stacks(3, 1));
    }

    @Test
    void makesNothing_actionsThatTakeNothing_true() {
        assertTrue(CraftAmounts.makesNothing(InventoryAction.NOTHING, ClickType.LEFT, true));
        assertTrue(CraftAmounts.makesNothing(InventoryAction.COLLECT_TO_CURSOR, ClickType.DOUBLE_CLICK, true));
        assertTrue(CraftAmounts.makesNothing(InventoryAction.CLONE_STACK, ClickType.MIDDLE, false));
        assertTrue(CraftAmounts.makesNothing(InventoryAction.UNKNOWN, ClickType.UNKNOWN, false));
    }

    @Test
    void makesNothing_dropKey_onlyWithAnOccupiedCursor() {
        assertTrue(CraftAmounts.makesNothing(InventoryAction.DROP_ONE_SLOT, ClickType.DROP, true));
        assertTrue(CraftAmounts.makesNothing(InventoryAction.DROP_ALL_SLOT, ClickType.CONTROL_DROP, true));
        assertFalse(CraftAmounts.makesNothing(InventoryAction.DROP_ONE_SLOT, ClickType.DROP, false));
        assertFalse(CraftAmounts.makesNothing(InventoryAction.DROP_ALL_SLOT, ClickType.CONTROL_DROP, false));
    }

    @Test
    void makesNothing_resultAddedToTheSameItemOnTheCursor_false() {
        assertFalse(CraftAmounts.makesNothing(InventoryAction.PICKUP_ALL, ClickType.LEFT, true));
    }
}
