package dev.heliosares.auxprotect.spigot;

import dev.heliosares.auxprotect.adapters.sender.SpigotSenderAdapter;
import dev.heliosares.auxprotect.core.APPlayer;
import dev.heliosares.auxprotect.core.Activity;
import dev.heliosares.auxprotect.core.ActivityRecord;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.PosEntry;
import dev.heliosares.auxprotect.database.SpigotDbEntry;
import dev.heliosares.auxprotect.utils.InvSerialization;
import jakarta.annotation.Nullable;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class APPlayerSpigot extends APPlayer<Player> {
    /**
     * Minimum gap between two logged swings of the same hand.
     */
    public static final long SWING_LOG_INTERVAL_MS = 250;
    private final List<ActivityRecord> activityStack = new ArrayList<>();
    private ArrayList<Activity> currentActivity;
    private final Player player;
    public long lastLoggedMoney;
    public long lastLoggedInventory;
    public long lastLoggedInventoryDiff;
    public long lastLoggedPos;
    /**
     * When this player's last main-hand swing was logged; 0 means never.
     */
    public long lastLoggedMainSwing;
    /**
     * When this player's last off-hand swing was logged; 0 means never.
     */
    public long lastLoggedOffSwing;
    public long lastMoved;
    public Location lastLocation;
    public long lastCheckedMovement;
    private double movedAmountThisMinute;
    public boolean hasMovedThisMinute;
    public long lastNotifyInactive;
    // hotbar, main, armor, offhand, echest
    private List<ItemStack> invDiffItems;

    public APPlayerSpigot(AuxProtectSpigot plugin, Player player) {
        super(plugin, player);

        this.player = player;
    }

    @Override
    public String getName() {
        return player.getName();
    }

    public void addActivity(Activity a) {
        synchronized (activityStack) {
            if (currentActivity == null) currentActivity = new ArrayList<>();
            currentActivity.add(a);
        }
    }

    public String concludeActivityForMinute() {
        synchronized (activityStack) {
            while (activityStack.size() >= 30) {
                activityStack.remove(0);
            }
            ActivityRecord record = null;
            if (currentActivity != null || movedAmountThisMinute > 1E-6) {
                if (currentActivity == null) currentActivity = new ArrayList<>();
                record = new ActivityRecord(currentActivity, 0, movedAmountThisMinute);
            }
            activityStack.add(record);
            currentActivity = null;
            movedAmountThisMinute = 0;
            hasMovedThisMinute = false;

            if (record == null) return ";0";
            return record.toString();
        }
    }

    public void move() {
        synchronized (activityStack) {
            Location location = getPlayer().getLocation().clone();
            if (lastLocation != null && Objects.equals(lastLocation.getWorld(), getPlayer().getWorld())) {
                movedAmountThisMinute += Math.min(lastLocation.distance(location), 10);
            }
            lastLocation = location;
            lastCheckedMovement = System.currentTimeMillis();
        }
    }

    public List<ActivityRecord> getActivityStack() {
        return activityStack;
    }

    /**
     * Data stored for a real arm swing: the main or off hand, and nothing for other animations.
     */
    public static String swingData(PlayerAnimationType type) {
        if (type == PlayerAnimationType.ARM_SWING) {
            return "main";
        }
        if (type == PlayerAnimationType.OFF_ARM_SWING) {
            return "off";
        }
        return null;
    }

    /**
     * A zero-based hotbar slot as exactly one ASCII digit, or null outside 0..8.
     */
    public static String hotbarSlotData(int slot) {
        return slot >= 0 && slot <= 8 ? Integer.toString(slot) : null;
    }

    /**
     * Data for a selection change: null when the slot did not change or is out of range.
     */
    public static String hotbarSwitchData(int previous, int next) {
        return previous == next ? null : hotbarSlotData(next);
    }

    /**
     * Builds the ordinary HOTBAR entry for an already validated slot digit.
     */
    public static DbEntry hotbarEntry(Player player, String data) {
        return new SpigotDbEntry(AuxProtectSpigot.getLabel(player), EntryAction.HOTBAR, false,
                player.getLocation(), "", data);
    }

    /**
     * Seeds the selected slot, read from the player's inventory.
     */
    public void logHotbarSlot() {
        logHotbarSlot(getPlayer().getInventory().getHeldItemSlot());
    }

    /**
     * Seeds or records a selected slot; values outside 0..8 are ignored.
     */
    public void logHotbarSlot(int slot) {
        String data = hotbarSlotData(slot);
        if (data == null) {
            return;
        }
        plugin.add(hotbarEntry(getPlayer(), data));
    }

    /**
     * Whether a swing of one hand at {@code now} is logged, recording that time when it is. A
     * throttled swing leaves the timestamp where it was, so a burst does not delay the next
     * logged swing.
     */
    public synchronized boolean shouldLogSwing(boolean offHand, long now) {
        long last = offHand ? lastLoggedOffSwing : lastLoggedMainSwing;
        if (last > 0 && now - last < SWING_LOG_INTERVAL_MS) {
            return false;
        }
        if (offHand) {
            lastLoggedOffSwing = now;
        } else {
            lastLoggedMainSwing = now;
        }
        return true;
    }

    /**
     * Records a real selection change; same or invalid slots are ignored.
     */
    public void logHotbarSwitch(int previous, int next) {
        String data = hotbarSwitchData(previous, next);
        if (data == null) {
            return;
        }
        plugin.add(hotbarEntry(getPlayer(), data));
    }

    public long logInventory(String reason) {
        if (!reason.equals("quit")) {
            invDiffItems = getInventory();
        }
        try {
            return logInventory(reason, getPlayer().getLocation(), InvSerialization.playerToByteArray(getPlayer()));
        } catch (Exception e) {
            plugin.print(e);
        }
        return -1;
    }

    public long logInventory(String reason, Location loc, byte[] inventory) {
        DbEntry entry = new SpigotDbEntry(AuxProtectSpigot.getLabel(getPlayer()), EntryAction.INVENTORY, false, loc, reason, "");
        entry.setBlob(inventory);
        plugin.add(entry);

        lastLoggedInventory = System.currentTimeMillis();
        return entry.getTime();
    }

    public synchronized void tickDiffInventory() {
        lastLoggedInventoryDiff = System.currentTimeMillis();
        if (invDiffItems == null) {
            logInventory("diff");
            return;
        }
        List<ItemStack> current = getInventory();
        for (int i = 0; i < current.size(); i++) {
            ItemStack newItem = current.get(i);
            ItemStack oldItem = invDiffItems.get(i);
            if (newItem == null && oldItem == null) {
                continue;
            }
            boolean similar;
            boolean sameqty;
            if (newItem == null || oldItem == null) {
                similar = false;
                sameqty = false;
            } else {
                similar = newItem.isSimilar(oldItem);
                sameqty = newItem.getAmount() == oldItem.getAmount();
            }
            if (similar && sameqty) {
                continue;
            }
            ItemStack item = null;
            int qty;

            if (newItem == null) {
                qty = 0;
            } else {
                // Also for an unchanged count: the stored item always has amount 1.
                qty = newItem.getAmount();
                if (!similar) {
                    item = newItem.clone();
                    item.setAmount(1);
                }
            }
            try {
                getPlugin().getSqlManager().getInvDiffManager().logInvDiff(getPlayer().getUniqueId(), i, qty, item);
            } catch (Exception e) {
                plugin.print(e);
                return;
            }
            invDiffItems.set(i, newItem);
        }
    }

    public void tickDiffPos() {
    }

    public void logPos(Location location) {
        logPos(location, false);
    }

    public void logPreTeleportPos(Location location) {
        logPos(location, true);
    }

    public void logPostTeleportPos(Location location) {
        plugin.add(new PosEntry(AuxProtectSpigot.getLabel(getPlayer()), EntryAction.TP, true, location, ""));
    }

    protected void logPos(Location location, boolean tp) {
        lastLoggedPos = System.currentTimeMillis();
        plugin.add(getCurrentPosEntry(location, tp));
    }

    protected PosEntry getCurrentPosEntry(Location location, boolean tp) {
        return new PosEntry("$" + getPlayer().getUniqueId(), tp ? EntryAction.TP : EntryAction.POS, false, location, "");
    }

    private List<ItemStack> getInventory() {
        List<ItemStack> contents = new ArrayList<>();
        PlayerInventory playerInventory = getPlayer().getInventory();
        ItemStack[] array = playerInventory.getStorageContents();
        for (int i = 9; i < array.length; i++) {
            ItemStack item = array[i];
            contents.add(item == null ? null : item.clone());
        }
        for (int i = 0; i < 9; i++) {
            ItemStack item = array[i];
            contents.add(item == null ? null : item.clone());
        }
        array = playerInventory.getArmorContents();
        for (int i = array.length - 1; i >= 0; i--) {
            ItemStack item = array[i];
            contents.add(item == null ? null : item.clone());
        }
        for (ItemStack item : playerInventory.getExtraContents()) {
            contents.add(item == null ? null : item.clone());
        }
        for (ItemStack item : getPlayer().getEnderChest()) {
            contents.add(item == null ? null : item.clone());
        }
        return contents;
    }

    @Nullable
    @Override
    public String getIPAddress() {
        if (player.getAddress() != null) return player.getAddress().getHostString();
        return null;
    }

    @Override
    public SpigotSenderAdapter getSenderAdapter() {
        return new SpigotSenderAdapter(getPlugin(), player);
    }

    @Override
    protected AuxProtectSpigot getPlugin() {
        return (AuxProtectSpigot) plugin;
    }
}
