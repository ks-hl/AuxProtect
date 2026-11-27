package dev.heliosares.auxprotect.spigot.commands;

import dev.heliosares.auxprotect.adapters.message.ColorTranslator;
import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.core.APConfig;
import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.core.PlatformType;
import dev.heliosares.auxprotect.database.InvDiffManager.DiffInventoryRecord;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.SQLUserManager;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the inventory @time path at the command level: an unresolvable target, and a target
 * whose stored uid value is not a usable "$uuid", must both end at LOOKUP_PLAYERNOTFOUND before
 * any UUID parsing or inventory retrieval happens.
 */
class TestInventoryCommand {

    private static final String TARGET = "Alice";
    private static final UUID VIEWER_UUID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private Path dataDirectory;
    private StubSQLManager sql;
    private RecordingSender sender;
    private StubInventoryCommand command;

    @BeforeEach
    void setUp() throws Exception {
        dataDirectory = Files.createTempDirectory("auxprotect-inventory-command-");
        File databaseFile = new File(dataDirectory.toFile(), "test.db");

        APConfig config = new APConfig() {
            @Override
            public long getInventoryDiffInterval() {
                return 60_000L;
            }
        };

        AtomicReference<StubSQLManager> sqlRef = new AtomicReference<>();
        IAuxProtect plugin = stubPlugin(sqlRef, config, dataDirectory.toFile());
        sql = new StubSQLManager(plugin, databaseFile);
        sqlRef.set(sql);

        sender = new RecordingSender(player(), plugin);
        command = new StubInventoryCommand(plugin);
    }

