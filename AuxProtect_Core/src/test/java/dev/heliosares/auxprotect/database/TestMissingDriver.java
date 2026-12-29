package dev.heliosares.auxprotect.database;

import org.junit.Test;

import java.sql.SQLException;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TestMissingDriver {
    @Test
    public void isCause_missingClassAnywhereInTheChain_isTrue() {
        assertTrue(MissingDriver.isCause(new ClassNotFoundException("com.mysql.cj.jdbc.Driver"), true));
        assertTrue(MissingDriver.isCause(new NoClassDefFoundError("org/sqlite/SQLiteConfig"), false));
        assertTrue(MissingDriver.isCause(new RuntimeException("pool", new SQLException(new NoClassDefFoundError("org/sqlite/JDBC"))), false));
    }

    @Test
    public void isCause_wrapperNamesOnlyTheClass_isTrue() {
        assertTrue(MissingDriver.isCause(new RuntimeException("Failed to load driver class com.mysql.cj.jdbc.Driver in either class loader"), true));
        assertTrue(MissingDriver.isCause(new RuntimeException("com.mysql.cj.jdbc.Driver"), true));
        assertTrue(MissingDriver.isCause(new SQLException("No suitable driver"), true));
    }

    @Test
    public void isCause_otherFailures_isFalse() {
        assertFalse(MissingDriver.isCause(null, true));
        assertFalse(MissingDriver.isCause(new SQLException((String) null), true));
        assertFalse(MissingDriver.isCause(new SQLException("Access denied for user"), true));
        assertFalse(MissingDriver.isCause(new ClassNotFoundException("dev.kshl.Other"), true));
        assertFalse(MissingDriver.isCause(new RuntimeException("org.sqlite.SQLiteException: [SQLITE_BUSY]"), false));
        assertFalse("the other database's driver is not needed", MissingDriver.isCause(new NoClassDefFoundError("org/sqlite/JDBC"), true));
    }
}
