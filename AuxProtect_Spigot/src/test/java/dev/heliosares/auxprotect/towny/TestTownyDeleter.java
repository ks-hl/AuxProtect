package dev.heliosares.auxprotect.towny;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A deleted town or nation is logged for whoever deleted it, not for its mayor or leader.
 */
class TestTownyDeleter {
    private static final UUID ADMIN = new UUID(0, 1);
    private static final String MAYOR = "$" + new UUID(0, 2);

    @SuppressWarnings("unchecked")
    private static <T extends CommandSender> T sender(Class<T> type) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.getName().equals("getUniqueId")) return ADMIN;
            throw new UnsupportedOperationException(method.getName());
        });
    }

    @Test
    void deleterLabel_player_isThatPlayer() {
        assertEquals("$" + ADMIN, TownyListener.deleterLabel(sender(Player.class), MAYOR));
    }

    @Test
    void deleterLabel_otherSender_isConsole() {
        assertEquals("#console", TownyListener.deleterLabel(sender(CommandSender.class), MAYOR));
    }

    @Test
    void deleterLabel_noSender_isTheHead() {
        assertEquals(MAYOR, TownyListener.deleterLabel(null, MAYOR));
    }
}