    @AfterEach
    void tearDown() throws IOException {
        if (sql != null) {
            sql.close();
        }
        if (dataDirectory != null) {
            try (var paths = Files.walk(dataDirectory)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                        // A leftover temp database must not fail the test.
                    }
                });
            }
        }
    }

    @Test
    void onTime_uidMinusOne_sendsNotfoundWithoutUuidOrInventoryLookup() {
        sql.users.uid = -1;
        sql.users.uuid = null;

        assertDoesNotThrow(this::runTimePath);

        assertNotfoundResponseOnly();
        assertEquals(1, sql.users.uidFromUsernameCalls);
        assertEquals(0, sql.users.uuidFromUidCalls, "a negative uid must not be passed to getUUIDFromUID");
        assertEquals(0, command.contentsAtCalls, "an unknown player must not reach inventory retrieval");
    }

    @Test
    void onTime_uidZero_sendsNotfoundWithoutUuidOrInventoryLookup() {
        sql.users.uid = 0;
        sql.users.uuid = null;

        assertDoesNotThrow(this::runTimePath);

        assertNotfoundResponseOnly();
        assertEquals(1, sql.users.uidFromUsernameCalls);
        assertEquals(0, sql.users.uuidFromUidCalls, "uid 0 must not be passed to getUUIDFromUID");
        assertEquals(0, command.contentsAtCalls, "an unknown player must not reach inventory retrieval");
    }

    @Test
    void onTime_storedUuidNull_sendsNotfoundWithoutInventoryLookup() {
        sql.users.uid = 42;
        sql.users.uuid = null;

        assertDoesNotThrow(this::runTimePath);

        assertNotfoundResponseOnly();
        assertEquals(1, sql.users.uuidFromUidCalls);
        assertEquals(0, command.contentsAtCalls, "a null stored uuid must not reach inventory retrieval");
    }

    @Test
    void onTime_storedUuidWithoutDollarPrefix_sendsNotfoundWithoutInventoryLookup() {
        sql.users.uid = 42;
        sql.users.uuid = TARGET;

        assertDoesNotThrow(this::runTimePath);

        assertNotfoundResponseOnly();
        assertEquals(1, sql.users.uuidFromUidCalls);
        assertEquals(0, command.contentsAtCalls, "a non-$ stored value must not reach inventory retrieval");
    }

    @Test
    void onTime_malformedDollarPrefixedUuid_sendsNotfoundWithoutInventoryLookup() {
        sql.users.uid = 42;
        sql.users.uuid = "$not-a-uuid";

        assertDoesNotThrow(this::runTimePath);

        assertNotfoundResponseOnly();
        assertEquals(1, sql.users.uuidFromUidCalls);
        assertEquals(0, command.contentsAtCalls, "a malformed $uuid must not reach inventory retrieval");
    }

    private void runTimePath() throws Exception {
        command.onCommand(sender, "inventory", new String[]{"inventory", TARGET, "@2w"});
    }

    private void assertNotfoundResponseOnly() {
        String expected = ColorTranslator.translateAlternateColorCodes(
                Language.L.LOOKUP_PLAYERNOTFOUND.translate(TARGET));
        assertEquals(List.of(expected), sender.messages);
        assertTrue(sender.executedCommands.isEmpty(),
                "the @time path must not delegate to the lookup command");
    }

    private static IAuxProtect stubPlugin(AtomicReference<StubSQLManager> sql, APConfig config, File dataFolder) {
        return (IAuxProtect) Proxy.newProxyInstance(IAuxProtect.class.getClassLoader(),
                new Class<?>[]{IAuxProtect.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getPlatform":
                            return PlatformType.SPIGOT;
                        case "getSqlManager":
                            return sql.get();
                        case "getAPConfig":
                            return config;
                        case "getDataFolder":
                            return dataFolder;
                        case "getCommandPrefix":
                            return "ap ";
                        case "getCommandAlias":
                            return "ap";
                        case "runSync":
                            ((Runnable) args[0]).run();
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

    private static Player player() {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[]{Player.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getName":
                            return "Viewer";
                        case "getUniqueId":
                            return VIEWER_UUID;
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "Viewer";
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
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

    private static final class RecordingSender extends SenderAdapter<Player, IAuxProtect> {
        private final List<String> messages = new ArrayList<>();
        private final List<String> executedCommands = new ArrayList<>();

        private RecordingSender(Player sender, IAuxProtect plugin) {
            super(sender, plugin);
        }

        @Override
        public String getName() {
            return "Viewer";
        }

        @Override
        public UUID getUniqueId() {
            return VIEWER_UUID;
        }

        @Override
        public boolean hasPermission(String node) {
            return true;
        }

        @Override
        public void executeCommand(String command) {
            executedCommands.add(command);
        }

        @Override
        public boolean isConsole() {
            return false;
        }

        @Override
        protected void sendMessageRaw_(String message) {
            messages.add(message);
        }
    }

    private static final class StubInventoryCommand extends InventoryCommand<Player, IAuxProtect, RecordingSender> {
        private int contentsAtCalls;

        private StubInventoryCommand(IAuxProtect plugin) {
            super(plugin);
        }

        @Override
        DiffInventoryRecord getContentsAt(int uid, long time) {
            contentsAtCalls++;
            return null;
        }
    }

    private static final class StubSQLManager extends SQLManager {
        private final StubUserManager users;

        private StubSQLManager(IAuxProtect plugin, File databaseFile)
                throws ClassNotFoundException, java.sql.SQLException, IOException {
            super(plugin, null, null, null, databaseFile, null, null);
            users = new StubUserManager(plugin, this);
        }

        @Override
        public SQLUserManager getUserManager() {
            return users;
        }
    }

    private static final class StubUserManager extends SQLUserManager {
        private int uid;
        private String uuid;
        private int uidFromUsernameCalls;
        private int uuidFromUidCalls;

        private StubUserManager(IAuxProtect plugin, SQLManager sql) {
            super(plugin, sql);
        }

        @Override
        public int getUIDFromUsername(String name) {
            uidFromUsernameCalls++;
            return uid;
        }

        @Override
        public String getUUIDFromUID(int uid) {
            uuidFromUidCalls++;
            return uuid;
        }
    }
}
