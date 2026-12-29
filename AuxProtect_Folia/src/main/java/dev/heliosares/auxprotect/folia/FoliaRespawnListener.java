package dev.heliosares.auxprotect.folia;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import dev.heliosares.auxprotect.spigot.listeners.PlayerListener;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Logs respawns on Folia, which fires no PlayerRespawnEvent after a death.
 *
 * <p>A player is added to a world on joins and long teleports as well, so only the first time after a death counts.
 */
public class FoliaRespawnListener implements Listener {
    private final Consumer<DbEntry> log;
    private final Set<UUID> died = ConcurrentHashMap.newKeySet();

    public FoliaRespawnListener(AuxProtectSpigot plugin) {
        this(plugin::add);
    }

    FoliaRespawnListener(Consumer<DbEntry> log) {
        this.log = log;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent e) {
        died.add(e.getEntity().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAddToWorld(EntityAddToWorldEvent e) {
        if (!(e.getEntity() instanceof Player player) || player.isDead()) return;
        if (!died.remove(player.getUniqueId())) return;
        log.accept(PlayerListener.respawnEntry(player, player.getLocation()));
    }

    /**
     * Leaves the row to PlayerListener should a Folia version fire this event.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent e) {
        died.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        died.remove(e.getPlayer().getUniqueId());
    }
}
