package dev.heliosares.auxprotect.database.transfer;

import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SQLManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Stages the uids of an import file in a temporary table so the destination decides which are equal.
 *
 * <p>MySQL compares uid values with a case-insensitive collation while SQLite compares exactly, so a
 * file may hold values the destination treats as one. The staging table gets the same default
 * collation and unique key as the real table. Staging happens before anything is dropped, so a uid
 * the destination rejects fails the import with the destination untouched. The temporary table
 * exists only on the connection that created it.
 */
public final class UidImport {
    private static final int MAX_MERGE_LINES = 20;

    private final String stagingTable;
    private final Map<Integer, Integer> merges;

    private UidImport(String stagingTable, Map<Integer, Integer> merges) {
        this.stagingTable = stagingTable;
        this.merges = Collections.unmodifiableMap(merges);
    }

    /**
     * Reads the source uids into a staging table on dst and records which ids merge into which.
     */
    static UidImport stage(Connection src, Connection dst, String dstPrefix, TableCopier.ProgressListener listener)
            throws SQLException {
        if (!TableCopier.listTables(src, "").contains("auxprotect_uids")) {
            return new UidImport(null, new LinkedHashMap<>());
        }
        if (listener == null) {
            listener = TableCopier.ProgressListener.NONE;
        }
        String staging = TransferNames.normalizePrefix(dstPrefix) + "auxprotect_uidimport_aptemp";
        Map<Integer, Integer> merges = new LinkedHashMap<>();
        Map<Integer, String> values = new HashMap<>();
        boolean autoCommit = dst.getAutoCommit();
        try {
            dst.setAutoCommit(false);
            try (Statement statement = dst.createStatement()) {
                statement.execute(dropStatement(dst, staging));
                statement.execute("CREATE TEMPORARY TABLE " + staging + " (value VARCHAR("
                        + SQLManager.UID_VARCHAR_LENGTH + ") UNIQUE, id INTEGER PRIMARY KEY)");
            }
            try (Statement select = src.createStatement();
                 ResultSet rs = select.executeQuery("SELECT id, value FROM auxprotect_uids ORDER BY id ASC");
                 PreparedStatement insert = dst.prepareStatement("INSERT INTO " + staging + " (value, id) VALUES (?, ?)");
                 PreparedStatement find = dst.prepareStatement("SELECT id, value FROM " + staging + " WHERE value=?")) {
                while (rs.next()) {
                    int id = rs.getInt(1);
                    String value = rs.getString(2);
                    insert.setString(1, value);
                    insert.setInt(2, id);
                    try {
                        insert.executeUpdate();
                    } catch (SQLException e) {
                        String state = e.getSQLState();
                        if (state == null || !state.startsWith("23")) {
                            throw e;
                        }
                        find.setString(1, value);
                        try (ResultSet found = find.executeQuery()) {
                            if (!found.next()) {
                                throw e;
                            }
                            int survivor = found.getInt(1);
                            merges.put(id, survivor);
                            values.put(id, value);
                            values.put(survivor, found.getString(2));
                        }
                    }
                }
            }
            if (!merges.isEmpty()) {
                applyUsernameSpelling(src, dst, staging, merges, values, listener);
            }
            dst.commit();
        } catch (SQLException | RuntimeException e) {
            try {
                dst.rollback();
            } catch (SQLException ignored) {
                // The original failure is the one worth reporting.
            }
            new UidImport(staging, merges).dropStaging(dst);
            throw e;
        } finally {
            dst.setAutoCommit(autoCommit);
        }
        return new UidImport(staging, merges);
    }

