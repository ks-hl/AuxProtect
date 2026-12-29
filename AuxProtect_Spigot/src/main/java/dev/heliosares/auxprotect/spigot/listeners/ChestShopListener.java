package dev.heliosares.auxprotect.spigot.listeners;

import com.Acrobot.ChestShop.Events.TransactionEvent;
import com.Acrobot.ChestShop.Events.TransactionEvent.TransactionType;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.TransactionEntry;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;

public class ChestShopListener implements Listener {
    private final AuxProtectSpigot plugin;

    public ChestShopListener(AuxProtectSpigot plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShopPostTransactionEvent(TransactionEvent e) {
        boolean state = e.getTransactionType() == TransactionType.BUY;
        int qty = 0;
        for (ItemStack i : e.getStock()) qty += i.getAmount();
        if (qty == 0) return;

        String buyerLabel = AuxProtectSpigot.getLabel(e.getClient());
        String sellerLabel = AuxProtectSpigot.getLabel(e.getOwnerAccount().getUuid());
        Economy econ = plugin.getEconomy();
        Double balance = econ == null ? null : econ.getBalance(e.getClient());

        plugin.add(new TransactionEntry(buyerLabel, EntryAction.SHOP_CS, state, e.getSign().getLocation(), e.getStock()[0].getType().toString().toLowerCase(Locale.ROOT), "", TransactionEntry.toQuantity(qty), e.getExactPrice().doubleValue(), balance, e.getStock()[0], sellerLabel));
    }
}
