package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.utils.BidiMapCache;
import dev.kshl.kshlib.exceptions.BusyException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public class SQLUserManager {
    private final IAuxProtect plugin;
    private final SQLManager sql;
    private final BidiMapCache<Integer, String> usernames = new BidiMapCache<>(300000L, 300000L, true);

    public SQLUserManager(IAuxProtect plugin, SQLManager sql) {
        this.plugin = plugin;
        this.sql = sql;
    }

    public void updateUsernameAndIP(UUID uuid, String name, String ip) throws SQLException, BusyException {
        Objects.requireNonNull(uuid, "UUID cannot be null");
        Objects.requireNonNull(name, "Username cannot be null");
        Objects.requireNonNull(ip, "IP cannot be null");

        final int uid = this.getUID("$" + uuid, true);
        if (uid <= 0) {
            return;
        }
        usernames.put(uid, name);
        sql.executeTransaction(connection -> {
            if (EntryAction.IP.isEnabled()) {
                int ipID = getUID(connection, ip, true);
                // Record the address only when this player has none for it yet. The query is scoped to
                // the player: another player's row must not suppress this one's.
                if (!sql.query(connection, "SELECT 1 FROM " + Table.AUXPROTECT_LONGTERM
                        + " WHERE target_id=? AND uid=? AND action_id=?", ResultSet::next, ipID, uid, EntryAction.IP.id)) {
                    plugin.add(new DbEntry("$" + uuid, EntryAction.IP, false, ip, ""));
                }
            }
            String stmt = String.format("""
                    SELECT value
                    FROM %s
                    LEFT JOIN %s AS u
                        ON u.id=target_id
                    WHERE
                        uid=?
                        AND action_id=?
                    ORDER BY time DESC
                    LIMIT 1
                    """, Table.AUXPROTECT_LONGTERM, Table.AUXPROTECT_UIDS);
            // A player with no username row at all still has to have the name recorded, so an
            // absent row means "insert".
            if (sql.query(connection, stmt, rs -> !rs.next() || !name.equalsIgnoreCase(rs.getString(1)), uid, EntryAction.USERNAME.id)) {
                plugin.add(new DbEntry("$" + uuid, EntryAction.USERNAME, false, name, ""));
            }
        }, 300000L);
    }

    public String getUsernameFromUID(int uid) throws SQLException, BusyException {
        return sql.execute(connection -> {
            return getUsernameFromUID(connection, uid);
        }, 3000L);
    }

    public String getUsernameFromUID(Connection connection, int uid) throws SQLException {
        if (uid < 0) {
            return null;
        }
        if (uid == 0) {
            return "";
        }
        if (usernames.containsKey(uid)) {
            return usernames.get(uid);
        }

        return sql.query(connection, String.format("""
                SELECT value FROM %s
                LEFT JOIN %s AS u ON u.id=target_id
                WHERE
                    action_id=?
                    AND uid=?
                ORDER BY time DESC
                LIMIT 1
                """, Table.AUXPROTECT_LONGTERM, Table.AUXPROTECT_UIDS), rs -> {
            if (!rs.next()) return null;

            String username = rs.getString(1);
            plugin.debug("Resolved UID " + uid + " to " + username, 2);
            if (username != null) {
                usernames.put(uid, username);
            }
            return username;
        }, EntryAction.USERNAME.id, uid);
    }

    public long getJoinTime(int uid) throws SQLException, BusyException {
        return sql.query("SELECT MIN(time) FROM " + Table.AUXPROTECT_LONGTERM + " WHERE uid=?", rs -> {
            if (!rs.next()) return 0L;
            return rs.getLong(1);
        }, 3000L, uid) / Snowflake.COUNTER_FACTOR;
    }

    /**
     * Resolves the earliest logged time for many uids at once, in grouped queries of bounded size.
     *
     * @return uid to join time in milliseconds, the same unit as {@link #getJoinTime(int)}; a uid
     * with no rows is absent
     */
    public Map<Integer, Long> getJoinTimes(Collection<Integer> uids) throws SQLException, BusyException {
        Map<Integer, Long> out = new HashMap<>();
        if (uids == null || uids.isEmpty()) return out;
        List<Integer> all = new ArrayList<>(uids);
        for (int start = 0; start < all.size(); start += 500) {
            List<Integer> chunk = all.subList(start, Math.min(start + 500, all.size()));
            String placeholders = String.join(",", Collections.nCopies(chunk.size(), "?"));
            String query = "SELECT uid, MIN(time) FROM " + Table.AUXPROTECT_LONGTERM
                    + " WHERE uid IN (" + placeholders + ") GROUP BY uid";
            sql.query(query, rs -> {
                while (rs.next()) {
                    out.put(rs.getInt(1), rs.getLong(2) / Snowflake.COUNTER_FACTOR);
                }
                return null;
            }, 3000L, chunk.toArray());
        }
        return out;
    }

    public int getUID(String value, boolean insert) throws SQLException, BusyException {
        if (value == null || value.equalsIgnoreCase("#null")) return -1;
        if (value.isBlank()) return 0;
        return sql.getUidManager().getIDOpt(value, insert).orElse(-1);
    }

    public int getUID(Connection connection, String value, boolean insert) throws SQLException {
        if (value == null || value.equalsIgnoreCase("#null")) return -1;
        if (value.isBlank()) return 0;
        return sql.getUidManager().getIDOpt(connection, value, insert).orElse(-1);
    }

    public int getUIDFromUsernameID(int nameID) throws SQLException, BusyException {
        if (nameID <= 0) return -1;
        return sql.query("SELECT uid FROM " + Table.AUXPROTECT_LONGTERM + " WHERE target_id=? AND action_id=? ORDER BY time DESC LIMIT 1", rs -> {
            if (!rs.next()) return -1;
            return rs.getInt("uid");
        }, 3000L, nameID, EntryAction.USERNAME.id);
    }

    /**
     * Resolves a username, a bare uuid string, or a "$uuid" string to a player uid.
     *
     * @param name the username or uuid to resolve
     * @return the player uid, or -1 when the name does not resolve to a player
     */
    public int getUIDFromUsername(String name) throws SQLException, BusyException {
        if (name == null || name.isBlank()) return -1;
        if (name.startsWith("$")) return getUID(name, false);
        try {
            return getUID("$" + UUID.fromString(name), false);
        } catch (IllegalArgumentException ignored) {
            // Not a uuid, fall through to the username lookup.
        }
        int nameID = getUID(name, false);
        if (nameID <= 0) {
            // Nothing matches exactly: retry ignoring capitals (lookups only).
            return sql.query("SELECT l.uid FROM " + Table.AUXPROTECT_LONGTERM + " l JOIN "
                    + sql.getUidManager().getTableName() + " n ON n.id = l.target_id"
                    + " WHERE lower(n.value)=lower(?) AND l.action_id=? ORDER BY l.time DESC LIMIT 1", rs -> {
                if (!rs.next()) return -1;
                return rs.getInt("uid");
            }, 3000L, name, EntryAction.USERNAME.id);
        }
        return getUIDFromUsernameID(nameID);
    }

    /**
     * Finds every uid-table id whose value equals the given one ignoring capitals.
     *
     * @param value the name to match; empty result for null, blank, or values starting with $ or #
     */
    public List<Integer> getUIDsIgnoringCase(String value) throws SQLException, BusyException {
        if (value == null || value.isBlank() || value.startsWith("$") || value.startsWith("#")) return List.of();
        return sql.query("SELECT id FROM " + sql.getUidManager().getTableName() + " WHERE lower(value)=lower(?)", rs -> {
            List<Integer> ids = new ArrayList<>();
            while (rs.next()) ids.add(rs.getInt("id"));
            return ids;
        }, 3000L, value);
    }

    public String getUUIDFromUID(int uid) throws SQLException, BusyException {
        if (uid < 0) {
            return "#null";
        }
        if (uid == 0) {
            return "";
        }
        return sql.getUidManager().getValueOpt(uid).orElse(null);
    }

    public Collection<String> getCachedUsernames() {
        return Collections.unmodifiableCollection(usernames.values());
    }

    /**
     * The version of the update notice the player dismissed; a newer version is announced again.
     */
    public static final String SETTING_UPDATE_DISMISSED = "update.dismissed";

    private static void checkSetting(int uid, String name) {
        if (uid <= 0) {
            throw new IllegalArgumentException("uid must be greater than 0: " + uid);
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("setting name must not be blank");
        }
        if (name.length() > 64) {
            throw new IllegalArgumentException("setting name is longer than 64 characters: " + name.length());
        }
    }

    /**
     * Reads one of the player's settings; returns null when it is not set.
     */
    public String getSetting(int uid, String name) throws SQLException, BusyException {
        checkSetting(uid, name);
        return sql.query("SELECT value FROM " + Table.AUXPROTECT_USERDATA_SETTINGS + " WHERE uid=? AND name=?",
                rs -> rs.next() ? rs.getString(1) : null, 3000L, uid, name);
    }

    /**
     * Stores one of the player's settings, replacing any earlier value; a null value deletes it.
     */
    public void setSetting(int uid, String name, String value) throws SQLException, BusyException {
        checkSetting(uid, name);
        if (value != null && value.length() > 255) {
            throw new IllegalArgumentException("setting value is longer than 255 characters: " + value.length());
        }
        sql.executeTransaction(connection -> {
            if (value == null) {
                sql.execute(connection, "DELETE FROM " + Table.AUXPROTECT_USERDATA_SETTINGS + " WHERE uid=? AND name=?", uid, name);
                return;
            }
            sql.execute(connection, "INSERT INTO " + Table.AUXPROTECT_USERDATA_SETTINGS + " (uid, name, value) VALUES (?,?,?) "
                    + sql.onConflictUpdate(List.of("uid", "name"), "value"), uid, name, value);
        }, 30000L);
    }

    public byte[] getPendingInventory(int uid) throws SQLException, BusyException {
        if (uid <= 0) {
            return null;
        }
        return sql.query("SELECT pending FROM " + Table.AUXPROTECT_USERDATA_PENDINV + " WHERE uid=?", rs -> {
            if (!rs.next()) return null;
            return sql.getBlob(rs, "pending");
        }, 3000L, uid);
    }

    public void setPendingInventory(int uid, byte[] blob) throws SQLException, BusyException {
        if (uid <= 0) {
            throw new IllegalArgumentException();
        }
        long time = System.currentTimeMillis();

        sql.executeTransaction(connection -> {
            if (blob == null) {
                sql.execute(connection, "DELETE FROM " + Table.AUXPROTECT_USERDATA_PENDINV + " WHERE uid=?", uid);
            } else {
                sql.execute(connection, "INSERT INTO " + Table.AUXPROTECT_USERDATA_PENDINV + " (time, uid, pending) VALUES (?,?,?) "
                        + sql.onConflictUpdate(List.of("uid"), "time", "pending"), time, uid, blob);
            }
        }, 30000L);
    }

    /**
     * Stores a pending inventory only when the player has none; returns false, storing nothing, when one is unclaimed.
     */
    public boolean addPendingInventory(int uid, byte[] blob) throws SQLException, BusyException {
        if (uid <= 0 || blob == null) {
            throw new IllegalArgumentException();
        }
        long time = System.currentTimeMillis();
        AtomicBoolean added = new AtomicBoolean();
        sql.executeTransaction(connection -> {
            try {
                sql.execute(connection, "INSERT INTO " + Table.AUXPROTECT_USERDATA_PENDINV + " (time, uid, pending) VALUES (?,?,?)", time, uid, blob);
                added.set(true);
            } catch (SQLException e) {
                if (!sql.isConstraintViolation(e)) throw e;
            }
        }, 30000L);
        return added.get();
    }

    /**
     * Reads and deletes the player's pending inventory in one transaction, so only one caller can claim it; returns null when there is none.
     */
    public byte[] takePendingInventory(int uid) throws SQLException, BusyException {
        if (uid <= 0) {
            return null;
        }
        AtomicReference<byte[]> result = new AtomicReference<>();
        sql.executeTransaction(connection -> {
            byte[] blob;
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT pending FROM " + Table.AUXPROTECT_USERDATA_PENDINV + " WHERE uid=?")) {
                statement.setInt(1, uid);
                try (ResultSet rs = statement.executeQuery()) {
                    if (!rs.next()) return;
                    blob = sql.getBlob(rs, "pending");
                }
            }
            int rows = sql.executeReturnRows(connection,
                    "DELETE FROM " + Table.AUXPROTECT_USERDATA_PENDINV + " WHERE uid=?", uid);
            if (rows == 1) {
                result.set(blob);
            }
        }, 30000L);
        return result.get();
    }

    protected void cleanup() {
        usernames.cleanup();
    }

    /**
     * Drops cached uid to username mappings after the uids table was replaced.
     */
    void clearCache() {
        usernames.clear();
    }

    public void init(Connection connection) throws SQLException {
        sql.execute(connection, "CREATE TABLE IF NOT EXISTS " + Table.AUXPROTECT_USERDATA_PENDINV + " (time BIGINT, uid INTEGER PRIMARY KEY, pending MEDIUMBLOB)");
        sql.execute(connection, "CREATE TABLE IF NOT EXISTS " + Table.AUXPROTECT_USERDATA_SETTINGS + " (uid INTEGER NOT NULL, name VARCHAR(64) NOT NULL, value VARCHAR(255), PRIMARY KEY (uid, name))");
    }
}
