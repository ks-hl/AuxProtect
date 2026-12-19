package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.adapters.message.GenericBuilder;
import dev.heliosares.auxprotect.adapters.message.GenericComponent;
import dev.heliosares.auxprotect.core.IAuxProtect;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A shop transaction without a Vault economy stores SQL NULL as its balance and shows no balance part.
 */
class TestTransactionBalance {

    private static void createTable(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE tx (time BIGINT PRIMARY KEY, balance DECIMAL(15,3), target_id2 INTEGER)");
        }
    }

    private static void insert(Connection connection, long time, Double balance) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO tx (time, balance, target_id2) VALUES (?, ?, ?)")) {
            statement.setLong(1, time);
            SpigotSQLManager.bindBalance(statement, 2, balance);
            statement.setInt(3, 7);
            statement.executeUpdate();
        }
    }

    private static Double read(Connection connection, long time) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT balance FROM tx WHERE time = ?")) {
            statement.setLong(1, time);
            try (ResultSet rs = statement.executeQuery()) {
                assertTrue(rs.next());
                return SpigotSQLManager.readBalance(rs);
            }
        }
    }

    @Test
    void bindBalance_null_storesSqlNullAndReadsBackNull() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            createTable(connection);
            insert(connection, 1L, null);

            try (Statement statement = connection.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT balance IS NULL, target_id2 FROM tx WHERE time = 1")) {
                assertTrue(rs.next());
                assertTrue(rs.getBoolean(1), "balance must be SQL NULL, not 0");
                assertEquals(7, rs.getInt(2), "the next parameter index is unchanged");
            }
            assertNull(read(connection, 1L));
        }
    }

    @Test
    void bindBalance_value_roundTripsUnchanged() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            createTable(connection);
            insert(connection, 1L, 1234.5);
            insert(connection, 2L, 0.0);

            assertEquals(1234.5, read(connection, 1L));
            assertEquals(0.0, read(connection, 2L), "a real zero balance stays zero, not empty");
        }
    }

    @Test
    void bindBalance_mixedRows_eachKeepsItsOwnValue() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            createTable(connection);
            insert(connection, 1L, 10.0);
            insert(connection, 2L, null);
            insert(connection, 3L, -2.25);

            assertEquals(10.0, read(connection, 1L));
            assertNull(read(connection, 2L));
            assertEquals(-2.25, read(connection, 3L));
        }
    }

    private static IAuxProtect moneyPlugin() {
        return (IAuxProtect) Proxy.newProxyInstance(IAuxProtect.class.getClassLoader(),
                new Class<?>[]{IAuxProtect.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "formatMoney":
                            return "$" + args[0];
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "MoneyPlugin";
                        default:
                            return null;
                    }
                });
    }

    private static String renderData(Double balance) {
        IAuxProtect plugin = moneyPlugin();
        List<String> texts = new ArrayList<>();
        GenericBuilder builder = new GenericBuilder(plugin) {
            @Override
            public GenericBuilder append(GenericComponent component) {
                texts.add(component.getText());
                return super.append(component);
            }
        };
        TransactionEntry entry = new TransactionEntry(1L, 1, EntryAction.SHOP_SGP, true, "world", 0, 0, 0, 0, 0,
                2, "", (short) 1, 5.0, balance, 0, null);
        entry.appendData(builder, plugin, null);
        return String.join("", texts);
    }

    @Test
    void appendData_nullBalance_appendsNothing() {
        assertEquals("", renderData(null));
    }

    @Test
    void appendData_balance_showsBalancePart() {
        String text = renderData(12.5);
        assertTrue(text.contains("Balance: $12.5"), text);
        assertTrue(text.contains("["), text);
        assertTrue(text.contains("]"), text);
        assertFalse(text.isEmpty());
    }
}
