package dev.heliosares.auxprotect.database;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class TestServerVersion {
    @Test
    public void unsupportedServer_supportedVersions_isNull() {
        assertNull(MigrationManager.unsupportedServer("8.0.36"));
        assertNull(MigrationManager.unsupportedServer("8.4.0-commercial"));
        assertNull(MigrationManager.unsupportedServer("10.11.4-MariaDB-1:10.11.4+maria~ubu2204"));
        assertNull(MigrationManager.unsupportedServer("5.5.5-10.4.32-MariaDB"));
        assertNull(MigrationManager.unsupportedServer("10.2.0-MariaDB"));
        assertNull(MigrationManager.unsupportedServer("12.3.4-MariaDB"));
    }

    @Test
    public void unsupportedServer_oldMySql_isNamed() {
        assertEquals("MySQL 5.7.44", MigrationManager.unsupportedServer("5.7.44-log"));
        assertEquals("MySQL 5.6.51", MigrationManager.unsupportedServer("5.6.51"));
    }

    @Test
    public void unsupportedServer_oldMariaDb_isNamed() {
        assertEquals("MariaDB 10.1.48", MigrationManager.unsupportedServer("10.1.48-MariaDB"));
        assertEquals("MariaDB 10.1.48", MigrationManager.unsupportedServer("5.5.5-10.1.48-MariaDB-log"));
        assertEquals("MariaDB 5.5.68", MigrationManager.unsupportedServer("5.5.68-MariaDB"));
    }

    @Test
    public void unsupportedServer_unparsableOrNull_isNull() {
        assertNull(MigrationManager.unsupportedServer("garbage"));
        assertNull(MigrationManager.unsupportedServer(null));
    }

    @Test
    public void progressString_noTotal_isAPlainNotice() {
        assertEquals("Migrating the database to v22. DO NOT INTERRUPT", MigrationManager.progressString(22, 0, 0));
    }

    @Test
    public void progressString_withTotal_showsPercent() {
        assertEquals("Migration to v22 25% complete. (50/200). DO NOT INTERRUPT", MigrationManager.progressString(22, 50, 200));
    }
}
