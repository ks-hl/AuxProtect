package dev.heliosares.auxprotect.utils;

import org.bukkit.entity.HumanEntity;
import org.bukkit.inventory.Inventory;

/**
 * Reads the open menu on every server version.
 *
 * <p>InventoryView is a class up to 1.20 and an interface from 1.21 on, so a call compiled against one of them throws
 * IncompatibleClassChangeError on the other.
 */
public final class InventoryUtil {
    private InventoryUtil() {
    }

    public static Inventory getTopInventory(HumanEntity player) {
        if (MinecraftVersion.serverIsAtLeast("1.21")) {
            return InventoryUtil_1_21.getTopInventory(player);
        }
        return InventoryUtil_1_20.getTopInventory(player);
    }
}
