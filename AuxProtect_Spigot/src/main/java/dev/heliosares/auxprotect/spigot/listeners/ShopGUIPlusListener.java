package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.TransactionEntry;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import net.brcdev.shopgui.event.ShopPostTransactionEvent;
import net.brcdev.shopgui.shop.ShopManager.ShopAction;
import net.brcdev.shopgui.shop.ShopTransactionResult;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;

public class ShopGUIPlusListener implements Listener {
    private final AuxProtectSpigot plugin;

    public ShopGUIPlusListener(AuxProtectSpigot plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShopPostTransactionEvent(ShopPostTransactionEvent e) {
        ShopTransactionResult result = e.getResult();
        if (result.getResult() != ShopTransactionResult.ShopTransactionResultType.SUCCESS) return;
        if (result.getAmount() == 0) return;
        boolean state = result.getShopAction() == ShopAction.BUY;
        ItemStack item = result.getShopItem().getItem();
        Economy econ = plugin.getEconomy();
        Double balance = econ == null ? null : econ.getBalance(result.getPlayer());

        plugin.add(new TransactionEntry(
                AuxProtectSpigot.getLabel(result.getPlayer()),
                EntryAction.SHOP_SGP,
                state,
                result.getPlayer().getLocation(),
                item.getType().toString().toLowerCase(Locale.ROOT),
                "",
                TransactionEntry.toQuantity(result.getAmount()),
                result.getPrice(),
                balance,
                item,
                "#server"
        ));
    }
}
