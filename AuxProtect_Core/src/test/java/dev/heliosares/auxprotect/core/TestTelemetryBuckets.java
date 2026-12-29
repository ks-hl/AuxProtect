package dev.heliosares.auxprotect.core;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class TestTelemetryBuckets {
    private static final long D = 86_400_000L;

    @Test
    public void rows_vector0_Under_1M() {
        assertEquals("rows", "Under 1M", TelemetryBuckets.rows(0L, false));
    }

    @Test
    public void rows_vector1_Under_1M() {
        assertEquals("rows", "Under 1M", TelemetryBuckets.rows(999999L, false));
    }

    @Test
    public void rows_vector2_1M_10M() {
        assertEquals("rows", "1M-10M", TelemetryBuckets.rows(1000000L, false));
    }

    @Test
    public void rows_vector3_1M_10M() {
        assertEquals("rows", "1M-10M", TelemetryBuckets.rows(9999999L, false));
    }

    @Test
    public void rows_vector4_10M_100M() {
        assertEquals("rows", "10M-100M", TelemetryBuckets.rows(10000000L, false));
    }

    @Test
    public void rows_vector5_10M_100M() {
        assertEquals("rows", "10M-100M", TelemetryBuckets.rows(58000000L, false));
    }

    @Test
    public void rows_vector6_100M_1B() {
        assertEquals("rows", "100M-1B", TelemetryBuckets.rows(100000000L, false));
    }

    @Test
    public void rows_vector7_100M_1B() {
        assertEquals("rows", "100M-1B", TelemetryBuckets.rows(999999999L, false));
    }

    @Test
    public void rows_vector8_Over_1B() {
        assertEquals("rows", "Over 1B", TelemetryBuckets.rows(1000000000L, false));
    }

    @Test
    public void rows_vector9_Over_1B() {
        assertEquals("rows", "Over 1B", TelemetryBuckets.rows(11050000000L, false));
    }

    @Test
    public void rows_vector10_Under_1M() {
        assertEquals("rows", "Under 1M", TelemetryBuckets.rows(-5L, false));
    }

    @Test
    public void rows_vector11_Not_counted() {
        assertEquals("rows", "Not counted", TelemetryBuckets.rows(5000000L, true));
    }

    @Test
    public void autoPurge_vector0() {
        assertEquals("autoPurge", "Off", TelemetryBuckets.autoPurge(false, 180 * D, false));
    }

    @Test
    public void autoPurge_vector1() {
        assertEquals("autoPurge", "Off", TelemetryBuckets.autoPurge(false, -1, true));
    }

    @Test
    public void autoPurge_vector2() {
        assertEquals("autoPurge", "Off", TelemetryBuckets.autoPurge(true, -1, false));
    }

    @Test
    public void autoPurge_vector3() {
        assertEquals("autoPurge", "Per table only", TelemetryBuckets.autoPurge(true, -1, true));
    }

    @Test
    public void autoPurge_vector4() {
        assertEquals("autoPurge", "Under 30d", TelemetryBuckets.autoPurge(true, 14 * D, false));
    }

    @Test
    public void autoPurge_vector5() {
        assertEquals("autoPurge", "Under 30d", TelemetryBuckets.autoPurge(true, 29 * D, false));
    }

    @Test
    public void autoPurge_vector6() {
        assertEquals("autoPurge", "30-89d", TelemetryBuckets.autoPurge(true, 30 * D, false));
    }

    @Test
    public void autoPurge_vector7() {
        assertEquals("autoPurge", "30-89d", TelemetryBuckets.autoPurge(true, 89 * D, false));
    }

    @Test
    public void autoPurge_vector8() {
        assertEquals("autoPurge", "90-179d", TelemetryBuckets.autoPurge(true, 90 * D, false));
    }

    @Test
    public void autoPurge_vector9() {
        assertEquals("autoPurge", "90-179d", TelemetryBuckets.autoPurge(true, 179 * D, false));
    }

    @Test
    public void autoPurge_vector10() {
        assertEquals("autoPurge", "180d", TelemetryBuckets.autoPurge(true, 180 * D, false));
    }

    @Test
    public void autoPurge_vector11() {
        assertEquals("autoPurge", "180d", TelemetryBuckets.autoPurge(true, 180 * D + 3_600_000L, false));
    }

    @Test
    public void autoPurge_vector12() {
        assertEquals("autoPurge", "181-364d", TelemetryBuckets.autoPurge(true, 181 * D, false));
    }

    @Test
    public void autoPurge_vector13() {
        assertEquals("autoPurge", "181-364d", TelemetryBuckets.autoPurge(true, 364 * D, false));
    }

    @Test
    public void autoPurge_vector14() {
        assertEquals("autoPurge", "365d or more", TelemetryBuckets.autoPurge(true, 365 * D, false));
    }

    @Test
    public void autoPurge_vector15() {
        assertEquals("autoPurge", "365d or more", TelemetryBuckets.autoPurge(true, 3650 * D, false));
    }

    @Test
    public void databaseServer_vector0() {
        TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(true, "8.0.36");
        assertEquals("type", "MySQL", s.type());
        assertEquals("version", "8.0", s.version());
        assertEquals("label", "MySQL 8.0", s.label());
    }

    @Test
    public void databaseServer_vector1() {
        TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(true, "8.4.0-commercial");
        assertEquals("type", "MySQL", s.type());
        assertEquals("version", "8.4", s.version());
        assertEquals("label", "MySQL 8.4", s.label());
    }

    @Test
    public void databaseServer_vector2() {
        TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(true, "5.7.44-log");
        assertEquals("type", "MySQL", s.type());
        assertEquals("version", "5.7", s.version());
        assertEquals("label", "MySQL 5.7", s.label());
    }

    @Test
    public void databaseServer_vector3() {
        TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(true, "8.0.11-TiDB-v7.5.0");
        assertEquals("type", "MySQL", s.type());
        assertEquals("version", "8.0", s.version());
        assertEquals("label", "MySQL 8.0", s.label());
    }

    @Test
    public void databaseServer_vector4() {
        TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(true, "5.5.5-10.6.12-MariaDB-1:10.6.12+maria~ubu2004");
        assertEquals("type", "MariaDB", s.type());
        assertEquals("version", "10.6", s.version());
        assertEquals("label", "MariaDB 10.6", s.label());
    }

    @Test
    public void databaseServer_vector5() {
        TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(true, "11.4.5-MariaDB");
        assertEquals("type", "MariaDB", s.type());
        assertEquals("version", "11.4", s.version());
        assertEquals("label", "MariaDB 11.4", s.label());
    }

    @Test
    public void databaseServer_vector6() {
        TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(true, "12.3.4-MariaDB");
        assertEquals("type", "MariaDB", s.type());
        assertEquals("version", "12.3", s.version());
        assertEquals("label", "MariaDB 12.3", s.label());
    }

    @Test
    public void databaseServer_vector7() {
        TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(true, "5.5.68-MariaDB");
        assertEquals("type", "MariaDB", s.type());
        assertEquals("version", "5.5", s.version());
        assertEquals("label", "MariaDB 5.5", s.label());
    }

    @Test
    public void databaseServer_vector8() {
        TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(true, "garbage");
        assertEquals("type", "MySQL", s.type());
        assertEquals("version", "Unknown", s.version());
        assertEquals("label", "MySQL Unknown", s.label());
    }

    @Test
    public void databaseServer_vector9() {
        TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(true, null);
        assertEquals("type", "MySQL", s.type());
        assertEquals("version", "Unknown", s.version());
        assertEquals("label", "MySQL Unknown", s.label());
    }

    @Test
    public void databaseServer_vector10() {
        TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(false, "3.42.0");
        assertEquals("type", "SQLite", s.type());
        assertEquals("version", "3.42", s.version());
        assertEquals("label", "SQLite 3.42", s.label());
    }

    @Test
    public void databaseServer_vector11() {
        TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(false, "3.50.1.0");
        assertEquals("type", "SQLite", s.type());
        assertEquals("version", "3.50", s.version());
        assertEquals("label", "SQLite 3.50", s.label());
    }

    @Test
    public void databaseServer_vector12() {
        TelemetryBuckets.DatabaseServer s = TelemetryBuckets.databaseServer(false, null);
        assertEquals("type", "SQLite", s.type());
        assertEquals("version", "Unknown", s.version());
        assertEquals("label", "SQLite Unknown", s.label());
    }

    @Test
    public void language_vector0() {
        assertEquals("language", "en-us", TelemetryBuckets.language("en-us"));
    }

    @Test
    public void language_vector1() {
        assertEquals("language", "pt-br", TelemetryBuckets.language("PT-BR"));
    }

    @Test
    public void language_vector2() {
        assertEquals("language", "zh-cn", TelemetryBuckets.language("zh-cn"));
    }

    @Test
    public void language_vector3() {
        assertEquals("language", "Other", TelemetryBuckets.language("my-custom"));
    }

    @Test
    public void language_vector4() {
        assertEquals("language", "Other", TelemetryBuckets.language(""));
    }

    @Test
    public void language_vector5() {
        assertEquals("language", "Other", TelemetryBuckets.language(null));
    }

    @Test
    public void latencyLine_vectors() {
        assertEquals("odd", "median 0.6 ms, max 0.7 ms (3 round trips)", TelemetryBuckets.latencyLine(new long[]{500_000, 600_000, 700_000}));
        assertEquals("even", "median 0.6 ms, max 0.8 ms (2 round trips)", TelemetryBuckets.latencyLine(new long[]{800_000, 400_000}));
        assertEquals("single", "median 1.2 ms, max 1.2 ms (1 round trip)", TelemetryBuckets.latencyLine(new long[]{1_234_567}));
        assertEquals("empty", "unavailable", TelemetryBuckets.latencyLine(new long[]{}));
        assertEquals("null", "unavailable", TelemetryBuckets.latencyLine(null));
    }

    @Test
    public void latency_buckets() {
        assertEquals("Under 1 ms", TelemetryBuckets.latency(new long[]{999_999}));
        assertEquals("1-5 ms", TelemetryBuckets.latency(new long[]{1_000_000}));
        assertEquals("1-5 ms", TelemetryBuckets.latency(new long[]{4_999_999}));
        assertEquals("5-20 ms", TelemetryBuckets.latency(new long[]{5_000_000}));
        assertEquals("5-20 ms", TelemetryBuckets.latency(new long[]{19_999_999}));
        assertEquals("Over 20 ms", TelemetryBuckets.latency(new long[]{20_000_000}));
        assertEquals(null, TelemetryBuckets.latency(new long[]{}));
    }

    @Test
    public void medianMillis_empty_isMinusOne() {
        assertEquals(-1, TelemetryBuckets.medianMillis(new long[]{}), 0);
    }

    @Test
    public void hookChartId_legacyHooks_keepHyphenatedLowercaseIds() {
        assertEquals("hook-towny", TelemetryBuckets.hookChartId("Towny"));
        assertEquals("hook-shopguiplus", TelemetryBuckets.hookChartId("ShopGuiPlus"));
        assertEquals("hook-economyshopgui", TelemetryBuckets.hookChartId("EconomyShopGUI"));
        assertEquals("hook-auctionhouse", TelemetryBuckets.hookChartId("AuctionHouse"));
        assertEquals("hook-chestshop", TelemetryBuckets.hookChartId("ChestShop"));
        assertEquals("hook-essentials", TelemetryBuckets.hookChartId("Essentials"));
        assertEquals("hook-jobs", TelemetryBuckets.hookChartId("Jobs"));
        assertEquals("hook-playerauctions", TelemetryBuckets.hookChartId("PlayerAuctions"));
        assertEquals("hook-dynamicshop", TelemetryBuckets.hookChartId("DynamicShop"));
    }

    @Test
    public void hookChartId_vault_keepsItsLegacyId() {
        assertEquals("hook-vault", TelemetryBuckets.hookChartId("Vault"));
    }

    @Test
    public void hookChartId_newHooks_useCamelCaseIds() {
        assertEquals("hookCoreProtect", TelemetryBuckets.hookChartId("CoreProtect"));
        assertEquals("hookExcellentCrates", TelemetryBuckets.hookChartId("ExcellentCrates"));
    }

    @Test
    public void hookChartId_unsafeCharacters_areRemoved() {
        String id = TelemetryBuckets.hookChartId("Some-New.Plugin");
        assertEquals("hookSomeNewPlugin", id);
        assertEquals(true, id.matches("^[A-Za-z0-9_]+$"));
    }
}
