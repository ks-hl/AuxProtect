package dev.heliosares.auxprotect.spigot.commands;

import dev.heliosares.auxprotect.adapters.sender.SpigotSenderAdapter;
import dev.heliosares.auxprotect.core.APPermission;
import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.core.Language.L;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import dev.heliosares.auxprotect.spigot.scheduler.ScheduledHandle;
import dev.heliosares.auxprotect.spigot.scheduler.TaskScheduler;
import dev.heliosares.auxprotect.utils.InvSerialization;
import dev.heliosares.auxprotect.utils.InventoryUtil;
import dev.heliosares.auxprotect.utils.Pane;
import dev.heliosares.auxprotect.utils.Pane.Type;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

public class ClaimInvCommand implements CommandExecutor {

    private final AuxProtectSpigot plugin;

    public ClaimInvCommand(AuxProtectSpigot plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@Nonnull CommandSender sender, @Nullable Command command, @Nonnull String label, @Nonnull String[] args) {
        plugin.runAsync(() -> {
            int uid;
            boolean other;
            OfflinePlayer target;
            try {
                other = (args.length == 1) && APPermission.INV_RECOVER.hasPermission(new SpigotSenderAdapter(plugin, sender));
                if (other) {
                    uid = plugin.getSqlManager().getUserManager().getUIDFromUsername(args[0]);
                    if (uid <= 0) {
                        sender.sendMessage(Language.L.PLAYERNOTFOUND.translate());
                        return;
                    }
                    String uuid = plugin.getSqlManager().getUserManager().getUUIDFromUID(uid);
                    if (uuid == null || !uuid.startsWith("$")) {
                        sender.sendMessage(Language.L.PLAYERNOTFOUND.translate());
                        return;
                    }
                    try {
                        target = Bukkit.getOfflinePlayer(UUID.fromString(uuid.substring(1)));
                    } catch (IllegalArgumentException e) {
                        sender.sendMessage(Language.L.PLAYERNOTFOUND.translate());
                        return;
                    }
                } else if (sender instanceof Player player) {
                    uid = plugin.getSqlManager().getUserManager().getUID("$" + player.getUniqueId(),
                            false);
                    target = player;
                } else {
                    sender.sendMessage(Language.L.NOTPLAYERERROR.translate());
                    return;
                }
                byte[] data = null;
                if (uid > 0) {
                    data = plugin.getSqlManager().getUserManager().getPendingInventory(uid);
                }
                if (data == null) {
                    if (other) {
                        if (target instanceof Player play) {
                            // The open menu belongs to the target, so it is read and closed on its own thread.
                            plugin.getTaskScheduler().runFor(play, () -> {
                                InventoryHolder holder = InventoryUtil.getTopInventory(play).getHolder();
                                if (Pane.isOpen(holder, Type.CLAIM)) {
                                    // Cancelled first, so closing it does not hand the items out.
                                    ((Pane) holder).cancel();
                                    play.closeInventory();
                                    play.sendMessage(L.COMMAND__CLAIMINV__CANCELLED.translate());
                                    sender.sendMessage(L.COMMAND__CLAIMINV__CANCELLED_OTHER.translate(play.getName(), Language.getOptionalS(play.getName())));
                                } else {
                                    sender.sendMessage(L.COMMAND__CLAIMINV__OTHERHASNONE.translate());
                                }
                            });
                        } else {
                            sender.sendMessage(L.COMMAND__CLAIMINV__OTHERHASNONE.translate());
                        }
                    } else {
                        sender.sendMessage(L.COMMAND__CLAIMINV__YOUHAVENONE.translate());
                    }
                    return;
                }
                if (other) {
                    plugin.getSqlManager().getUserManager().setPendingInventory(uid, null);
                    if (target.getPlayer() != null) { // Player is online
                        target.getPlayer().sendMessage(L.COMMAND__CLAIMINV__CANCELLED.translate());
                    }
                    sender.sendMessage(L.COMMAND__CLAIMINV__CANCELLED_OTHER.translate(target.getName(), Language.getOptionalS(target.getName())));
                } else if (target.getPlayer() != null) {
                    Player targetPlayer = target.getPlayer();
                    final String targetName = targetPlayer.getName();
                    byte[] claimData = plugin.getSqlManager().getUserManager().takePendingInventory(uid);
                    if (claimData == null) {
                        // Someone else claimed the same inventory in between.
                        sender.sendMessage(L.COMMAND__CLAIMINV__YOUHAVENONE.translate());
                        return;
                    }
                    // The inventory is claimed atomically and the menu is built first, so the items are restored whenever the menu provably never opened: build failure, player gone before or while scheduling, or the open was cancelled. After the menu opened they are never restored.
                    Pane pane = null;
                    Inventory inv;
                    int exp;
                    try {
                        InvSerialization.PendingItems pending = InvSerialization.toPendingItems(claimData);
                        exp = pending.exp();
                        pane = new Pane(Type.CLAIM, targetPlayer);
                        pane.onClose(p -> giveToPlayer(p));
                        inv = InvSerialization.toInventory(pane, L.COMMAND__CLAIMINV__HEADER.translate(), pending.items());
                        pane.setInventory(inv);
                        final Pane closingPane = pane;
                        pane.onShutdown(contents -> saveOnShutdown(uid, closingPane, contents));
                    } catch (Exception e) {
                        if (pane != null) {
                            pane.cancel();
                        }
                        restorePendingInventory(uid, targetName, claimData);
                        sender.sendMessage(Language.translate(Language.L.ERROR));
                        plugin.print(e);
                        return;
                    }
                    scheduleOpen(plugin.getTaskScheduler(), targetPlayer, inv, pane, InventoryUtil::getTopInventory, plugin::runAsync,
                            () -> restorePendingInventory(uid, targetName, claimData), () -> {
                                // Added, never set: the player keeps what they earned since.
                                if (exp > 0) targetPlayer.giveExp(exp);
                            });
                }
            } catch (Exception e) {
                sender.sendMessage(Language.translate(Language.L.ERROR));
                plugin.print(e);
            }
        });
        return true;
    }

