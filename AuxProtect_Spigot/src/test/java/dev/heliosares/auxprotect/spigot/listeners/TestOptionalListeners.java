package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.towny.TownyListener;
import org.bukkit.event.EventHandler;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Listeners that must load on old servers must not name events that only newer servers have.
 */
class TestOptionalListeners {
    private static final String MOUNT = "org.bukkit.event.entity.EntityMountEvent";
    private static final String DISMOUNT = "org.bukkit.event.entity.EntityDismountEvent";
    private static final String LOOT = "org.bukkit.event.block.BlockDispenseLootEvent";

    private static Set<String> handled(Class<?> type) {
        Set<String> names = new java.util.TreeSet<>();
        for (Method method : type.getDeclaredMethods()) {
            if (!method.isAnnotationPresent(EventHandler.class)) continue;
            for (Class<?> parameter : method.getParameterTypes()) names.add(parameter.getName());
        }
        return names;
    }

    @Test
    void entityAndWorldListeners_haveNoHandlerForVersionSpecificEvents() {
        for (Class<?> type : List.of(EntityListener.class, WorldListener.class)) {
            for (Method method : type.getDeclaredMethods()) {
                for (Class<?> parameter : method.getParameterTypes()) {
                    String name = parameter.getName();
                    assertFalse(name.equals(MOUNT) || name.equals(DISMOUNT) || name.equals(LOOT),
                            type.getSimpleName() + " must not name " + name);
                }
            }
        }
    }

    @Test
    void mountListener_handlesMountAndDismount() {
        assertEquals(Set.of(DISMOUNT, MOUNT), handled(MountListener.class));
    }

    @Test
    void lootDispenseListener_handlesLootDispense() {
        assertEquals(Set.of(LOOT), handled(LootDispenseListener.class));
    }

    @Test
    void townyListener_mayorChange_handlesOnlyTheEventFiredForEveryChange() {
        Set<String> events = handled(TownyListener.class);

        assertTrue(events.contains("com.palmergames.bukkit.towny.event.town.TownMayorChangedEvent"));
        assertFalse(events.contains("com.palmergames.bukkit.towny.event.town.TownMayorChangeEvent"));
    }
}
