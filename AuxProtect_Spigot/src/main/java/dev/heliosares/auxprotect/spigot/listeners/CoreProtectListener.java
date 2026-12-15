package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.SpigotDbEntry;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.ServerCommandEvent;

import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Logs CoreProtect rollbacks and restores as rollback/restore actions when CoreProtect is installed.
 */
public class CoreProtectListener implements Listener {
    private final AuxProtectSpigot plugin;
    private final CoreProtectCommandParser.Memory memory = new CoreProtectCommandParser.Memory();

    public CoreProtectListener(AuxProtectSpigot plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent e) {
        Player player = e.getPlayer();
        handle(e.getMessage(), AuxProtectSpigot.getLabel(player), "$" + player.getUniqueId(),
                player.getLocation(), player::hasPermission, memory, plugin::add, nameResolver(plugin));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        memory.forget("$" + e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onServerCommand(ServerCommandEvent e) {
        handle(e.getCommand(), "#console", "#console", null, e.getSender()::hasPermission, memory,
                plugin::add, nameResolver(plugin));
    }

    /**
     * Feeds one command line to the parser and emits the rollback rows it produced.
     */
    static void handle(String command, String userLabel, String senderKey, Location location,
                       Predicate<String> hasPermission, CoreProtectCommandParser.Memory memory,
                       Consumer<DbEntry> sink, NameResolver resolver) {
        CoreProtectCommandParser.parse(command, hasPermission, memory, senderKey).ifPresent(parsed -> {
            if (parsed.users().isEmpty()) {
                sink.accept(entry(userLabel, parsed, location, "#everyone"));
                return;
            }
            for (String user : parsed.users()) {
                resolver.resolve(user, label -> sink.accept(entry(userLabel, parsed, location,
                        label == null ? user : label)));
            }
        });
    }

    private static DbEntry entry(String userLabel, CoreProtectCommandParser.ParsedRollback parsed,
                                 Location location, String target) {
        return new SpigotDbEntry(userLabel, parsed.action(), false, location,
                target, parsed.data());
    }

    private static NameResolver nameResolver(AuxProtectSpigot plugin) {
        return (name, callback) -> {
            Player online = Bukkit.getPlayerExact(name);
            if (online != null) {
                callback.accept(AuxProtectSpigot.getLabel(online));
                return;
            }
            plugin.runAsync(() -> {
                String label = null;
                try {
                    int uid = plugin.getSqlManager().getUserManager().getUIDFromUsername(name);
                    if (uid > 0) {
                        label = plugin.getSqlManager().getUserManager().getUUIDFromUID(uid);
                    }
                } catch (Exception e) {
                    plugin.debug("Failed to resolve CoreProtect rollback target " + name + ": " + e.getMessage());
                }
                callback.accept(label);
            });
        };
    }

    /**
     * Resolves a name to its label, calling back with null when the name is unknown; may run async.
     */
    interface NameResolver {
        void resolve(String name, Consumer<String> callback);
    }
}
