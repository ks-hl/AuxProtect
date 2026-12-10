package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SingleItemEntry;
import dev.heliosares.auxprotect.database.SpigotDbEntry;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Raider;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseLootEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingBreakEvent.RemoveCause;
import org.bukkit.event.raid.RaidSpawnWaveEvent;
import org.bukkit.event.raid.RaidTriggerEvent;
import org.bukkit.event.weather.LightningStrikeEvent;
import org.bukkit.inventory.ItemStack;

public class WorldListener implements Listener {

    private final AuxProtectSpigot plugin;

    public WorldListener(AuxProtectSpigot plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLightningStrikeEvent(LightningStrikeEvent e) {
        plugin.add(new SpigotDbEntry("#env", EntryAction.LIGHTNING, false, e.getLightning().getLocation(), "", e.getLightning().isEffect() ? "effect" : ""));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHangingBreakEvent(HangingBreakEvent e) {
        if (e.getCause() == RemoveCause.ENTITY) {
            return;
        }
        if (e.getEntity() instanceof final ItemFrame item) {
            DbEntry entry = new SingleItemEntry("#" + e.getCause().toString().toLowerCase(), EntryAction.ITEMFRAME, false, item.getLocation(), item.getItem().getType().toString().toLowerCase(), "", item.getItem());
            plugin.add(entry);
        }

    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(RaidTriggerEvent e) {
        // The body reads the triggering player, so it runs on the player's thread.
        plugin.getTaskScheduler().runForLater(e.getPlayer(), () -> plugin.add(new SpigotDbEntry(AuxProtectSpigot.getLabel(e.getPlayer()), EntryAction.RAIDTRIGGER, false, e.getPlayer().getLocation(), "", "")), 3);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(RaidSpawnWaveEvent e) {
        // Each raider's position is read on that raider's own thread.
        for (Raider raider : e.getRaiders()) {
            plugin.getTaskScheduler().runForLater(raider, () -> plugin.add(new SpigotDbEntry("#raid", EntryAction.RAIDSPAWN, false, raider.getLocation(), AuxProtectSpigot.getLabel(raider), "")), 1);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void on(BlockDispenseLootEvent e) {
        for (ItemStack loot : e.getDispensedLoot()) {
            SingleItemEntry sie = new SingleItemEntry(
                    "#" + e.getBlock().getType(),
                    EntryAction.DROP,
                    false,
                    e.getBlock().getLocation(),
                    loot.getType().toString().toLowerCase(),
                    "",
                    loot
            );
            plugin.add(sie);
        }
    }
}
