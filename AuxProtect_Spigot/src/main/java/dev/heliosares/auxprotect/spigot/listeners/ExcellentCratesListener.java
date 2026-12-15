package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SpigotDbEntry;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import dev.heliosares.auxprotect.utils.InvSerialization;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import su.nightexpress.excellentcrates.api.crate.event.CratePipelinePreStartEvent;
import su.nightexpress.excellentcrates.api.reward.component.RewardComponentKeys;
import su.nightexpress.excellentcrates.api.reward.event.RewardGrantedEvent;
import su.nightexpress.excellentcrates.api.reward.items.RewardItemsComponent;
import su.nightexpress.nightcore.bridge.item.AdaptedItem;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class ExcellentCratesListener implements Listener {
    private final AuxProtectSpigot plugin;

    public ExcellentCratesListener(AuxProtectSpigot plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(CratePipelinePreStartEvent e) {
        SpigotDbEntry entry = new SpigotDbEntry(
                AuxProtectSpigot.getLabel(e.getPlayer()),
                EntryAction.CRATEOPEN,
                false,
                e.getPlayer().getLocation(),
                e.getCrate().idString(),
                ""
        );
        plugin.add(entry);
    }

    @EventHandler
    public void on(RewardGrantedEvent e) {
        SpigotDbEntry entry = new SpigotDbEntry(
                AuxProtectSpigot.getLabel(e.getPlayer()),
                EntryAction.CRATEREWARD,
                false,
                e.getPlayer().getLocation(),
                e.getReward().getId().rewardId().value(),
                "crate: " + e.getCrate().idString()
        );
        RewardItemsComponent items = e.getReward().getComponentOrNull(RewardComponentKeys.ITEMS);
        if (items != null && !items.isEmpty()) {
            List<ItemStack> list = new ArrayList<>();
            StringBuilder debug = new StringBuilder();
            for (AdaptedItem adaptedItem : items.getItems()) {
                ItemStack itemStack = adaptedItem.itemStack().orElse(null);
                if (itemStack == null) {
                    continue;
                }
                list.add(itemStack);
                debug.append(itemStack).append(", ");
            }
            try {
                entry.setBlob(InvSerialization.toByteArray(list.toArray(new ItemStack[0])));
            } catch (IOException ex) {
                plugin.warning("Failed to serialize crate reward: " + debug);
            }
        }
        plugin.add(entry);
    }
}
