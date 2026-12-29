package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.TransactionEntry;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import me.gypopo.economyshopgui.api.EconomyShopGUIHook;
import me.gypopo.economyshopgui.api.events.PostTransactionEvent;
import me.gypopo.economyshopgui.objects.ShopItem;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class EconomyShopGUIListener implements Listener {
    private final AuxProtectSpigot plugin;

    public EconomyShopGUIListener(AuxProtectSpigot plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPostTransactionEvent(PostTransactionEvent e) {
        if (!ShopRows.isCompleted(e.getTransactionResult().name())) return;

        Map<ShopItem, Integer> items = e.getItems();
        if (items == null || items.isEmpty()) {
            // A trade of a single item names it here instead
            if (e.getShopItem() != null) addRow(e, e.getShopItem(), e.getAmount(), e.getPrice());
            return;
        }

        List<Map.Entry<ShopItem, Integer>> entries = new ArrayList<>(items.entrySet());
        Double[] prices = new Double[entries.size()];
        int[] amounts = new int[entries.size()];
        for (int i = 0; i < prices.length; i++) {
            amounts[i] = entries.get(i).getValue();
            prices[i] = getSellPrice(entries.get(i).getKey(), e.getPlayer(), amounts[i]);
        }
        double[] costs = ShopRows.split(e.getPrice(), prices, amounts);
        for (int i = 0; i < costs.length; i++) {
            addRow(e, entries.get(i).getKey(), amounts[i], costs[i]);
        }
    }

    /**
     * The sell price of the whole amount, or null when the shop plugin cannot tell.
     */
    private static Double getSellPrice(ShopItem shopItem, Player player, int amount) {
        try {
            return EconomyShopGUIHook.getItemSellPrice(shopItem, shopItem.getItemToGive(), player, amount, 0);
        } catch (RuntimeException | LinkageError ignored) {
            // Only the split of the total depends on this, and it has a fallback
            return null;
        }
    }

    private void addRow(PostTransactionEvent e, ShopItem shopItem, int amount, double cost) {
        ItemStack item = shopItem.getItemToGive();
        if (item == null) item = shopItem.getShopItem(); // An item that only runs commands gives nothing
        if (item == null) return;
        boolean state = e.getTransactionType().toString().contains("BUY");
        Economy econ = plugin.getEconomy();
        Double balance = econ == null ? null : econ.getBalance(e.getPlayer());

        plugin.add(new TransactionEntry(
                AuxProtectSpigot.getLabel(e.getPlayer()),
                EntryAction.SHOP_ESG,
                state,
                e.getPlayer().getLocation(),
                item.getType().toString().toLowerCase(Locale.ROOT),
                "",
                TransactionEntry.toQuantity(amount),
                cost,
                balance,
                item,
                "#server"
        ));
    }
}
