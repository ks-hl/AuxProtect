package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.utils.InvSerialization;
import dev.heliosares.auxprotect.utils.InvSerialization.PlayerInventoryRecord;
import dev.kshl.kshlib.exceptions.BusyException;
import dev.kshl.kshlib.function.ConnectionFunction;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.sql.Blob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;

public class InvDiffManager extends BlobManager {
    private record Snapshot(long time, byte[] blob) {
    }

    /**
     * Latest full inventory at or before a time; one string label so both drivers read it alike.
     */
    static final String SNAPSHOT_AT_QUERY = """
            SELECT i.time, b.ablob AS ablob
            FROM %s i
            JOIN %s b ON i.blobid = b.blobid
            WHERE i.uid = ?
              AND i.action_id = ?
              AND i.time <= ?
            ORDER BY i.time DESC
            LIMIT 1
            """;
    /**
     * Diff rows for one actor and time range; LEFT JOIN keeps qty-only and cleared rows.
     */
    static final String DIFF_ROWS_QUERY = """
            SELECT inv.slot, inv.qty, inv.damage, invblob.ablob
            FROM %s AS inv
            LEFT JOIN %s AS invblob ON inv.blobid=invblob.blobid
            WHERE inv.uid=?
             AND inv.time BETWEEN ? AND ?
            ORDER BY inv.time DESC""";

    /**
     * Latest usable full snapshot at or before a raw time, for one actor.
     */
    static final String SEED_SNAPSHOT_QUERY = """
            SELECT i.time, b.ablob AS ablob
            FROM %s i
            JOIN %s b ON i.blobid = b.blobid
            WHERE i.uid = ?
              AND i.action_id = ?
              AND i.time <= ?
              AND i.blobid IS NOT NULL
              AND b.ablob IS NOT NULL
            ORDER BY i.time DESC
            LIMIT 1
            """;
    /**
     * Further full snapshots inside (low, high] for a batch of actors.
     */
    static final String LATER_SNAPSHOTS_QUERY = """
            SELECT i.uid, i.time, b.ablob AS ablob
            FROM %s i
            JOIN %s b ON i.blobid = b.blobid
            WHERE i.uid IN (%s)
              AND i.action_id = ?
              AND i.time > ?
              AND i.time <= ?
              AND i.blobid IS NOT NULL
              AND b.ablob IS NOT NULL
            ORDER BY i.time ASC""";
    /**
     * Requested-slot diff rows for a batch of actors, oldest first.
     */
    static final String HISTORY_DIFFS_QUERY = """
            SELECT inv.uid, inv.time, inv.slot, inv.qty, inv.damage, invblob.ablob AS ablob
            FROM %s AS inv
            LEFT JOIN %s AS invblob ON inv.blobid=invblob.blobid
            WHERE inv.uid IN (%s)
             AND inv.time > ?
             AND inv.time <= ?
             AND inv.slot IN (%s)
            ORDER BY inv.time ASC""";
    /**
     * Largest batch of actor uids bound into one IN list.
     */
    static final int HISTORY_UID_CHUNK = 500;

    protected final ConcurrentLinkedDeque<QueuedDiff> queue = new ConcurrentLinkedDeque<>();
    private final SQLManager sql;
    private final IAuxProtect plugin;

    public InvDiffManager(SQLManager sql, IAuxProtect plugin) {
        super(Table.AUXPROTECT_INVDIFFBLOB, sql, plugin);
        this.sql = sql;
        this.plugin = plugin;
    }

    /**
     * Reads bounded, detached inventory history for playback: the latest usable full snapshot at
     * or before {@code low} per actor, further full snapshots in {@code (low, high]}, and diff rows
     * for the requested slots. Diffs are only returned after an anchor (the seed, or the first
     * later full snapshot), so no state is inferred before a full snapshot exists.
     *
     * @param uids  actor uids, deduplicated; batches larger than {@value #HISTORY_UID_CHUNK} are
     *              split so the IN lists stay bounded
     * @param low   inclusive lower raw snowflake of the playback window
     * @param high  inclusive upper raw snowflake of the playback window
     * @param slots inventory slot indices whose diffs are needed
     */
    public Map<Integer, InventoryHistory> getInventoryHistory(Collection<Integer> uids, long low, long high,
                                                              Set<Integer> slots)
            throws SQLException, BusyException {
        ConnectionFunction<Map<Integer, InventoryHistory>> reader =
                connection -> readHistory(connection, uids, low, high, slots, sql.isMySQL());
        return sql.execute(reader, 10000L);
    }

