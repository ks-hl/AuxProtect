package dev.heliosares.auxprotect.spigot.commands;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.core.Language.L;
import dev.heliosares.auxprotect.utils.InvSerialization;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The inventory recover button stores nothing and tells staff when the items cannot be serialised.
 */
class TestInvCommandRecover {
    private final List<String> warnings = new ArrayList<>();
    private final List<Throwable> printed = new ArrayList<>();
    private final List<String> staffMessages = new ArrayList<>();

    private IAuxProtect plugin() {
        return (IAuxProtect) Proxy.newProxyInstance(IAuxProtect.class.getClassLoader(),
                new Class<?>[]{IAuxProtect.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "warning":
                            warnings.add((String) args[0]);
                            return null;
                        case "print":
                            printed.add((Throwable) args[0]);
                            return null;
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "StubPlugin";
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
    }

    private Player staff() {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[]{Player.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "sendMessage":
                            staffMessages.add(String.valueOf(args[0]));
                            return null;
                        case "getName":
                            return "Staff";
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "Staff";
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
    }

    @Test
    void serializeForRecovery_serializerThrows_warnsPrintsTellsStaffAndReturnsNull() {
        IllegalStateException failure = new IllegalStateException("boom");

        byte[] result = InvCommand.serializeForRecovery(new ItemStack[45], items -> {
            throw failure;
        }, plugin(), staff());

        assertNull(result);
        assertEquals(List.of("Error serializing inventory recovery"), warnings);
        assertEquals(1, printed.size());
        assertEquals(failure, printed.get(0));
        assertEquals(List.of(Language.translate(L.ERROR)), staffMessages);
    }

    @Test
    void serializeForRecovery_serializerSucceeds_returnsBytesAndSendsNothing() {
        ItemStack[] output = new ItemStack[45];
        List<ItemStack[]> seen = new ArrayList<>();

        byte[] result = InvCommand.serializeForRecovery(output, items -> {
            seen.add(items);
            return new byte[]{1, 2, 3};
        }, plugin(), staff());

        assertArrayEquals(new byte[]{1, 2, 3}, result);
        assertEquals(1, seen.size());
        assertTrue(seen.get(0) == output, "the menu copy is passed to the serializer");
        assertTrue(warnings.isEmpty());
        assertTrue(printed.isEmpty());
        assertTrue(staffMessages.isEmpty());
    }

    // Without a server only empty slots can be written and read.
    @Test
    void pendingItems_withExperience_readsBothAndOldReadersStillWork() throws Exception {
        byte[] blob = InvSerialization.toByteArray(new ItemStack[45], 1234);

        InvSerialization.PendingItems pending = InvSerialization.toPendingItems(blob);
        assertEquals(45, pending.items().length);
        assertEquals(1234, pending.exp());
        assertEquals(45, InvSerialization.toItemStackArray(blob).length);
    }

    @Test
    void pendingItems_storedWithoutExperience_isZero() throws Exception {
        InvSerialization.PendingItems pending = InvSerialization.toPendingItems(InvSerialization.toByteArray(new ItemStack[45]));
        assertEquals(45, pending.items().length);
        assertEquals(0, pending.exp());
    }

    @Test
    void pendingItems_unknownExperience_isStoredAsZero() throws Exception {
        assertEquals(0, InvSerialization.toPendingItems(InvSerialization.toByteArray(new ItemStack[45], -1)).exp());
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }
}
