package dev.heliosares.auxprotect.database;

import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reads the inventory history through the real queries on SQLite and on MariaDB.
 */
@ExtendWith(BothDatabases.class)
class TestInvDiffHistoryJdbc {

    private static final long LOW = 100_000L;
    private static final long HIGH = 200_000L;
    private static final Set<Integer> SLOTS = Set.of(36, 37, 38, 39);

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readHistory_seedAndLaterAnchors_returnsBoundedOrderedRows(boolean mysql) throws Exception {
        try (Connection connection = BothDatabases.open(mysql)) {
            createTables(connection);
            populate(connection);

            Map<Integer, InvDiffManager.InventoryHistory> history =
                    InvDiffManager.readHistory(connection, List.of(11, 22, 44), LOW, HIGH, SLOTS, mysql);

            assertFalse(history.containsKey(33), "an unrequested actor is not read");

            InvDiffManager.InventoryHistory eleven = history.get(11);
            assertEquals(List.of(90_000L, 150_000L), times(eleven));
            assertArrayEquals(new byte[]{1}, eleven.snapshots().get(0).blob());
            assertArrayEquals(new byte[]{2}, eleven.snapshots().get(1).blob());
            assertEquals(List.of(101_000L, 140_000L, 190_000L, 200_000L),
                    eleven.diffs().stream().map(InvDiffManager.TimedDiff::snowflake).toList());

            InvDiffManager.TimedDiff qtyOnly = eleven.diffs().get(0);
            assertEquals(36, qtyOnly.slot());
            assertEquals(2, qtyOnly.qty());
            assertNull(qtyOnly.damage());
            assertNull(qtyOnly.blob(), "qty-only rows stay NULL, not empty bytes");

            InvDiffManager.TimedDiff replacement = eleven.diffs().get(1);
            assertEquals(37, replacement.slot());
            assertNull(replacement.qty());
            assertEquals(7, replacement.damage());
            assertArrayEquals(new byte[]{9}, replacement.blob());

            InvDiffManager.TimedDiff cleared = eleven.diffs().get(2);
            assertEquals(0, cleared.qty(), "a clear row is kept");
            assertNull(cleared.blob());

            assertEquals(200_000L, eleven.diffs().get(3).snowflake(),
                    "a row exactly at the inclusive high bound is kept");

            InvDiffManager.InventoryHistory twentyTwo = history.get(22);
            assertEquals(List.of(120_000L, 200_000L), times(twentyTwo),
                    "no seed before start still yields later full anchors, including one at high");
            assertEquals(List.of(120_000L, 120_001L),
                    twentyTwo.diffs().stream().map(InvDiffManager.TimedDiff::snowflake).toList(),
                    "a no-seed actor keeps a diff at its first anchor's raw key but drops rows before it");

            InvDiffManager.InventoryHistory fortyFour = history.get(44);
            assertEquals(List.of(100_000L), times(fortyFour), "a seed exactly at the lower bound is used once");
            assertEquals(List.of(100_001L),
                    fortyFour.diffs().stream().map(InvDiffManager.TimedDiff::snowflake).toList(),
                    "a diff at the seed's own raw time is not replayed");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readHistory_newerJoinedRowWithNullPayload_stillUsesOlderUsableSeed(boolean mysql) throws Exception {
        try (Connection connection = BothDatabases.open(mysql)) {
            createTables(connection);
            snapshot(connection, 55, 90_000L, new byte[]{7});
            snapshotWithNullPayload(connection, 55, 95_000L);
            diff(connection, 55, 92_000L, 36, 8, null, null);

            Map<Integer, InvDiffManager.InventoryHistory> history =
                    InvDiffManager.readHistory(connection, List.of(55), LOW, HIGH, Set.of(36), mysql);

            assertEquals(List.of(90_000L), times(history.get(55)),
                    "a newer joined row with a NULL payload must not hide the older usable seed");
            assertArrayEquals(new byte[]{7}, history.get(55).snapshots().get(0).blob());
            assertEquals(List.of(92_000L),
                    history.get(55).diffs().stream().map(InvDiffManager.TimedDiff::snowflake).toList(),
                    "diffs after the usable seed are preserved");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readHistory_requestedSlotSubset_excludesOtherSlots(boolean mysql) throws Exception {
        try (Connection connection = BothDatabases.open(mysql)) {
            createTables(connection);
            populate(connection);

            Map<Integer, InvDiffManager.InventoryHistory> history =
                    InvDiffManager.readHistory(connection, List.of(11), LOW, HIGH, Set.of(38), mysql);
            assertEquals(List.of(190_000L),
                    history.get(11).diffs().stream().map(InvDiffManager.TimedDiff::snowflake).toList());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readHistory_queryCount_scalesWithActorsAndChunksNotRows(boolean mysql) throws Exception {
        try (Connection connection = BothDatabases.open(mysql)) {
            createTables(connection);
            populate(connection);
            AtomicInteger statements = new AtomicInteger();

            InvDiffManager.readHistory(counting(connection, statements), List.of(11, 22, 44), LOW, HIGH, SLOTS, mysql);

            assertEquals(5, statements.get(),
                    "three seed probes plus one anchor batch and one diff batch, not one query per row");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readHistory_moreThanOneChunk_splitsInLists(boolean mysql) throws Exception {
        try (Connection connection = BothDatabases.open(mysql)) {
            createTables(connection);
            AtomicInteger statements = new AtomicInteger();
            Set<Integer> uids = new LinkedHashSet<>();
            for (int uid = 1; uid <= InvDiffManager.HISTORY_UID_CHUNK + 1; uid++) {
                uids.add(uid);
            }

            Map<Integer, InvDiffManager.InventoryHistory> history = InvDiffManager.readHistory(
                    counting(connection, statements), uids, LOW, HIGH, Set.of(36), mysql);

            assertEquals(InvDiffManager.HISTORY_UID_CHUNK + 1, history.size());
            assertEquals(InvDiffManager.HISTORY_UID_CHUNK + 1 + 2, statements.get(),
                    "501 seed probes plus one anchor batch per chunk; no diff batch without an anchor");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readHistory_noUids_returnsEmptyWithoutSql(boolean mysql) throws Exception {
        Map<Integer, InvDiffManager.InventoryHistory> history =
                InvDiffManager.readHistory(null, List.of(), LOW, HIGH, SLOTS, mysql);
        assertTrue(history.isEmpty());
    }

    private static void populate(Connection connection) throws SQLException {
        // Actor 11: seed before start, a later anchor and rows on both sides of the bounds.
        snapshot(connection, 11, 90_000L, new byte[]{1});
        snapshot(connection, 11, 150_000L, new byte[]{2});
        diff(connection, 11, 80_000L, 36, 1, null, null);
        diff(connection, 11, 101_000L, 36, 2, null, null);
        diff(connection, 11, 140_000L, 37, null, 9L, 7);
        diff(connection, 11, 150_001L, 5, 3, null, null);
        diff(connection, 11, 190_000L, 38, 0, null, null);
        diff(connection, 11, 200_000L, 39, 1, null, null);
        diff(connection, 11, 200_001L, 36, 1, null, null);

        // Actor 22: no seed, a later anchor, and diffs immediately before, at and after it.
        diff(connection, 22, 119_999L, 36, 3, null, null);
        snapshot(connection, 22, 120_000L, new byte[]{3});
        diff(connection, 22, 120_000L, 36, 4, null, null);
        diff(connection, 22, 120_001L, 36, 5, null, null);
        snapshot(connection, 22, 200_000L, new byte[]{4});

        // Actor 44: seed exactly at the lower bound.
        snapshot(connection, 44, 100_000L, new byte[]{5});
        diff(connection, 44, 100_000L, 37, 1, null, null);
        diff(connection, 44, 100_001L, 37, 5, null, null);

        // Actor 33: present in the database but not requested.
        snapshot(connection, 33, 90_000L, new byte[]{6});
        diff(connection, 33, 101_000L, 36, 6, null, null);
    }

    private static List<Long> times(InvDiffManager.InventoryHistory history) {
        return history.snapshots().stream().map(InvDiffManager.TimedSnapshot::snowflake).toList();
    }

    private static void createTables(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE " + Table.AUXPROTECT_INVENTORY
                    + " (time BIGINT, uid INT, action_id INT, blobid BIGINT)");
            statement.execute("CREATE TABLE " + Table.AUXPROTECT_INVBLOB
                    + " (blobid BIGINT PRIMARY KEY, ablob BLOB)");
            statement.execute("CREATE TABLE " + Table.AUXPROTECT_INVDIFF
                    + " (time BIGINT, uid INT, slot INT, qty INT, blobid BIGINT, damage INT)");
            statement.execute("CREATE TABLE " + Table.AUXPROTECT_INVDIFFBLOB
                    + " (blobid BIGINT PRIMARY KEY, ablob BLOB)");
        }
    }

    private static void snapshotWithNullPayload(Connection connection, int uid, long time) throws SQLException {
        long blobid = uid * 10_000_000L + time;
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO " + Table.AUXPROTECT_INVBLOB + " (blobid, ablob) VALUES (?,NULL)")) {
            statement.setLong(1, blobid);
            statement.executeUpdate();
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO " + Table.AUXPROTECT_INVENTORY
                        + " (time, uid, action_id, blobid) VALUES (?,?,?,?)")) {
            statement.setLong(1, time);
            statement.setInt(2, uid);
            statement.setInt(3, EntryAction.INVENTORY.id);
            statement.setLong(4, blobid);
            statement.executeUpdate();
        }
    }

    private static void snapshot(Connection connection, int uid, long time, byte[] blob) throws SQLException {
        long blobid = uid * 10_000_000L + time;
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO " + Table.AUXPROTECT_INVBLOB + " (blobid, ablob) VALUES (?,?)")) {
            statement.setLong(1, blobid);
            statement.setBytes(2, blob);
            statement.executeUpdate();
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO " + Table.AUXPROTECT_INVENTORY
                        + " (time, uid, action_id, blobid) VALUES (?,?,?,?)")) {
            statement.setLong(1, time);
            statement.setInt(2, uid);
            statement.setInt(3, EntryAction.INVENTORY.id);
            statement.setLong(4, blobid);
            statement.executeUpdate();
        }
    }

    private static void diff(Connection connection, int uid, long time, int slot, Integer qty,
                             Long blobid, Integer damage) throws SQLException {
        if (blobid != null) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO " + Table.AUXPROTECT_INVDIFFBLOB + " (blobid, ablob) VALUES (?,?)")) {
                statement.setLong(1, blobid);
                statement.setBytes(2, new byte[]{9});
                statement.executeUpdate();
            }
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO " + Table.AUXPROTECT_INVDIFF
                        + " (time, uid, slot, qty, blobid, damage) VALUES (?,?,?,?,?,?)")) {
            statement.setLong(1, time);
            statement.setInt(2, uid);
            statement.setInt(3, slot);
            if (qty == null) statement.setNull(4, java.sql.Types.INTEGER);
            else statement.setInt(4, qty);
            if (blobid == null) statement.setNull(5, java.sql.Types.BIGINT);
            else statement.setLong(5, blobid);
            if (damage == null) statement.setNull(6, java.sql.Types.INTEGER);
            else statement.setInt(6, damage);
            statement.executeUpdate();
        }
    }

    private static Connection counting(Connection delegate, AtomicInteger statements) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("prepareStatement")) {
                        statements.incrementAndGet();
                    }
                    try {
                        return method.invoke(delegate, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }
}
