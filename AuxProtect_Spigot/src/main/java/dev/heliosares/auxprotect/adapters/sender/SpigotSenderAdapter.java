package dev.heliosares.auxprotect.adapters.sender;

import dev.heliosares.auxprotect.adapters.location.LocationAdapter;
import dev.heliosares.auxprotect.adapters.location.SpigotLocationAdapter;
import dev.heliosares.auxprotect.exceptions.NotPlayerException;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import net.md_5.bungee.api.chat.BaseComponent;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public class SpigotSenderAdapter extends SenderAdapter<CommandSender, AuxProtectSpigot> implements PositionedSender, BungeeComponentSender {

    public SpigotSenderAdapter(AuxProtectSpigot plugin, CommandSender sender) {
        super(sender, plugin);
    }

    public void sendMessageRaw_(String message) {
        sender.sendMessage(message);
    }

    public boolean hasPermission(String node) {
        return sender.hasPermission(node);
    }

    @Override
    public void sendMessage(BaseComponent... component) {
        getSender().spigot().sendMessage(component);
    }

    public String getName() {
        return sender.getName();
    }

    public UUID getUniqueId() {
        if (sender instanceof Player player) {
            return player.getUniqueId();
        }
        return UUID.fromString("00000000-0000-0000-0000-000000000000");
    }

    @Override
    public void executeCommand(String command) {
        if (sender instanceof Player player) {
            plugin.getTaskScheduler().runFor(player, () -> plugin.getServer().dispatchCommand(sender, command));
        } else {
            plugin.getTaskScheduler().runGlobal(() -> plugin.getServer().dispatchCommand(sender, command));
        }
    }

    @Override
    public boolean isConsole() {
        return sender instanceof ConsoleCommandSender || sender instanceof RemoteConsoleCommandSender;
    }

    @Override
    public void teleport(String worldname, double x, double y, double z, int pitch, int yaw)
            throws NullPointerException, UnsupportedOperationException {
        if (sender instanceof Player player) {
            World world = plugin.getServer().getWorld(worldname);
            final Location target = new Location(world, x, y, z, yaw, pitch);
            plugin.getTaskScheduler().teleport(player, target);
            if (player.getGameMode() == GameMode.SPECTATOR) {
                AtomicInteger tries = new AtomicInteger();
                plugin.getTaskScheduler().runForTimer(player, handle -> {
                    if (tries.getAndIncrement() >= 5 || (player.getWorld().equals(target.getWorld())
                            && player.getLocation().distance(target) < 2)) {
                        handle.cancel();
                        return;
                    }
                    plugin.getTaskScheduler().teleport(player, target);
                }, 2, 1);
            }
        } else {
            throw new UnsupportedOperationException();
        }
    }

    public LocationAdapter getLocation() throws NotPlayerException {
        if (!(getSender() instanceof Player player)) throw new NotPlayerException();

        return new SpigotLocationAdapter(player.getLocation());
    }
}