    /**
     * Gives each survivor the spelling its newest username-history row targets, then logs the merges.
     */
    private static void applyUsernameSpelling(Connection src, Connection dst, String staging,
                                              Map<Integer, Integer> merges, Map<Integer, String> values,
                                              TableCopier.ProgressListener listener) throws SQLException {
        Map<Integer, Long> newest = new HashMap<>();
        if (TableCopier.listTables(src, "").contains("auxprotect_longterm")) {
            try (PreparedStatement select = src.prepareStatement(
                    "SELECT target_id, MAX(time) FROM auxprotect_longterm WHERE action_id=? GROUP BY target_id")) {
                select.setInt(1, EntryAction.USERNAME.id);
                try (ResultSet rs = select.executeQuery()) {
                    while (rs.next()) {
                        int target = rs.getInt(1);
                        if (values.containsKey(target)) {
                            newest.put(target, rs.getLong(2));
                        }
                    }
                }
            }
        }
        Map<Integer, List<Integer>> groups = new TreeMap<>();
        for (Map.Entry<Integer, Integer> entry : merges.entrySet()) {
            groups.computeIfAbsent(entry.getValue(), k -> new ArrayList<>()).add(entry.getKey());
        }
        Map<Integer, String> kept = new HashMap<>();
        try (PreparedStatement update = dst.prepareStatement("UPDATE " + staging + " SET value=? WHERE id=?")) {
            for (Map.Entry<Integer, List<Integer>> group : groups.entrySet()) {
                int survivor = group.getKey();
                List<Integer> members = new ArrayList<>(group.getValue());
                members.add(survivor);
                Collections.sort(members);
                int picked = survivor;
                long best = Long.MIN_VALUE;
                for (int member : members) {
                    Long time = newest.get(member);
                    if (time != null && time > best) {
                        best = time;
                        picked = member;
                    }
                }
                String value = values.get(picked);
                if (picked != survivor) {
                    update.setString(1, value);
                    update.setInt(2, survivor);
                    update.executeUpdate();
                }
                kept.put(survivor, value);
            }
        }
        int logged = 0;
        for (Map.Entry<Integer, Integer> entry : new TreeMap<>(merges).entrySet()) {
            if (logged >= MAX_MERGE_LINES) {
                break;
            }
            listener.info("Merged uid " + entry.getKey() + " '" + values.get(entry.getKey()) + "' into uid "
                    + entry.getValue() + ", kept as '" + kept.get(entry.getValue())
                    + "' (MySQL treats them as the same).");
            logged++;
        }
        if (merges.size() > MAX_MERGE_LINES) {
            listener.info("... and " + (merges.size() - MAX_MERGE_LINES) + " more merged uids not listed.");
        }
    }

    boolean hasStaging() {
        return stagingTable != null;
    }

    /**
     * SQLite (used by tests as a stand-in destination) has no DROP TEMPORARY TABLE.
     */
    private static String dropStatement(Connection dst, String table) throws SQLException {
        String product = dst.getMetaData().getDatabaseProductName();
        boolean sqlite = product != null && product.toLowerCase(java.util.Locale.ROOT).contains("sqlite");
        return (sqlite ? "DROP TABLE IF EXISTS " : "DROP TEMPORARY TABLE IF EXISTS ") + table;
    }

    /**
     * Source id to surviving id for every uid merged into another.
     */
    Map<Integer, Integer> merges() {
        return merges;
    }

    /**
     * The number of uids merged into another.
     */
    int mergedCount() {
        return merges.size();
    }

    /**
     * Copies the staged uids into the real uids table and drops the staging table.
     */
    long copyInto(Connection dst, String uidsTable) throws SQLException {
        if (stagingTable == null) {
            return 0;
        }
        long inserted;
        try (Statement statement = dst.createStatement()) {
            inserted = statement.executeUpdate("INSERT INTO " + uidsTable + " (value, id) SELECT value, id FROM "
                    + stagingTable);
            statement.execute(dropStatement(dst, stagingTable));
        }
        if (!dst.getAutoCommit()) {
            dst.commit();
        }
        return inserted;
    }

    /**
     * Drops the staging table, ignoring failures.
     */
    void dropStaging(Connection dst) {
        if (stagingTable == null) {
            return;
        }
        try (Statement statement = dst.createStatement()) {
            statement.execute(dropStatement(dst, stagingTable));
        } catch (SQLException ignored) {
            // Best effort cleanup.
        }
    }
}
