package dev.heliosares.auxprotect.utils;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

public class Pane implements InventoryHolder {
    private static final Set<Pane> openPanes = ConcurrentHashMap.newKeySet();
    public final Type type;
    private final Player player;
    private final List<Consumer<Pane>> onClose = new ArrayList<>();
    private Inventory inventory;
    private ArrayList<Button> buttons;
    private boolean cancelled;
    private Consumer<ItemStack[]> onShutdown;

    public Pane(Type type, Player player) {
        this.type = type;
        this.player = player;
        openPanes.add(this);
    }

    public static void shutdown() {
        List<Pane> panes = List.copyOf(openPanes);
        // Hand the contents over before the pane is cancelled or closed, so the close event does not hand them out twice.
        for (Pane p : panes) {
            if (!p.cancelled && p.onShutdown != null && p.inventory != null) {
                try {
                    p.onShutdown.accept(p.inventory.getContents());
                    p.inventory.clear();
                } catch (Throwable t) {
                    // A failing handler must not stop the other panes; nothing can hold its items once the pane closes.
                    Logger.getLogger("AuxProtect").log(Level.SEVERE,
                            "Could not save an open menu on shutdown; its items are lost", t);
                }
            }
        }
        for (Pane p : panes) {
            p.cancelled = true;
            if (p.getPlayer() != null) {
                p.getPlayer().closeInventory();
            }
        }
        openPanes.clear();
    }

    /**
     * Whether the holder is a pane of this type that has not been closed or cancelled.
     */
    public static boolean isOpen(InventoryHolder holder, Type type) {
        return holder instanceof Pane pane && pane.type == type && !pane.isCancelled();
    }

    static int openPaneCount() {
        return openPanes.size();
    }

    @Nonnull
    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
        buttons = new ArrayList<>();
    }

    public void addButton(int slot, Material type, Runnable action, String name) {
        addButton(slot, type, action, name, null);
    }

    public void addButton(int slot, Material type, Runnable action, @Nullable String name, @Nullable List<String> lore) {
        if (inventory == null) throw new IllegalStateException("Inventory not set before adding button");

        ItemStack item = new ItemStack(type);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) throw new IllegalArgumentException("Null meta on specified item");
        if (name != null) {
            meta.setDisplayName(name);
        }
        if (lore != null) {
            meta.setLore(lore);
        }
        item.setItemMeta(meta);
        inventory.setItem(slot, item);
        buttons.add(new Button(action, slot));
    }

    public boolean click(int slot) {
        if (buttons == null || cancelled) {
            return false;
        }
        for (Button button : buttons) {
            if (slot == button.index) {
                if (button.run != null) {
                    button.run.run();
                }
                return true;
            }
        }
        return false;
    }

    public void onClose(Consumer<Pane> run) {
        this.onClose.add(run);
    }

    /**
     * Registers the handler that receives the inventory contents when the server shuts down with this pane open; a second call replaces the first.
     */
    public void onShutdown(Consumer<ItemStack[]> save) {
        this.onShutdown = save;
    }

    public void close() {
        if (cancelled) {
            return;
        }
        for (Consumer<Pane> run : onClose) {
            run.accept(this);
        }
        cancelled = true;
        openPanes.remove(this);
    }

    /**
     * Makes a closed or cancelled pane live again, for a menu reopened after a sub-menu.
     */
    public void reopen() {
        cancelled = false;
        openPanes.add(this);
    }

    public void cancel() {
        openPanes.remove(this);
        cancelled = true;
    }

    public boolean isCancelled() {
        return cancelled;
    }

    public Player getPlayer() {
        return player;
    }

    public enum Type {
        CLAIM, SHOW
    }

    private record Button(Runnable run, int index) {
    }
}