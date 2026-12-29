package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.api.AuxProtectAPI;
import dev.heliosares.auxprotect.core.Activity;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SingleItemEntry;
import dev.heliosares.auxprotect.database.SpigotDbEntry;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import dev.heliosares.auxprotect.utils.InvSerialization;
import dev.heliosares.auxprotect.utils.InventoryUtil;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.util.Locale;

public class InventoryListener implements Listener {

    private final AuxProtectSpigot plugin;

    public InventoryListener(AuxProtectSpigot plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpenEvent(InventoryOpenEvent e) {
        plugin.getAPPlayer((Player) e.getPlayer()).addActivity(Activity.OPEN_INVENTORY);
        log(e.getPlayer(), e.getInventory(), true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryCloseEvent(InventoryCloseEvent e) {
        log(e.getPlayer(), e.getInventory(), false);
    }

    private void log(HumanEntity player, Inventory inv, boolean state) {
        if (inv == null) {
            return;
        }

        int count = 0;
        for (ItemStack item : inv.getContents()) {
            if (item == null)
                continue;
            count += item.getAmount();
        }
        String label = AuxProtectSpigot.getLabel(inv.getHolder());
        if (label.equals("#null")) {
            if (inv.getLocation() != null) {
                Block block = inv.getLocation().getBlock();
                label = "#" + block.getType().toString().toLowerCase(Locale.ROOT);
            }
        }
        Location location = inv.getLocation();
        if (location == null) {
            location = player.getLocation();
        }
        DbEntry entry = new SpigotDbEntry(AuxProtectSpigot.getLabel(player), EntryAction.INV, state, location, label, count + " items in inventory.");
        plugin.add(entry);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEnchantItemEvent(EnchantItemEvent e) {
        ItemStack item = e.getItem().clone();
        item.addUnsafeEnchantments(e.getEnchantsToAdd());
        plugin.add(new SingleItemEntry(AuxProtectSpigot.getLabel(e.getEnchanter()), EntryAction.ENCHANT, false, e.getEnchanter().getLocation(), item.getType().toString(), "", item));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent e) {
        plugin.getAPPlayer((Player) e.getWhoClicked()).addActivity(Activity.CLICK_ITEM);

        InventoryType type = InventoryUtil.getTopInventory(e.getWhoClicked()).getType();

        if (e.getSlotType() != InventoryType.SlotType.RESULT) return;
        if (e.getCurrentItem() == null || e.getCurrentItem().getType() == Material.AIR) return;

        ItemStack result = e.getCurrentItem().clone();
        if (CraftAmounts.makesNothing(e.getAction(), e.getClick(), !isEmpty(e.getCursor()))) return;
        if (e.isShiftClick() && spaceFor(e.getWhoClicked(), result) == 0) return;

        if (type == InventoryType.ANVIL) {
            if (!canPayRepair(e)) return;
            ItemStack[] items = new ItemStack[e.getInventory().getSize()];
            for (int i = 0; i < items.length; i++) {
                ItemStack item = e.getInventory().getItem(i);
                if (item != null) items[i] = item.clone();
            }
            logResult(e.getWhoClicked(), EntryAction.ANVIL, result, "", items);
        } else if (e instanceof CraftItemEvent craftItemEvent) {
            onCraft(craftItemEvent, result);
        } else if (type == InventoryType.SMITHING) {
            logResult(e.getWhoClicked(), EntryAction.SMITH, result, "", result);
        }
    }

    private void onCraft(CraftItemEvent e, ItemStack result) {
        HumanEntity player = e.getWhoClicked();
        // Not the recipe's result, which is empty for fireworks and repairs
        int size = result.getAmount();
        ItemStack[] matrix = e.getInventory().getMatrix();
        int smallest = smallestStack(matrix);

        if (smallest < 0 || !e.isShiftClick() && e.getClick() != ClickType.CONTROL_DROP) {
            logCrafted(player, result, size);
        } else if (e.isShiftClick()) {
            logCrafted(player, result, CraftAmounts.shiftClick(size, spaceFor(player, result), matrix[smallest].getAmount()));
        } else {
            // Some server versions craft once here and some until an ingredient runs out, with the same event
            ItemStack before = matrix[smallest].clone();
            plugin.getTaskScheduler().runForLater(player, () -> {
                ItemStack[] left = e.getInventory().getMatrix();
                ItemStack after = smallest < left.length ? left[smallest] : null;
                int amountLeft = !isEmpty(after) && after.isSimilar(before) ? after.getAmount() : 0;
                logCrafted(player, result, CraftAmounts.used(size, before.getAmount(), amountLeft));
            }, 1);
        }
    }

    private void logCrafted(HumanEntity player, ItemStack result, int amount) {
        if (!InvSerialization.isCustom(result)) {
            logResult(player, EntryAction.CRAFT, result, "x" + amount);
            return;
        }
        int[] sizes = CraftAmounts.stacks(amount, result.getMaxStackSize());
        ItemStack[] items = new ItemStack[sizes.length];
        for (int i = 0; i < sizes.length; i++) {
            items[i] = result.clone();
            items[i].setAmount(sizes[i]);
        }
        logResult(player, EntryAction.CRAFT, result, "", items);
    }

    /**
     * Writes the row of a finished item, with the given items stored in it if there are any.
     */
    private void logResult(HumanEntity player, EntryAction action, ItemStack result, String data, ItemStack... items) {
        DbEntry entry = new SpigotDbEntry(AuxProtectSpigot.getLabel(player), action, false, player.getLocation(), result.getType().toString().toLowerCase(Locale.ROOT), data);
        if (items.length > 0) {
            try {
                entry.setBlob(InvSerialization.toByteArray(items));
            } catch (IOException ex) {
                AuxProtectAPI.warning("Failed to serialize item: " + result + " at " + entry.getTime() + "e");
                AuxProtectAPI.getInstance().print(ex);
            }
        }
        plugin.add(entry);
    }

    private static boolean isEmpty(ItemStack item) {
        return item == null || item.getType() == Material.AIR;
    }

    /**
     * How many more of an item fit into the player's storage.
     */
    private static int spaceFor(HumanEntity player, ItemStack result) {
        int space = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (isEmpty(item)) {
                space += result.getMaxStackSize();
            } else if (item.isSimilar(result)) {
                space += Math.max(0, result.getMaxStackSize() - item.getAmount());
            }
        }
        return space;
    }

    /**
     * The index of the smallest ingredient stack, or -1 when there is none.
     */
    private static int smallestStack(ItemStack[] matrix) {
        int smallest = -1;
        for (int i = 0; i < matrix.length; i++) {
            if (isEmpty(matrix[i])) continue;
            if (smallest < 0 || matrix[i].getAmount() < matrix[smallest].getAmount()) smallest = i;
        }
        return smallest;
    }

    private static boolean canPayRepair(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player player) || player.getGameMode() == GameMode.CREATIVE) return true;
        return !(e.getInventory() instanceof AnvilInventory anvil) || player.getLevel() >= anvil.getRepairCost();
    }
}
