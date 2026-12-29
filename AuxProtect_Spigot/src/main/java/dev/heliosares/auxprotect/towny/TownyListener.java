package dev.heliosares.auxprotect.towny;

import com.palmergames.bukkit.towny.event.DeleteNationEvent;
import com.palmergames.bukkit.towny.event.DeleteTownEvent;
import com.palmergames.bukkit.towny.event.NationAddTownEvent;
import com.palmergames.bukkit.towny.event.NationRemoveTownEvent;
import com.palmergames.bukkit.towny.event.NewDayEvent;
import com.palmergames.bukkit.towny.event.NewNationEvent;
import com.palmergames.bukkit.towny.event.NewTownEvent;
import com.palmergames.bukkit.towny.event.RenameNationEvent;
import com.palmergames.bukkit.towny.event.RenameTownEvent;
import com.palmergames.bukkit.towny.event.TownAddResidentEvent;
import com.palmergames.bukkit.towny.event.TownClaimEvent;
import com.palmergames.bukkit.towny.event.TownRemoveResidentEvent;
import com.palmergames.bukkit.towny.event.economy.BankTransactionEvent;
import com.palmergames.bukkit.towny.event.economy.NationTransactionEvent;
import com.palmergames.bukkit.towny.event.economy.TownTransactionEvent;
import com.palmergames.bukkit.towny.event.town.TownMayorChangedEvent;
import com.palmergames.bukkit.towny.event.town.TownUnclaimEvent;
import com.palmergames.bukkit.towny.exceptions.NotRegisteredException;
import com.palmergames.bukkit.towny.exceptions.TownyException;
import com.palmergames.bukkit.towny.object.Coord;
import com.palmergames.bukkit.towny.object.Government;
import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.WorldCoord;
import com.palmergames.bukkit.towny.object.economy.transaction.Transaction;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import dev.kshl.kshlib.exceptions.BusyException;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.sql.SQLException;

public class TownyListener implements Listener {
    private final AuxProtectSpigot plugin;

    public TownyListener(AuxProtectSpigot plugin) {
        this.plugin = plugin;
    }

    private static Location toLoc(Resident res) {
        if (res == null || res.getPlayer() == null) {
            return null;
        }
        return res.getPlayer().getLocation();
    }

    /**
     * The label of a resident, who may be offline.
     */
    private static String labelOf(Resident res) {
        return AuxProtectSpigot.getLabel(res == null ? null : res.getUUID());
    }

    /**
     * Names who deleted a town or nation: the sender, or its head when Towny names no sender.
     */
    static String deleterLabel(CommandSender sender, String headLabel) {
        if (sender == null) return headLabel;
        return sender instanceof Player player ? "$" + player.getUniqueId() : "#console";
    }

    private static Location deleterLocation(CommandSender sender, Resident head) {
        if (sender == null) return toLoc(head);
        return sender instanceof Player player ? player.getLocation() : null;
    }

    /**
     * The resident a withdrawal was paid to, or null.
     */
    private static Resident receivingResident(Transaction transaction) {
        if (!transaction.hasReceiverAccount()) return null;
        return transaction.getReceivingAccount().getEconomyHandler() instanceof Resident resident ? resident : null;
    }

