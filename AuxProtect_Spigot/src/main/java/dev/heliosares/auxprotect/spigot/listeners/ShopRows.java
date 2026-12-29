package dev.heliosares.auxprotect.spigot.listeners;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Rules for the rows written about a shop trade.
 */
final class ShopRows {
    private static final int DECIMALS = 2;

    private ShopRows() {
    }

    /**
     * Whether a trade with this result was carried out completely.
     */
    static boolean isCompleted(String resultName) {
        return resultName.equals("SUCCESS") || resultName.equals("SUCCESS_COMMANDS_EXECUTED");
    }

    /**
     * Splits the total of a trade of several items into one cost per item, which add up to the total.
     *
     * @param total   what the whole trade cost
     * @param prices  the price of each item for its whole amount; null or negative where it is not known
     * @param amounts the amount of each item, used as weights when the prices cannot be
     */
    static double[] split(double total, Double[] prices, int[] amounts) {
        double[] weights = weights(prices, amounts);
        double sum = 0;
        for (double weight : weights) sum += weight;

        double[] costs = new double[weights.length];
        BigDecimal left = BigDecimal.valueOf(total);
        for (int i = 0; i < costs.length; i++) {
            BigDecimal cost = left;
            if (i < costs.length - 1) {
                double share = sum > 0 ? total * (weights[i] / sum) : 0;
                // Many shares rounded up must not leave a negative cost for the last row
                cost = BigDecimal.valueOf(share).setScale(DECIMALS, RoundingMode.HALF_UP).min(left);
            }
            costs[i] = cost.doubleValue();
            left = left.subtract(cost);
        }
        return costs;
    }

    private static double[] weights(Double[] prices, int[] amounts) {
        double[] weights = new double[prices.length];
        double sum = 0;
        for (int i = 0; i < prices.length; i++) {
            if (prices[i] == null || !Double.isFinite(prices[i]) || prices[i] < 0) return amountsAsWeights(amounts);
            weights[i] = prices[i];
            sum += weights[i];
        }
        return sum > 0 ? weights : amountsAsWeights(amounts);
    }

    private static double[] amountsAsWeights(int[] amounts) {
        double[] weights = new double[amounts.length];
        for (int i = 0; i < amounts.length; i++) weights[i] = Math.max(0, amounts[i]);
        return weights;
    }
}
