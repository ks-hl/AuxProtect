package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.database.TransactionEntry;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A trade of several items is logged with one cost per item, which add up to what was paid.
 */
class TestShopRows {
    private static void assertAddsUp(String total, double[] costs) {
        BigDecimal sum = BigDecimal.ZERO;
        for (double cost : costs) {
            assertTrue(cost >= 0, "negative cost " + cost);
            sum = sum.add(BigDecimal.valueOf(cost));
        }
        assertEquals(0, new BigDecimal(total).compareTo(sum), "sum was " + sum);
    }

    @Test
    void split_oneItem_takesTheTotal() {
        assertArrayEquals(new double[]{12.345}, ShopRows.split(12.345, new Double[]{3.0}, new int[]{5}));
    }

    @Test
    void split_prices_areTheWeights() {
        // 30 and 10 of 40: three quarters and one quarter of 20, whatever the amounts are
        assertArrayEquals(new double[]{15, 5}, ShopRows.split(20, new Double[]{30.0, 10.0}, new int[]{1, 64}));
    }

    @Test
    void split_unevenShares_lastRowTakesTheRest() {
        double[] costs = ShopRows.split(10, new Double[]{1.0, 1.0, 1.0}, new int[]{1, 1, 1});

        assertArrayEquals(new double[]{3.33, 3.33, 3.34}, costs);
        assertAddsUp("10", costs);
    }

    @Test
    void split_sharesRoundedUpBeyondTheTotal_neverNegative() {
        double[] costs = ShopRows.split(0.05, new Double[]{1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0}, new int[10]);

        assertAddsUp("0.05", costs);
    }

    @Test
    void split_priceMissingNegativeOrNotANumber_usesTheAmounts() {
        // 1 and 3 of 4 items
        double[] byAmount = {2, 6};
        int[] amounts = {1, 3};
        for (Double unknown : new Double[]{null, -1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertArrayEquals(byAmount, ShopRows.split(8, new Double[]{5.0, unknown}, amounts), "price " + unknown);
        }
        assertArrayEquals(byAmount, ShopRows.split(8, new Double[]{0.0, 0.0}, amounts));
    }

    @Test
    void split_freeItemAmongPaidOnes_costsNothing() {
        assertArrayEquals(new double[]{0, 8}, ShopRows.split(8, new Double[]{0.0, 2.0}, new int[]{60, 1}));
    }

    @Test
    void split_noWeightsAtAll_stillAddsUp() {
        assertAddsUp("8", ShopRows.split(8, new Double[]{null, null}, new int[]{0, 0}));
    }

    @Test
    void isCompleted_refusedOrPartial_false() {
        assertTrue(ShopRows.isCompleted("SUCCESS"));
        assertTrue(ShopRows.isCompleted("SUCCESS_COMMANDS_EXECUTED"));
        assertFalse(ShopRows.isCompleted("INSUFFICIENT_FUNDS"));
        assertFalse(ShopRows.isCompleted("NOT_ALL_ITEMS_ADDED"));
    }

    @Test
    void toQuantity_moreThanTheColumnHolds_isLimited() {
        assertEquals(2304, TransactionEntry.toQuantity(2304));
        assertEquals(Short.MAX_VALUE, TransactionEntry.toQuantity(32767));
        assertEquals(Short.MAX_VALUE, TransactionEntry.toQuantity(32768));
        assertEquals(Short.MAX_VALUE, TransactionEntry.toQuantity(70000));
    }
}
