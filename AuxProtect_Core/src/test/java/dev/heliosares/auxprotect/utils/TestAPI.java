package dev.heliosares.auxprotect.utils;

import dev.heliosares.auxprotect.api.AuxProtectAPI;
import dev.heliosares.auxprotect.core.Parameters;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.Table;
import dev.heliosares.auxprotect.exceptions.AlreadyExistsException;
import dev.heliosares.auxprotect.exceptions.LookupException;
import dev.heliosares.auxprotect.exceptions.ParseException;
import dev.kshl.kshlib.exceptions.BusyException;
import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;

public class TestAPI {
    private final List<Consumer<DbEntry>> listeners = new ArrayList<>();
    private TestPlugin plugin;

    private TestPlugin newPlugin() throws SQLException, BusyException, IOException, ClassNotFoundException {
        plugin = new TestPlugin(null, null, null, null, null, null);
        plugin.pauseQueue();
        return plugin;
    }

    private void addListener(Consumer<DbEntry> listener) {
        listeners.add(listener);
        AuxProtectAPI.addEntryListener(listener);
    }

    @After
    public void tearDown() {
        for (Consumer<DbEntry> listener : listeners) {
            try {
                AuxProtectAPI.removeEntryListener(listener);
            } catch (RuntimeException ignored) {
            }
        }
        listeners.clear();
        if (plugin != null) {
            plugin.drain();
            plugin.close();
            plugin = null;
        }
    }

    @Test
    public void testAPI() throws SQLException, BusyException, IOException, ClassNotFoundException, AlreadyExistsException, LookupException, ParseException {
        TestPlugin testPlugin = newPlugin();
        EntryAction testAction = AuxProtectAPI.createAction("test", "test_action", "test_action", null);
        assertNotNull(testAction);
        assertThrows(AlreadyExistsException.class, () -> AuxProtectAPI.createAction("test", "test_action", "test_action", null));

        DbEntry entry = new DbEntry("user", testAction, false, "target", "data");
        testPlugin.add(entry);
        testPlugin.drain();
        var lookup = testPlugin.getSqlManager().getLookupManager().lookup(new Parameters(Table.AUXPROTECT_API).addAction(null, testAction, 0));
        assertFalse(lookup.isEmpty());
    }

    @Test
    public void add_throwingListener_doesNotThrowAndLaterListenersReceive() throws Exception {
        TestPlugin testPlugin = newPlugin();
        List<DbEntry> received = new ArrayList<>();
        Consumer<DbEntry> throwing = entry -> {
            throw new RuntimeException("listener boom");
        };
        addListener(throwing);
        addListener(received::add);

        DbEntry entry = new DbEntry("Heliosares", EntryAction.PLUGINLOAD, false, "AuxProtect", "");
        int queuedBefore = Table.AUXPROTECT_MAIN.getQueueSize();
        AuxProtectAPI.add(entry);

        assertEquals(queuedBefore + 1, Table.AUXPROTECT_MAIN.getQueueSize());
        assertEquals(List.of(entry), received);
    }

    @Test
    public void removeSelfDuringDispatch_doesNotThrow() throws Exception {
        newPlugin();
        AtomicInteger calls = new AtomicInteger();
        Consumer<DbEntry> selfRemoving = new Consumer<>() {
            @Override
            public void accept(DbEntry entry) {
                calls.incrementAndGet();
                AuxProtectAPI.removeEntryListener(this);
            }
        };
        addListener(selfRemoving);

        AuxProtectAPI.add(new DbEntry("Omlio", EntryAction.PLUGINLOAD, false, "AuxProtect", ""));

        assertEquals(1, calls.get());
    }

    @Test
    public void getInstanceAfterClear_throwsNotInitialized() throws Exception {
        TestPlugin testPlugin = newPlugin();
        AuxProtectAPI.clearInstance(testPlugin);

        RuntimeException thrown = assertThrows(RuntimeException.class, AuxProtectAPI::getInstance);
        assertEquals("AuxProtect not initialized", thrown.getMessage());
    }

    @Test
    public void createAction_nullKey_throwsIllegalArgument() throws Exception {
        newPlugin();

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> AuxProtectAPI.createAction("test", null, "test_action", null));
        assertEquals("plugin, key and ntext must not be null", thrown.getMessage());
    }

    @Test
    public void createAction_declaresTheApiBusyException() throws Exception {
        Class<?> api = dev.heliosares.auxprotect.exceptions.BusyException.class;
        Class<?> kshlib = dev.kshl.kshlib.exceptions.BusyException.class;
        java.lang.reflect.Method[] methods = {
                AuxProtectAPI.class.getMethod("createAction", String.class, String.class, String.class, String.class),
                dev.heliosares.auxprotect.database.DbEntry.class.getMethod("getUser"),
                dev.heliosares.auxprotect.database.DbEntry.class.getMethod("getBlob")};
        for (java.lang.reflect.Method method : methods) {
            java.util.List<Class<?>> types = java.util.Arrays.asList(method.getExceptionTypes());
            org.junit.Assert.assertTrue(method.getName(), types.contains(api));
            org.junit.Assert.assertFalse(method.getName(), types.contains(kshlib));
        }
        dev.kshl.kshlib.exceptions.BusyException original = new dev.kshl.kshlib.exceptions.BusyException("busy");
        dev.heliosares.auxprotect.exceptions.BusyException wrapped =
                dev.heliosares.auxprotect.exceptions.BusyException.wrap(original);
        org.junit.Assert.assertSame(original, wrapped.getCause());
        org.junit.Assert.assertSame(wrapped, dev.heliosares.auxprotect.exceptions.BusyException.wrap(wrapped));
    }
}
