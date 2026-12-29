package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SingleItemEntry;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseLootEvent;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;

/**
 * Logs loot dispensed by blocks; registered only on servers that have the event.
 */
public class LootDispenseListener implements Listener {
    private final AuxProtectSpigot plugin;

    public LootDispenseListener(AuxProtectSpigot plugin) {
        this.plugin = plugin;
    }

    @EventHandler(ignoreCancelled = true)
    public void on(BlockDispenseLootEvent e) {
        for (ItemStack loot : e.getDispensedLoot()) {
            SingleItemEntry sie = new SingleItemEntry(
                    "#" + e.getBlock().getType(),
                    EntryAction.DROP,
                    false,
                    e.getBlock().getLocation(),
                    loot.getType().toString().toLowerCase(Locale.ROOT),
                    "",
                    loot
            );
            plugin.add(sie);
        }
    }
}
