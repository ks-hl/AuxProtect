package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.core.Activity;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.Collection;
import java.util.function.Consumer;

public class CommandListener implements Listener {

    private final AuxProtectSpigot plugin;

    public CommandListener(AuxProtectSpigot plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommandPreProcess(PlayerCommandPreprocessEvent e) {
        if (!plugin.getAPConfig().isOverrideCommands()) {
            return;
        }
        // Overriding cancels the event before the general logger sees it, so the row is written
        // by handleOverride, with the same activity and contents PlayerListener.onCommand would record.
        if (handleOverride(e.getPlayer(), e.getMessage(), plugin.getAPConfig().getHiddenCommandArguments(), plugin::add,
                () -> plugin.getAPPlayer(e.getPlayer()).addActivity(Activity.COMMAND),
                (player, label, args) -> plugin.getApcommand().onCommand(player, null, label, args),
                (player, label, args) -> plugin.getClaiminvcommand().onCommand(player, null, label, args))) {
            e.setCancelled(true);
        }
    }

    /**
     * Runs an overridden command: records one COMMAND row, ticks activity and dispatches the arguments.
     */
    static boolean handleOverride(Player player, String message, Collection<String> hidden, Consumer<DbEntry> log, Runnable addActivity,
                                  CommandRunner ap, CommandRunner claiminv) {
        String label = labelOf(message);
        if (!isOverriddenLabel(label)) {
            return false;
        }
        addActivity.run();
        log.accept(PlayerListener.commandEntry(player, message, hidden));

        String[] args1 = message.substring(1).split(" ");
        String[] args = new String[args1.length - 1];
        System.arraycopy(args1, 1, args, 0, args.length);
        if (label.equalsIgnoreCase("claiminv")) {
            claiminv.run(player, label, args);
        } else {
            ap.run(player, label, args);
        }
        return true;
    }

    /**
     * Runs one overridden command through the dispatcher that owns it.
     */
    interface CommandRunner {
        void run(Player player, String label, String[] args);
    }

    /**
     * Returns the command label of a preprocess message, the text before the first space without the slash.
     */
    static String labelOf(String message) {
        String[] parts = message.substring(1).split(" ");
        return parts.length == 0 ? "" : parts[0];
    }

    /**
     * Returns true when AuxProtect overrides this command label, so this listener logs and runs it.
     */
    static boolean isOverriddenLabel(String label) {
        return label != null && (label.equalsIgnoreCase("auxprotect") || label.equalsIgnoreCase("ap")
                || label.equalsIgnoreCase("claiminv"));
    }
}
