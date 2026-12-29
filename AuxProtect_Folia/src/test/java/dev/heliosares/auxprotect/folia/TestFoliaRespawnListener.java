package dev.heliosares.auxprotect.folia;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * On Folia a respawn is the first time a player is added to a world after dying.
 */
class TestFoliaRespawnListener {
    private final List<DbEntry> rows = new ArrayList<>();
    private final FoliaRespawnListener listener = new FoliaRespawnListener(rows::add);
    private final UUID uuid = new UUID(0, 1);
    private boolean dead;
    private final World world = (World) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{World.class},
            (proxy, method, args) -> method.getName().equals("getName") ? "world" : null);
    private final Player player = (Player) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Player.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> uuid;
                case "isDead" -> dead;
                case "getLocation" -> new Location(world, 10, 64, -20);
                default -> null;
            });

    private void die() {
        dead = true;
        listener.onDeath(new PlayerDeathEvent(player, new ArrayList<>(), 0, (String) null));
    }

    private void addToWorld(Entity entity) {
        listener.onAddToWorld(new EntityAddToWorldEvent(entity));
    }

    @Test
    void addToWorld_afterDeath_logsOneRespawnThere() throws Exception {
        die();
        dead = false;
        addToWorld(player);
        addToWorld(player);

        assertEquals(1, rows.size());
        assertEquals(EntryAction.RESPAWN, rows.get(0).getAction());
        assertEquals("$" + uuid, rows.get(0).getUserUUID());
        assertEquals(10, rows.get(0).getX());
        assertEquals(-20, rows.get(0).getZ());
    }

    @Test
    void addToWorld_joinOrTeleport_logsNothing() {
        addToWorld(player);

        assertTrue(rows.isEmpty());
    }

    @Test
    void addToWorld_stillDead_waitsForTheRespawn() {
        die();
        addToWorld(player);
        assertTrue(rows.isEmpty());

        dead = false;
        addToWorld(player);
        assertEquals(1, rows.size());
    }

    @Test
    void addToWorld_respawnEventCame_leavesTheRowToIt() {
        die();
        dead = false;
        listener.onRespawn(new PlayerRespawnEvent(player, player.getLocation(), false));
        addToWorld(player);

        assertTrue(rows.isEmpty());
    }

    @Test
    void addToWorld_quitWhileDead_nextJoinIsNoRespawn() {
        die();
        listener.onQuit(new PlayerQuitEvent(player, (String) null));
        dead = false;
        addToWorld(player);

        assertTrue(rows.isEmpty());
    }
}