    /**
     * Opens the claim menu on the target's thread, giving the items back whenever the menu provably never opened.
     *
     * @param topInventory reads the menu a player has open
     * @param runAsync     runs a task off the target's thread
     * @param restore      puts the claimed items back as the player's pending inventory
     * @param opened       runs once, on the target's thread, when the menu opened
     */
    static void scheduleOpen(TaskScheduler scheduler, Player target, Inventory inv, Pane pane,
                             Function<HumanEntity, Inventory> topInventory,
                             Consumer<Runnable> runAsync, Runnable restore, Runnable opened) {
        ScheduledHandle handle = scheduler.runFor(target, () -> {
            // Runs on the player's own thread, so the open and the check of its result are atomic for that player.
            InventoryView view = target.openInventory(inv);
            if (view == null || topInventory.apply(target).getHolder() != pane) {
                // Another plugin cancelled InventoryOpenEvent: the menu never opened, so the items can go back.
                pane.cancel();
                runAsync.accept(restore);
                target.sendMessage(Language.translate(Language.L.ERROR));
                return;
            }
            opened.run();
        }, () -> {
            // The player left before the task ran: nobody can have seen the items.
            pane.cancel();
            runAsync.accept(restore);
        });
        if (handle == null) {
            // The player left before the menu was scheduled: nobody can have seen the items.
            pane.cancel();
            restore.run();
        }
    }

    private static void giveToPlayer(Pane p) {
        // The drops of a death are collected before the menu closes, so items put into the inventory now would be deleted.
        boolean dead = p.getPlayer().isDead();
        ArrayList<ItemStack> leftover = new ArrayList<>();
        for (int i = 0; i < p.getInventory().getSize(); i++) {
            ItemStack item = p.getInventory().getItem(i);
            if (item == null || item.getType() == Material.AIR)
                continue;
            if (dead) {
                leftover.add(item.clone());
            } else {
                leftover.addAll(p.getPlayer().getInventory().addItem(item).values());
            }
            p.getInventory().setItem(i, new ItemStack(Material.AIR));
        }
        for (ItemStack i : leftover) {
            p.getPlayer().getWorld().dropItem(p.getPlayer().getLocation(), i);
        }
    }

    private void saveOnShutdown(int uid, Pane pane, ItemStack[] contents) {
        boolean empty = true;
        for (ItemStack item : contents) {
            if (item != null && item.getType() != Material.AIR) {
                empty = false;
                break;
            }
        }
        if (empty) {
            return;
        }
        String name = pane.getPlayer() == null ? "?" : pane.getPlayer().getName();
        try {
            if (plugin.getSqlManager() != null && plugin.getSqlManager().getUserManager().getPendingInventory(uid) == null) {
                plugin.getSqlManager().getUserManager().setPendingInventory(uid, InvSerialization.toByteArray(contents));
                plugin.info("Saved the open claim menu of " + name + " for /claiminv after restart");
                return;
            }
        } catch (Exception e) {
            plugin.print(e);
        }
        plugin.warning("Could not save the open claim menu of " + name + "; giving the items to the player");
        try {
            giveToPlayer(pane);
        } catch (Throwable t) {
            plugin.warning("Could not give the open claim menu's items to " + name + "; they are lost");
            plugin.print(t);
        }
    }

    private void restorePendingInventory(int uid, String name, byte[] claimData) {
        try {
            if (!plugin.getSqlManager().getUserManager().addPendingInventory(uid, claimData)) {
                plugin.warning("Dropped the earlier unclaimed inventory of " + name + ": a newer recovery is waiting.");
            }
        } catch (Exception e) {
            plugin.print(e);
        }
    }
}