    /**
     * JDBC-free-callable core of {@link #getInventoryHistory}; the connection is owned by the caller.
     */
    static Map<Integer, InventoryHistory> readHistory(Connection connection, Collection<Integer> requestedUids,
                                                      long low, long high, Set<Integer> slots, boolean mySql)
            throws SQLException {
        List<Integer> uids = requestedUids == null ? List.of() : requestedUids.stream()
                .filter(Objects::nonNull)
                .filter(uid -> uid > 0)
                .distinct()
                .sorted()
                .toList();
        List<Integer> slotList = slots == null ? List.of() : slots.stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();

        Map<Integer, List<TimedSnapshot>> snapshots = new LinkedHashMap<>();
        Map<Integer, List<TimedDiff>> diffs = new LinkedHashMap<>();
        for (Integer uid : uids) {
            snapshots.put(uid, new ArrayList<>());
            diffs.put(uid, new ArrayList<>());
        }

        if (!uids.isEmpty() && low <= high) {
            for (int start = 0; start < uids.size(); start += HISTORY_UID_CHUNK) {
                List<Integer> chunk = uids.subList(start, Math.min(start + HISTORY_UID_CHUNK, uids.size()));
                readHistoryChunk(connection, chunk, low, high, slotList, mySql, snapshots, diffs);
            }
        }

        Map<Integer, InventoryHistory> out = new LinkedHashMap<>();
        for (Integer uid : uids) {
            out.put(uid, new InventoryHistory(snapshots.get(uid), diffs.get(uid)));
        }
        return out;
    }

