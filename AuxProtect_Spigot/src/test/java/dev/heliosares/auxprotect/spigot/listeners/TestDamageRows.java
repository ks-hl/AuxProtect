package dev.heliosares.auxprotect.spigot.listeners;

import org.bukkit.entity.Arrow;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.projectiles.BlockProjectileSource;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which hits are kills, and who is named for them.
 */
class TestDamageRows {

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, Map<String, Object> answers) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> answers.get(method.getName()));
    }

    private static Entity arrowShotBy(Object shooter) {
        return fake(Arrow.class, Map.of("getShooter", shooter));
    }

    private static Entity tntLitBy(Entity source) {
        return fake(TNTPrimed.class, Map.of("getSource", source));
    }

    @Test
    void isKill_damageBelowHealth_isNoKill() {
        assertFalse(EntityListener.isKill(20, 19.5, false, "FALL"));
        assertFalse(EntityListener.isKill(20, 19.5, false, "VOID"));
    }

    @Test
    void isKill_damageUsesUpTheHealth_isKill() {
        assertTrue(EntityListener.isKill(4, 4, false, "FALL"));
        assertTrue(EntityListener.isKill(4, 100, false, "ENTITY_ATTACK"));
    }

    @Test
    void isKill_totemHeld_savesExceptFromVoidAndKill() {
        assertFalse(EntityListener.isKill(4, 100, true, "FALL"));
        assertFalse(EntityListener.isKill(4, 100, true, "ENTITY_ATTACK"));
        assertTrue(EntityListener.isKill(4, 100, true, "VOID"));
        assertTrue(EntityListener.isKill(4, 100, true, "KILL"));
    }

    @Test
    void getCredited_projectile_isTheShooter() {
        Player shooter = fake(Player.class, Map.of());

        assertSame(shooter, EntityListener.getCredited(arrowShotBy(shooter)));
    }

    @Test
    void getCredited_projectileFromDispenserOrNobody_isTheProjectile() {
        Entity dispensed = arrowShotBy(fake(BlockProjectileSource.class, Map.of()));
        Entity unknown = fake(Arrow.class, Map.of());

        assertSame(dispensed, EntityListener.getCredited(dispensed));
        assertSame(unknown, EntityListener.getCredited(unknown));
    }

    @Test
    void getCredited_tnt_isWhoLitIt() {
        Player player = fake(Player.class, Map.of());

        assertSame(player, EntityListener.getCredited(tntLitBy(player)));
        assertSame(player, EntityListener.getCredited(tntLitBy(arrowShotBy(player))));
    }

    @Test
    void getCredited_tntWithoutSource_isTheTnt() {
        Entity tnt = fake(TNTPrimed.class, Map.of());

        assertSame(tnt, EntityListener.getCredited(tnt));
    }

    @Test
    void getCredited_endCrystal_isTheCrystal() {
        Entity crystal = fake(EnderCrystal.class, Map.of());

        assertSame(crystal, EntityListener.getCredited(crystal));
    }
}
