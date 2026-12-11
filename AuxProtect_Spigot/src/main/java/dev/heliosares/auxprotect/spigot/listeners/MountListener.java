package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SpigotDbEntry;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityMountEvent;

/**
 * Logs mounting and dismounting; registered only on servers that have these events.
 */
public class MountListener implements Listener {
    private final AuxProtectSpigot plugin;

    public MountListener(AuxProtectSpigot plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDismountEvent(EntityDismountEvent e) {
        DbEntry entry = new SpigotDbEntry(AuxProtectSpigot.getLabel(e.getEntity()), EntryAction.MOUNT, false,
                e.getDismounted().getLocation(), AuxProtectSpigot.getLabel(e.getDismounted()), "");
        plugin.add(entry);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityMountEvent(EntityMountEvent e) {
        DbEntry entry = new SpigotDbEntry(AuxProtectSpigot.getLabel(e.getEntity()), EntryAction.MOUNT, true,
                e.getMount().getLocation(), AuxProtectSpigot.getLabel(e.getMount()), "");
        plugin.add(entry);
    }
}
