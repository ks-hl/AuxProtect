package dev.heliosares.auxprotect.database;

import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the Towny presence check that gates every reference to the Towny classes.
 */
class TestTownyDetection {
    @Test
    void isTownyPresent_missingPlugin_returnsFalse() {
        assertFalse(SpigotSQLManager.isTownyPresent(pluginManager(null)));
    }

    @Test
    void isTownyPresent_installedPlugin_returnsTrue() {
        assertTrue(SpigotSQLManager.isTownyPresent(pluginManager(new String[]{"Towny", "Essentials"})));
    }

    @Test
    void isTownyPresent_namedDifferently_returnsFalse() {
        assertFalse(SpigotSQLManager.isTownyPresent(pluginManager(new String[]{"TownyAdvanced"})));
    }

    @Test
    void isTownyPresent_nullPluginManager_returnsFalse() {
        assertFalse(SpigotSQLManager.isTownyPresent(null));
    }

    /**
     * Returns a PluginManager that answers getPlugin(name) from the given installed plugin names.
     */
    private static PluginManager pluginManager(String[] installed) {
        Plugin plugin = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> "Towny";
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "Towny";
                    default -> null;
                });
        return (PluginManager) Proxy.newProxyInstance(PluginManager.class.getClassLoader(), new Class<?>[]{PluginManager.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getPlugin" -> installed != null && args != null && args[0] != null
                            && java.util.Arrays.asList(installed).contains(args[0]) ? plugin : null;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "PluginManager";
                    default -> null;
                });
    }
}
