package dev.heliosares.auxprotect.utils;

import org.bukkit.entity.Player;

public class Experience {
    /**
     * Calculate a player's total experience based on level and progress to next.
     *
     * @param player the Player
     * @return the amount of experience the Player has
     * @see <a
     * href=http://minecraft.gamepedia.com/Experience#Leveling_up>Experience#Leveling_up</a>
     */
    public static int getTotalExp(Player player) {
        return getTotalExp(player.getLevel(), player.getExp(), player.getExpToLevel());
    }

    static int getTotalExp(int level, float bar, int expToLevel) {
        return getExpFromLevel(level) + Math.round(bar * expToLevel);
    }

    /**
     * Calculate total experience based on level.
     *
     * @param level the level
     * @return the total experience calculated
     * @see <a
     * href=http://minecraft.gamepedia.com/Experience#Leveling_up>Experience#Leveling_up</a>
     */
    public static int getExpFromLevel(int level) {
        return (int) Math.min(Integer.MAX_VALUE, exactExpFromLevel(level));
    }

    private static long exactExpFromLevel(long level) {
        if (level > 31) {
            return (9 * level * level - 325 * level + 4440) / 2;
        }
        if (level > 16) {
            return (5 * level * level - 81 * level + 720) / 2;
        }
        return level * level + 6 * level;
    }

    /**
     * Calculate level based on total experience.
     *
     * @param exp the total experience
     * @return the level calculated
     */
    public static double getLevelFromExp(long exp) {
        if (exp > 1507) {
            return (325D / 18D) + Math.sqrt((2 / 9D) * (exp - (54215D / 72D)));
        }
        if (exp > 352) {
            return 8.1 + Math.sqrt(0.4 * (exp - (7839 / 40D)));
        }
        if (exp > 0) {
            return Math.sqrt(exp + 9D) - 3;
        }
        return 0;
    }

    public static void setExp(Player player, int exp) {
        if (exp < 0) {
            exp = 0;
        }

        Progress progress = progress(exp);
        player.setLevel(progress.level());
        player.setExp(progress.bar());
    }

    /**
     * A level and how full the bar towards the next one is, from 0 to 1.
     */
    record Progress(int level, float bar) {
    }

    static Progress progress(int exp) {
        // The curve can be off by a rounding error at a border, so the level is corrected with the exact totals.
        int level = (int) getLevelFromExp(exp);
        while (level > 0 && exactExpFromLevel(level) > exp) level--;
        while (exactExpFromLevel(level + 1L) <= exp) level++;
        long from = exactExpFromLevel(level);
        long next = exactExpFromLevel(level + 1L);
        return new Progress(level, (float) (exp - from) / (next - from));
    }
}