    private static Location toLoc(Coord coord) {
        if (coord instanceof WorldCoord c) {
            return new Location(c.getBukkitWorld(), c.getX() * 16, 128, c.getZ() * 16);
        }
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(NewDayEvent e) {
        e.getFallenTowns().forEach((t) -> {
            handleDeleted(t, false);
        });
        e.getFallenNations().forEach((n) -> {
            handleDeleted(n, true);
        });
    }

    private void handleDeleted(String name, boolean nation) {
        plugin.getSqlManager().runWhenReady(() -> {
            int uid;
            try {
                uid = plugin.getTownyManager().getIDFromName(name, true);
            } catch (SQLException | BusyException e) {
                plugin.print(e);
                return;
            }

            if (uid <= 0) {
                plugin.info("Unknown town/nation " + name);
                return;
            }
            String uuid = null;
            try {
                uuid = plugin.getSqlManager().getUserManager().getUUIDFromUID(uid);
            } catch (SQLException | BusyException ignored) {
                //Unlikely
            }
            if (uuid == null) {
                plugin.info("Unknown town/nation " + name + " with uid " + uid);
                return;
            }
            plugin.add(
                    new TownyEntry("#server", nation ? EntryAction.NATIONDELETE : EntryAction.TOWNDELETE, false, uuid, ""));
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(NewTownEvent e) {
        plugin.getSqlManager().getTownyManager().updateName(e.getTown(), true);
        try {
            plugin.add(new TownyEntry(labelOf(e.getTown().getMayor()),
                    EntryAction.TOWNCREATE, false, toLoc(e.getTown().getHomeBlock().getWorldCoord()),
                    TownyManager.getLabel(e.getTown()), null));
        } catch (NullPointerException | TownyException e1) {
            plugin.print(e1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(RenameTownEvent e) {
        plugin.getSqlManager().getTownyManager().updateName(e.getTown(), true);
        // Towny does not say who renamed it, which is not always the mayor
        plugin.add(new TownyEntry(TownyManager.getLabel(e.getTown()), EntryAction.TOWNRENAME, false, TownyManager.getLabel(e.getTown()),
                e.getOldName() + " -> " + e.getTown().getName()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(DeleteTownEvent e) {
        plugin.getSqlManager().getTownyManager().updateName(e.getTownUUID(), e.getTownName(), true);
        String mayor = e.getMayor() == null ? "" : labelOf(e.getMayor());
        plugin.add(new TownyEntry(deleterLabel(e.getSender(), mayor), EntryAction.TOWNDELETE, false,
                deleterLocation(e.getSender(), e.getMayor()),
                "$t" + e.getTownUUID(), ""));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(TownAddResidentEvent e) {
        plugin.add(new TownyEntry("$" + e.getResident().getUUID().toString(), EntryAction.TOWNJOIN, true,
                toLoc(e.getResident()), TownyManager.getLabel(e.getTown()), ""));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(TownRemoveResidentEvent e) {
        plugin.add(new TownyEntry("$" + e.getResident().getUUID().toString(), EntryAction.TOWNJOIN, false,
                toLoc(e.getResident()), TownyManager.getLabel(e.getTown()), ""));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(TownClaimEvent e) {
        try {
            plugin.add(new TownyEntry("$" + e.getResident().getUUID().toString(), EntryAction.TOWNCLAIM, true,
                    toLoc(e.getTownBlock().getWorldCoord()), TownyManager.getLabel(e.getTownBlock().getTown()), ""));
        } catch (NullPointerException | NotRegisteredException e1) {
            plugin.print(e1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(TownUnclaimEvent e) {
        plugin.add(new TownyEntry(TownyManager.getLabel(e.getTown()), EntryAction.TOWNCLAIM, false,
                toLoc(e.getWorldCoord()), "", ""));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(TownMayorChangedEvent e) {
        // Fired for every change; TownMayorChangeEvent is only fired for /t set mayor, before this one
        plugin.add(new TownyEntry(labelOf(e.getNewMayor()), EntryAction.TOWNMAYOR, false,
                toLoc(e.getNewMayor()), TownyManager.getLabel(e.getTown()),
                e.getOldMayor() == null ? "" : "Prior: " + e.getOldMayor().getName()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(TownTransactionEvent e) {
        handleBank(e, e.getTown(), EntryAction.TOWNBANK);
    }

    // Nations

    private void handleBank(BankTransactionEvent e, Government g, EntryAction action) {
        String user = "#server";
        Location loc = null;
        Player player = e.getTransaction().getSendingPlayer();
        if (player != null) {
            user = AuxProtectSpigot.getLabel(player);
            loc = player.getLocation();
        } else {
            // A withdrawal names the player as the receiver
            Resident receiver = receivingResident(e.getTransaction());
            if (receiver != null) {
                user = labelOf(receiver);
                loc = toLoc(receiver);
            }
        }
        boolean state = switch (e.getTransaction().getType()) {
            case ADD, DEPOSIT -> true;
            default -> false;
        };
        String data = plugin.formatMoney(e.getTransaction().getAmount()) + ", Bal: "
                + plugin.formatMoney(e.getAccount().getHoldingBalance());
        plugin.add(new TownyEntry(user, action, state, loc, TownyManager.getLabel(g), data));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(NewNationEvent e) {
        plugin.getSqlManager().getTownyManager().updateName(e.getNation(), true);
        plugin.add(new TownyEntry(labelOf(e.getNation().getKing()), EntryAction.NATIONCREATE, false,
                toLoc(e.getNation().getKing()), TownyManager.getLabel(e.getNation()), null));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(RenameNationEvent e) {
        plugin.getSqlManager().getTownyManager().updateName(e.getNation(), true);
        plugin.add(new TownyEntry(TownyManager.getLabel(e.getNation()), EntryAction.NATIONRENAME, false, TownyManager.getLabel(e.getNation()),
                e.getOldName() + " -> " + e.getNation().getName()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(DeleteNationEvent e) {
        plugin.getSqlManager().getTownyManager().updateName(e.getNationUUID(), e.getNationName(), true);
        String leader = e.getLeader() == null ? "" : labelOf(e.getLeader());
        plugin.add(new TownyEntry(deleterLabel(e.getSender(), leader), EntryAction.NATIONDELETE, false,
                deleterLocation(e.getSender(), e.getLeader()),
                "$t" + e.getNationUUID(), ""));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(NationAddTownEvent e) {
        plugin.add(new TownyEntry(TownyManager.getLabel(e.getTown()), EntryAction.NATIONJOIN, true, TownyManager.getLabel(e.getNation()), ""));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(NationRemoveTownEvent e) {
        plugin.add(new TownyEntry(TownyManager.getLabel(e.getTown()), EntryAction.NATIONJOIN, false, TownyManager.getLabel(e.getNation()), ""));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(NationTransactionEvent e) {
        handleBank(e, e.getNation(), EntryAction.NATIONBANK);
    }
}