    private static void readHistoryChunk(Connection connection, List<Integer> uids, long low, long high,
                                         List<Integer> slots, boolean mySql,
                                         Map<Integer, List<TimedSnapshot>> snapshots,
                                         Map<Integer, List<TimedDiff>> diffs) throws SQLException {
        Map<Integer, Long> seeds = new HashMap<>();
        String seedQuery = String.format(SEED_SNAPSHOT_QUERY,
                Table.AUXPROTECT_INVENTORY, Table.AUXPROTECT_INVBLOB);
        for (Integer uid : uids) {
            try (PreparedStatement statement = connection.prepareStatement(seedQuery)) {
                statement.setInt(1, uid);
                statement.setInt(2, EntryAction.INVENTORY.id);
                statement.setLong(3, low);
                try (ResultSet rs = statement.executeQuery()) {
                    if (rs.next()) {
                        long time = rs.getLong("time");
                        byte[] blob = readBlob(rs, "ablob", mySql);
                        if (blob != null) {
                            seeds.put(uid, time);
                            snapshots.get(uid).add(new TimedSnapshot(time, blob));
                        }
                    }
                }
            }
        }

        String placeholders = placeholders(uids.size());
        String laterQuery = String.format(LATER_SNAPSHOTS_QUERY,
                Table.AUXPROTECT_INVENTORY, Table.AUXPROTECT_INVBLOB, placeholders);
        try (PreparedStatement statement = connection.prepareStatement(laterQuery)) {
            int index = 1;
            for (Integer uid : uids) {
                statement.setInt(index++, uid);
            }
            statement.setInt(index++, EntryAction.INVENTORY.id);
            statement.setLong(index++, low);
            statement.setLong(index, high);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    int uid = rs.getInt("uid");
                    long time = rs.getLong("time");
                    byte[] blob = readBlob(rs, "ablob", mySql);
                    if (blob == null) continue;
                    List<TimedSnapshot> uidSnapshots = snapshots.get(uid);
                    if (uidSnapshots != null) {
                        uidSnapshots.add(new TimedSnapshot(time, blob));
                    }
                }
            }
        }

        if (slots.isEmpty()) {
            return;
        }

        // Scan from the oldest anchor in this chunk, then discard rows before each actor's own
        // anchor. This keeps one diff statement per chunk instead of one per change or actor.
        long scanFrom = Long.MAX_VALUE;
        Map<Integer, Long> diffCutoffs = new HashMap<>();
        for (Integer uid : uids) {
            Long seed = seeds.get(uid);
            long cutoff;
            if (seed != null) {
                // A seeded actor's diff at the seed's own raw key is already represented by the
                // seed snapshot and must not be replayed.
                cutoff = seed;
            } else {
                List<TimedSnapshot> uidSnapshots = snapshots.get(uid);
                if (uidSnapshots.isEmpty()) {
                    continue; // no anchor at all: diffs cannot be interpreted
                }
                // A later full anchor is applied before a diff at the same raw key, so such a
                // diff is after the anchor, not part of it.
                cutoff = uidSnapshots.get(0).snowflake() - 1;
            }
            diffCutoffs.put(uid, cutoff);
            scanFrom = Math.min(scanFrom, cutoff);
        }
        if (diffCutoffs.isEmpty()) {
            return;
        }

        String diffQuery = String.format(HISTORY_DIFFS_QUERY,
                Table.AUXPROTECT_INVDIFF, Table.AUXPROTECT_INVDIFFBLOB, placeholders, placeholders(slots.size()));
        try (PreparedStatement statement = connection.prepareStatement(diffQuery)) {
            int index = 1;
            for (Integer uid : uids) {
                statement.setInt(index++, uid);
            }
            statement.setLong(index++, scanFrom);
            statement.setLong(index++, high);
            for (Integer slot : slots) {
                statement.setInt(index++, slot);
            }
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    int uid = rs.getInt("uid");
                    Long cutoff = diffCutoffs.get(uid);
                    if (cutoff == null) continue;
                    long time = rs.getLong("time");
                    if (time <= cutoff) continue;
                    diffs.get(uid).add(new TimedDiff(time, rs.getInt("slot"),
                            nullableInt(rs, "qty"), nullableInt(rs, "damage"),
                            readBlob(rs, "ablob", mySql)));
                }
            }
        }
    }

    private static Integer nullableInt(ResultSet rs, String label) throws SQLException {
        int value = rs.getInt(label);
        return rs.wasNull() ? null : value;
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    /**
     * The latest usable full snapshot time and blob, at or before {@code low}.
     */
    public record TimedSnapshot(long snowflake, byte[] blob) {
    }

    /**
     * A diff row at its original raw snowflake, for one requested inventory slot.
     */
    public record TimedDiff(long snowflake, int slot, Integer qty, Integer damage, byte[] blob) {
    }

    /**
     * Full anchors and diffs in raw snowflake order, detached from JDBC.
     */
    public record InventoryHistory(List<TimedSnapshot> snapshots, List<TimedDiff> diffs) {
        public InventoryHistory {
            snapshots = List.copyOf(snapshots);
            diffs = List.copyOf(diffs);
        }
    }

    /**
     * Rebuilds an inventory from a list with Paper's three extra slots, as the recover menu has them.
     */
    public static PlayerInventoryRecord listToPlayerInv(List<ItemStack> contents, int exp) {
        return listToPlayerInv(contents, exp, 3);
    }

    /**
     * Reverses {@link #playerInvToList}; plain Spigot has one extra slot where Paper has three.
     */
    public static PlayerInventoryRecord listToPlayerInv(List<ItemStack> contents, int exp, int extraSlots) {
        ItemStack[] storage = new ItemStack[36];
        ItemStack[] armor = new ItemStack[4];
        ItemStack[] extra = new ItemStack[extraSlots];
        ItemStack[] ender = new ItemStack[27];
        int storageEnd = storage.length; // 36
        int armorEnd = storageEnd + armor.length; // 40
        int extraEnd = armorEnd + extra.length; // 43 on Paper
        int enderEnd = extraEnd + ender.length; // 70 on Paper
        for (int i = 0; i < contents.size(); i++) {
            ItemStack item = contents.get(i);
            if (i < 27) {
                storage[i + 9] = item; // hotbar
            } else if (i < storageEnd) {
                storage[i - 27] = item; // main inv
            } else if (i < armorEnd) {
                armor[armor.length - (i - storageEnd) - 1] = item;
            } else if (i < extraEnd) {
                extra[i - armorEnd] = item;
            } else if (i < enderEnd) {
                ender[i - extraEnd] = item;
            } else break;
        }
        return new PlayerInventoryRecord(storage, armor, extra, ender, exp);
    }

    public static List<ItemStack> playerInvToList(PlayerInventoryRecord inv, boolean addender) {
        if (inv == null) {
            return null;
        }
        List<ItemStack> output = new ArrayList<>();
        output.addAll(Arrays.asList(inv.storage()).subList(9, inv.storage().length));
        output.addAll(Arrays.asList(inv.storage()).subList(0, 9));
        for (int i = inv.armor().length - 1; i >= 0; i--) {
            output.add(inv.armor()[i]);
        }
        Collections.addAll(output, inv.extra());
        if (addender) {
            Collections.addAll(output, inv.ender());
        }
        return output;
    }

    public void logInvDiff(UUID uuid, int slot, int qty, ItemStack item) {
        queue.add(new QueuedDiff(new InvDiffRecord(Snowflake.getNextSnowflake(), uuid, slot, qty, item)));
    }

    /**
     * Writes the queued differences; rows that could not be stored go back to the front.
     *
     * @return false when the connection was lost
     */
    protected boolean put(Connection connection) {
        Map<UUID, Integer> uids = new HashMap<>();
        QueueWriter<QueuedDiff> writer = new QueueWriter<>(queue, sql) {
            @Override
            void write(Connection connection, List<QueuedDiff> diffs) throws SQLException, BusyException {
                insert(connection, diffs, uids, this::executing);
            }

            @Override
            State state(QueuedDiff diff) {
                return diff.state;
            }

            @Override
            String describe(QueuedDiff diff) {
                return "inventory difference entry to " + Table.AUXPROTECT_INVDIFF;
            }
        };
        while (true) {
            QueueWriter.Result result = writer.writeBatch(connection);
            if (result.stop() != null) return result.stop() != QueueWriter.Failure.CONNECTION;
            if (result.taken() == 0) return true;
        }
    }

    private void insert(Connection connection, List<QueuedDiff> diffs, Map<UUID, Integer> uids, Runnable executing)
            throws SQLException, BusyException {
        List<Object> values = new ArrayList<>();
        for (QueuedDiff queued : diffs) {
            queued.encode();
            InvDiffRecord diff = queued.record;
            long blobid = getBlobId(connection, queued.blob, diff.snowflake());
            // A known player's uid is resolved once per flush; an unknown one is retried on
            // every row, as before, and still inserts the row with uid -1.
            Integer uid = uids.get(diff.uuid());
            if (uid == null) {
                uid = sql.getUserManager().getUID("$" + diff.uuid(), false);
                if (uid > 0) {
                    uids.put(diff.uuid(), uid);
                }
            }
            Collections.addAll(values, diff.snowflake(), uid, diff.slot(), diff.qty() >= 0 ? diff.qty() : null,
                    blobid >= 0 ? blobid : null, queued.damage);
        }
        String stmt = "INSERT INTO " + Table.AUXPROTECT_INVDIFF + " (time, uid, slot, qty, blobid, damage) VALUES "
                + String.join(",", Collections.nCopies(diffs.size(), "(?,?,?,?,?,?)"));
        executing.run();
        sql.execute(connection, stmt, values.toArray());
    }

    public DiffInventoryRecord getContentsAt(int uid, final long time) throws SQLException, BusyException, IOException, ClassNotFoundException {
        Snapshot base = sql.applyResultSet(String.format(SNAPSHOT_AT_QUERY,
                Table.AUXPROTECT_INVENTORY, Table.AUXPROTECT_INVBLOB), rs -> {
            if (!rs.next()) {
                plugin.debug("Did not find base inventory");
                return null;
            }
            return new Snapshot(rs.getLong(1), readBlob(rs, "ablob", sql.isMySQL()));
        }).readOnly().args(uid, EntryAction.INVENTORY.id, time * Snowflake.COUNTER_FACTOR).executeQuery(3000L);

        if (base == null || base.blob() == null) {
            plugin.debug("Did not find inventory from blob");
            return null;
        }
        PlayerInventoryRecord inv = InvSerialization.toPlayerInventory(base.blob());

        List<ItemStack> output = playerInvToList(inv, true);

        AtomicInteger numberOfDifferences = new AtomicInteger();
        List<InvDiffReconstruction.DiffRow> rows = new ArrayList<>();

        sql.acceptResultSet(String.format(DIFF_ROWS_QUERY, Table.AUXPROTECT_INVDIFF, Table.AUXPROTECT_INVDIFFBLOB), rs -> {
            while (rs.next()) {
                numberOfDifferences.incrementAndGet();
                rows.add(readDiffRow(rs, sql.isMySQL()));
            }
        }).readOnly().args(uid, base.time(), time * Snowflake.COUNTER_FACTOR).executeQuery(3000L);

        Map<Integer, InvDiffReconstruction.SlotState> states = InvDiffReconstruction.reconstruct(rows);

        for (int i = 0; i < output.size(); i++) {
            InvDiffReconstruction.SlotState state = states.get(i);
            if (state == null) continue; // No change, don't touch the slot

            if (state.emptied()) { // There was change and it ended with nothing in the slot
                output.set(i, null);
                continue;
            }

            ItemStack item = output.get(i);
            int baseAmount = item == null ? 1 : item.getAmount();
            if (state.blob() != null) {
                item = InvSerialization.toItemStack(state.blob());
            }
            if (item != null) {
                item.setAmount(InvDiffReconstruction.resolveAmount(state, baseAmount));
                plugin.debug("setting slot " + i + " to " + item.getAmount());
                if (state.damage() != null && item.getItemMeta() instanceof Damageable meta) {
                    meta.setDamage(state.damage());
                    item.setItemMeta(meta);
                }
            }
            output.set(i, item);
        }
        return new DiffInventoryRecord(base.time() / Snowflake.COUNTER_FACTOR, numberOfDifferences.get(), listToPlayerInv(output, inv.exp(), inv.extra().length));
    }

    /**
     * Reads one diff row with the nullable contract of both drivers: SQLite reports SQL NULL as
     * null bytes, while MySQL returns a null {@link Blob} for a nullable BLOB column.
     */
    static InvDiffReconstruction.DiffRow readDiffRow(ResultSet rs, boolean mySql) throws SQLException {
        int slot = rs.getInt("slot");
        int qty = rs.getInt("qty");
        Integer quantity = rs.wasNull() ? null : qty;
        int damage = rs.getInt("damage");
        Integer damageValue = rs.wasNull() ? null : damage;
        return new InvDiffReconstruction.DiffRow(slot, quantity, damageValue, readBlob(rs, "ablob", mySql));
    }

    /**
     * Reads a BLOB by label once, keeping SQL NULL distinct from empty bytes.
     */
    static byte[] readBlob(ResultSet rs, String label, boolean mySql) throws SQLException {
        if (!mySql) {
            return rs.getBytes(label);
        }
        Blob blob = rs.getBlob(label);
        if (blob == null) {
            // MySQL returns a null Blob for a nullable BLOB column; that is SQL NULL, not empty bytes.
            return null;
        }
        try (InputStream stream = blob.getBinaryStream()) {
            return stream.readAllBytes();
        } catch (IOException e) {
            throw new SQLException("Failed to read " + label + " blob", e);
        }
    }

    /**
     * A difference waiting to be written, with its item encoded once so a retry writes the same row.
     */
    static final class QueuedDiff {
        private final InvDiffRecord record;
        private final QueueWriter.State state = new QueueWriter.State();
        private boolean encoded;
        private byte[] blob;
        private Integer damage;

        QueuedDiff(InvDiffRecord record) {
            this.record = record;
        }

        private void encode() {
            if (encoded) return;
            ItemStack item = record.item();
            if (record.qty() != 0 && item != null) {
                if (damage == null && item.getItemMeta() instanceof Damageable meta) {
                    damage = meta.getDamage();
                    meta.setDamage(0);
                    item.setItemMeta(meta);
                }
                try {
                    blob = InvSerialization.toByteArraySingle(item);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            encoded = true;
        }
    }

    public record InvDiffRecord(long snowflake, UUID uuid, int slot, int qty, ItemStack item) {
    }

    public record DiffInventoryRecord(long basetime, int numdiff, PlayerInventoryRecord inventory) {
    }
}
