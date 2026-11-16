package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.PlatformType;
import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The table prefix must be in place before {@code SQLManager.instance} is published, because every
 * {@code Table.toString()} taken during construction resolves through that singleton. The vacuum
 * must point SQLite's temporary directory at the data folder and must never fail startup.
 */
public class TestSQLManager {

    @Test
    public void SQLManager_constructWithPrefix_uidTableNameIsPrefixed() throws Exception {
        File directory = MigrationFixtures.newDirectory();
        SQLManager prefixed = null;
        SQLManager unprefixed = null;
        try {
            prefixed = new SQLManager(stubPlugin(directory), null, null, "ap", new File(directory, "prefixed.db"), null, null);
            assertTrue("uid table must carry the prefix during construction",
                    prefixed.getUidManager().getTableName().startsWith("ap_"));

            unprefixed = new SQLManager(stubPlugin(directory), null, null, null, new File(directory, "plain.db"), null, null);
            assertFalse("an empty prefix must leave the uid table bare",
                    unprefixed.getUidManager().getTableName().startsWith("ap_"));
            assertTrue("an empty prefix must leave the uid table bare",
                    unprefixed.getUidManager().getTableName().startsWith("auxprotect"));
        } finally {
            if (prefixed != null) prefixed.close();
            if (unprefixed != null) unprefixed.close();
            var field = SQLManager.class.getDeclaredField("instance");
            field.setAccessible(true);
            field.set(null, null);
        }
    }

    @Test
    public void applyTempStoreDirectory_setsPragmaToDataFolder() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "tempstore.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            assertEquals("init() has to point SQLite at the plugin data folder",
                    plugin.getDataFolder().getAbsolutePath(), readTempStoreDirectory(file));

            File other = new File(MigrationFixtures.newDirectory(), "elsewhere");
            try (Connection connection = TestMigration.openConnection(file)) {
                plugin.getSqlManager().applyTempStoreDirectory(connection, other);
            }

            assertEquals("the pragma has to take the folder it is given",
                    other.getAbsolutePath(), readTempStoreDirectory(file));
        }
    }

    @Test
    public void applyTempStoreDirectory_uncreatableFolder_doesNotThrow() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "tempstore-bad.db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            File before = new File(readTempStoreDirectory(file));
            try (Connection connection = TestMigration.openConnection(file)) {
                plugin.getSqlManager().applyTempStoreDirectory(connection, new File("/dev/null/not-a-dir"));
            }
            assertEquals("a folder that cannot be created must leave the previous setting alone",
                    before.getAbsolutePath(), new File(readTempStoreDirectory(file)).getAbsolutePath());
        }
    }

    @Test
    public void vacuum_sqliteFull_doesNotThrowAndDoesNotStamp() throws Exception {
        assertVacuumFailureIsSkipped(new SQLException("disk full", "SQLITE_FULL", 13));
    }

    @Test
    public void vacuum_otherSqlError_doesNotThrowAndDoesNotStamp() throws Exception {
        assertVacuumFailureIsSkipped(new SQLException("unable to open database file", "SQLITE_IOERR", 10));
    }

    private void assertVacuumFailureIsSkipped(SQLException failure) throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "vacuum-" + failure.getErrorCode() + ".db");
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null);
             Connection connection = TestMigration.openConnection(file)) {
            SQLManager sql = plugin.getSqlManager();
            long before = sql.getLast(connection, SQLManager.LastKeys.VACUUM);
            boolean[] fired = new boolean[1];
            SQLManager.vacuumStatementHook = () -> {
                fired[0] = true;
                throw failure;
            };
            try {
                sql.vacuum(connection);
            } finally {
                SQLManager.vacuumStatementHook = null;
            }
            assertTrue("the vacuum must reach the statement, not return early", fired[0]);
            long after = sql.getLast(connection, SQLManager.LastKeys.VACUUM);
            assertTrue("a skipped vacuum must not be stamped, was " + after, after <= 0);
            assertEquals("a skipped vacuum must not change the stored time", before, after);
        }
    }

    private static String readTempStoreDirectory(File file) throws SQLException {
        try (Connection connection = TestMigration.openConnection(file);
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("PRAGMA temp_store_directory")) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    /** Only the members touched by the constructor need a value; the rest are never called. */
    private static IAuxProtect stubPlugin(File dataFolder) {
        return (IAuxProtect) Proxy.newProxyInstance(IAuxProtect.class.getClassLoader(),
                new Class<?>[]{IAuxProtect.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getPlatform":
                            return PlatformType.SPIGOT;
                        case "getDataFolder":
                            return dataFolder;
                        default:
                            Class<?> type = method.getReturnType();
                            if (type == boolean.class) return false;
                            if (type == int.class) return 0;
                            if (type == long.class) return 0L;
                            return null;
                    }
                });
    }
}
