package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.adapters.sender.SpigotSenderAdapter;
import dev.heliosares.auxprotect.core.APPermission;
import dev.heliosares.auxprotect.core.Activity;
import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.PickupEntry;
import dev.heliosares.auxprotect.database.SingleItemEntry;
import dev.heliosares.auxprotect.database.SpigotDbEntry;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import dev.heliosares.auxprotect.spigot.scheduler.ScheduledHandle;
import dev.heliosares.auxprotect.spigot.scheduler.TaskScheduler;
import dev.heliosares.auxprotect.utils.ChartRenderer;
import dev.heliosares.auxprotect.utils.InvSerialization;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDropItemEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.EntityTameEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapRenderer;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class EntityListener implements Listener {

    final ArrayList<DamageCause> blacklistedDamageCauses;
    private final AuxProtectSpigot plugin;
    /**
     * The dropped items with a pending break check.
     */
    private final Set<UUID> itemsToCheck = ConcurrentHashMap.newKeySet();

    public EntityListener(AuxProtectSpigot plugin) {
        this.plugin = plugin;
        this.blacklistedDamageCauses = new ArrayList<>();
        blacklistedDamageCauses.add(DamageCause.ENTITY_ATTACK);
        blacklistedDamageCauses.add(DamageCause.PROJECTILE);
        blacklistedDamageCauses.add(DamageCause.ENTITY_EXPLOSION);
        blacklistedDamageCauses.add(DamageCause.ENTITY_SWEEP_ATTACK);
    }

    /**
     * Schedules the dropped-item check on the region owning the item's location after one tick.
     */
    static ScheduledHandle scheduleItemBreakCheck(TaskScheduler scheduler, Item item, Runnable check) {
        Location at = item.getLocation();
        return scheduler.runAtLater(at, check, 1);
    }

    /**
     * Schedules the dropped-item check unless one is already pending for this item.
     */
    static void scheduleItemBreakCheckOnce(Set<UUID> pending, TaskScheduler scheduler, Item item, Runnable check) {
        UUID uuid = item.getUniqueId();
        if (!pending.add(uuid)) return;
        scheduleItemBreakCheck(scheduler, item, () -> {
            pending.remove(uuid);
            check.run();
        });
    }

    /**
     * Whether a hit kills: a held totem saves from everything but the void and the kill command.
     */
    static boolean isKill(double health, double damage, boolean holdsTotem, String causeName) {
        if (health - damage > 0) return false;
        // Compared by name, because 1.19.4 has no DamageCause.KILL
        return !holdsTotem || causeName.equals("VOID") || causeName.equals("KILL");
    }

    private static boolean isKill(EntityDamageEvent e) {
        return e.getEntity() instanceof LivingEntity living
                && isKill(living.getHealth(), e.getFinalDamage(), holdsTotem(living), e.getCause().name());
    }

    private static boolean holdsTotem(LivingEntity entity) {
        EntityEquipment equipment = entity.getEquipment();
        return equipment != null && (isTotem(equipment.getItem(EquipmentSlot.HAND)) || isTotem(equipment.getItem(EquipmentSlot.OFF_HAND)));
    }

    private static boolean isTotem(ItemStack item) {
        return item != null && item.getType() == Material.TOTEM_OF_UNDYING;
    }

    /**
     * The entity to name for what a damager or exploding entity did: who shot it or lit it, else itself.
     */
    static Entity getCredited(Entity entity) {
        if (entity instanceof TNTPrimed tnt && tnt.getSource() != null) {
            return getShooterOrSelf(tnt.getSource());
        }
        return getShooterOrSelf(entity);
    }

    private static Entity getShooterOrSelf(Entity entity) {
        return entity instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter ? shooter : entity;
    }

    protected static void itemBreak(IAuxProtect plugin, String cause, ItemStack item, Location location) {
        DbEntry entry = new SingleItemEntry(cause, EntryAction.BREAKITEM, false, location,
                AuxProtectSpigot.getLabel(item.getType()), "", item);
        plugin.add(entry);
    }

    public static boolean isChartMap(ItemStack item) {
        if (item.getType() == Material.FILLED_MAP && item.hasItemMeta()) {
            if (item.getItemMeta() instanceof MapMeta meta && meta.hasMapView()) {
                for (MapRenderer renderer : meta.getMapView().getRenderers()) {
                    if (renderer instanceof ChartRenderer) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplodeEvent(EntityExplodeEvent e) {
        String cause;
        Entity credited = getCredited(e.getEntity());
        if (credited != e.getEntity()) {
            cause = AuxProtectSpigot.getLabel(credited);
        } else if (e.getEntity() instanceof LivingEntity) {
            if (e.getEntity() instanceof Monster monster && monster.getTarget() != null) {
                cause = AuxProtectSpigot.getLabel(monster.getTarget());
            } else {
                cause = AuxProtectSpigot.getLabel(e.getEntity());
            }
        } else {
            cause = "#env";
        }
        DbEntry entry = new SpigotDbEntry(cause, EntryAction.EXPLODE, true, e.getEntity().getLocation(),
                AuxProtectSpigot.getLabel(e.getEntity()), "");
        plugin.add(entry);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void entityDamageByEntityEvent(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof final ItemFrame item) {
            DbEntry entry = new SingleItemEntry(AuxProtectSpigot.getLabel(getCredited(e.getDamager())), EntryAction.ITEMFRAME, false,
                    item.getLocation(), item.getItem().getType().toString().toLowerCase(Locale.ROOT), "", item.getItem());
            plugin.add(entry);
            return;
        }
        if (e.getEntity() instanceof LivingEntity) {
            if (e.getEntity().isDead()) {
                return;
            }
        }
        String itemname = "";
        Entity source = getCredited(e.getDamager());
        if (e.getDamager() instanceof Projectile && source instanceof Player) {
            itemname = "shot with ";
        }
        String targetName = AuxProtectSpigot.getLabel(e.getEntity());
        String sourceName = AuxProtectSpigot.getLabel(source);

        if (e.getCause() == DamageCause.THORNS) {
            itemname += "THORNS";
        } else if (source instanceof Player sourcePl && !(e.getDamager() instanceof TNTPrimed)) {
            // What is held when the TNT goes off has nothing to do with the damage
            plugin.getAPPlayer(sourcePl).addActivity(Activity.DAMAGE);
            itemname += sourcePl.getInventory().getItemInMainHand().getType().toString().toLowerCase(Locale.ROOT);
        }

        if (!itemname.isEmpty()) {
            itemname += ", ";
        }
        itemname += (Math.round(e.getFinalDamage() * 10) / 10.0) + "HP";

        EntryAction action = isKill(e) ? EntryAction.KILL : EntryAction.HURT;
        DbEntry entry = new SpigotDbEntry(sourceName, action, false, e.getEntity().getLocation(), targetName, itemname);
        plugin.add(entry);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemDespawn(ItemDespawnEvent e) {
        // The item /give shows for a moment, which nobody can pick up
        if (e.getEntity().getPickupDelay() == Short.MAX_VALUE) return;
        itemBreak(plugin, "#despawn", e.getEntity().getItemStack(), e.getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void entityDamageEvent(EntityDamageEvent e) {
        if (e.getEntity() instanceof Item item) {
            // The check runs on the region owning the item's location because the item's own
            // scheduler drops tasks once the item is removed.
            String cause = e instanceof EntityDamageByEntityEvent byEntity
                    ? AuxProtectSpigot.getLabel(getCredited(byEntity.getDamager()))
                    : "#" + e.getCause();
            scheduleItemBreakCheckOnce(itemsToCheck, plugin.getTaskScheduler(), item, () -> {
                if (e.getEntity().isDead() || !e.getEntity().isValid()) {
                    itemBreak(plugin, cause, item.getItemStack(), item.getLocation());
                }
            });
        }
        if (e instanceof EntityDamageByEntityEvent) {
            return; // Reaches entityDamageByEntityEvent too, which names the damager
        }
        if (e.getEntity().isDead()) {
            return;
        }
        if (blacklistedDamageCauses.contains(e.getCause())) {
            return;
        }
        if (e.getCause() == DamageCause.SUFFOCATION && e.getEntity().getType() == EntityType.ARMOR_STAND) {
            return;
        }
        String targetName = AuxProtectSpigot.getLabel(e.getEntity());

        EntryAction reason = isKill(e) ? EntryAction.KILL : EntryAction.HURT;
        DbEntry entry = new SpigotDbEntry("#env", reason, false, e.getEntity().getLocation(), targetName,
                e.getCause() + ", " + (Math.round(e.getFinalDamage() * 10) / 10.0) + "HP");
        plugin.add(entry);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onResurrect(EntityResurrectEvent e) {
        DbEntry entry = new SpigotDbEntry(AuxProtectSpigot.getLabel(e.getEntity()), EntryAction.TOTEM, false,
                e.getEntity().getLocation(), "", "");
        plugin.add(entry);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlayerDeathLowest(PlayerDeathEvent e) {
        if (EntryAction.INVENTORY.isLowestpriority()) {
            plugin.getAPPlayer(e.getEntity()).logInventory("death");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDeathMonitor(PlayerDeathEvent e) {
        if (!EntryAction.INVENTORY.isLowestpriority()) {
            plugin.getAPPlayer(e.getEntity()).logInventory("death");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDropEvent(EntityDropItemEvent e) {
        drop(e.getEntity(), e.getItemDrop().getLocation(), e.getItemDrop().getItemStack(), true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDropEvent(PlayerDropItemEvent e) {
        plugin.getAPPlayer(e.getPlayer()).addActivity(Activity.DROP);

        if (isChartMap(e.getItemDrop().getItemStack())) {
            e.getItemDrop().remove();
            return;
        }

        drop(e.getPlayer(), e.getItemDrop().getLocation(), e.getItemDrop().getItemStack(), true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickupEvent(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player player) {

            plugin.getAPPlayer(player).addActivity(Activity.PICKUP);

            if (isChartMap(e.getItem().getItemStack()) && !APPermission.LOOKUP_MONEY.hasPermission(new SpigotSenderAdapter(plugin, player))) {
                e.setCancelled(true);
                e.getItem().remove();
            }
        }

        drop(e.getEntity(), e.getItem().getLocation(), e.getItem().getItemStack(), false);

    }

    private void drop(Entity entity, Location loc, ItemStack item, boolean drop) {
        DbEntry entry;
        if (InvSerialization.isCustom(item)) {
            entry = new SingleItemEntry(AuxProtectSpigot.getLabel(entity), drop ? EntryAction.DROP : EntryAction.PICKUP, false,
                    loc, item.getType().toString().toLowerCase(Locale.ROOT), "", item);
        } else {
            entry = new PickupEntry(AuxProtectSpigot.getLabel(entity), drop ? EntryAction.DROP : EntryAction.PICKUP,
                    false, loc, item.getType().toString().toLowerCase(Locale.ROOT), item.getAmount());
        }
        plugin.add(entry);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTame(EntityTameEvent e) {
        DbEntry entry = new SpigotDbEntry(AuxProtectSpigot.getLabel(e.getOwner()), EntryAction.TAME, false,
                e.getEntity().getLocation(), AuxProtectSpigot.getLabel(e.getEntity()), "");
        plugin.add(entry);
    }

}
