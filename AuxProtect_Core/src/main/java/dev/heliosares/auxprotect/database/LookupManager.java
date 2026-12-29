package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.core.Parameters;
import dev.heliosares.auxprotect.core.PlatformType;
import dev.heliosares.auxprotect.exceptions.LookupException;
import dev.heliosares.auxprotect.utils.BidiMapCache;
import dev.kshl.kshlib.concurrent.ConcurrentArrayList;
import dev.kshl.kshlib.exceptions.BusyException;
import dev.kshl.kshlib.function.ConnectionFunction;
import jakarta.annotation.Nullable;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public class LookupManager {
    private final SQLManager sql;
    private final IAuxProtect plugin;
    private final List<EntryLoader> loaders = new ConcurrentArrayList<>();
    private static final BidiMapCache<Long, Parameters> groupParameterCache = new BidiMapCache<>(3 * 3600000L, 3 * 3600000L, true);

    public LookupManager(SQLManager sql, IAuxProtect plugin) {
        this.sql = sql;
        this.plugin = plugin;
    }

    public List<DbEntry> lookup(Parameters param) throws LookupException {
        int[] expansion = legacyExpansion(param);
        String[] sqlstmts = expansion == null ? param.toSQL(plugin)
                : param.toSQL(plugin, expansion[0], expansion[1], LegacyMessageActors.CUTOVER);

        ArrayList<String> writeparams = new ArrayList<>(Arrays.asList(sqlstmts).subList(1, sqlstmts.length));
        List<DbEntry> out = lookup(param.getTable(), lookupStatement(param, sqlstmts), writeparams);

        if (param.hasFlag(Parameters.Flag.PLAYBACK) || param.hasFlag(Parameters.Flag.INCREMENTAL_POS)) {
            try {
                sql.getMultipleBlobs(out.toArray(new DbEntry[0]));
            } catch (BusyException e) {
                throw new LookupException(Language.L.DATABASE_BUSY);
            } catch (SQLException e) {
                throw new LookupException(Language.L.ERROR);
            }
        }

        if (param.getGroupRange() > 0) {
            List<DbEntryGroup> groups = new ArrayList<>();
            entries:
            for (DbEntry entry : out) {
                for (DbEntryGroup group : groups) {
                    if (group.add(entry)) continue entries;
                }
                groups.add(new DbEntryGroup(entry, param));
            }
            out = groups.stream().map(entry -> (DbEntry) entry).toList();
            groups.forEach(group -> groupParameterCache.put(group.hash(), group.getParams()));
            groupParameterCache.cleanup();
        }

        return out;
    }

    /**
     * The SELECT {@link #lookup(Parameters)} runs for a request, without the legacy expansion.
     */
    private String lookupStatement(Parameters param, String[] sqlstmts) {
        return lookupStatement(param, sqlstmts, SQLManager.MAX_LOOKUP_SIZE + 1);
    }

    /**
     * Finds the newest row that matches, or returns null when none does.
     */
    @Nullable
    public DbEntry newest(Parameters param) throws LookupException {
        String[] sqlstmts = param.toSQL(plugin);
        List<DbEntry> rows = lookup(param.getTable(), lookupStatement(param, sqlstmts, 1),
                new ArrayList<>(Arrays.asList(sqlstmts).subList(1, sqlstmts.length)));
        return rows.isEmpty() ? null : rows.get(0);
    }

    private String lookupStatement(Parameters param, String[] sqlstmts, int limit) {
        String stmt = "SELECT * FROM " + param.getTable().toString();
        if (!param.getActions().isEmpty() && plugin.getAPConfig().isIndexing()) {
            Table.Index index = null;
            if (!param.getUsers().isEmpty()) {
                index = Table.Index.UID;
            } else if (param.getTable().hasLocation(plugin.getPlatform()) && !param.getRadius().isEmpty() && param.getWorldID() >= 0) {
                index = Table.Index.XZ;
            }
            if (index != null) {
                stmt += " " + sql.indexedBy(index.getName(param.getTable()));
            }
        }
        if (sqlstmts[0].length() > 1) {
            stmt += " WHERE " + sqlstmts[0];
        }
        stmt += " ORDER BY time DESC LIMIT " + limit + ";";
        return stmt;
    }

    /**
     * The COUNT {@link #count(Parameters...)} runs for one request, without the legacy expansion.
     */
    private String countStatement(Parameters param, String[] sqlstmts) {
        String stmt = sql.getCountStmt() + param.getTable().toString();
        if (sqlstmts[0].length() > 1) {
            stmt += " WHERE " + sqlstmts[0];
        }
        return stmt;
    }

    /**
     * Explains the statement {@link #lookup(Parameters)} or {@link #count(Parameters...)} would run
     * for this request, as {@code EXPLAIN QUERY PLAN} on SQLite and {@code EXPLAIN} on MySQL. The
     * legacy MSG name expansion is not applied here, because it needs its own database read; the
     * plan therefore shows the unexpanded lookup. Returns {@code unavailable (<message>)} when the
     * plan cannot be read.
     */
    public String explain(Parameters params, boolean countOnlyStatement) {
        try {
            String[] sqlstmts = params.toSQL(plugin);
            String statement = countOnlyStatement
                    ? countStatement(params, sqlstmts)
                    : lookupStatement(params, sqlstmts);
            // MySQL's prepared statements reject the terminating semicolon the SELECT carries.
            statement = statement.replaceAll(";\\s*$", "");
            String explain = (sql.isMySQL() ? "EXPLAIN " : "EXPLAIN QUERY PLAN ") + statement;
            return sql.execute((ConnectionFunction<String>) connection -> {
                List<String> rows = new ArrayList<>();
                try (PreparedStatement prepared = connection.prepareStatement(explain)) {
                    for (int i = 1; i < sqlstmts.length; i++) {
                        prepared.setString(i, sqlstmts[i]);
                    }
                    try (ResultSet rs = prepared.executeQuery()) {
                        while (rs.next()) {
                            if (sql.isMySQL()) {
                                rows.add("table=" + rs.getString("table") + " type=" + rs.getString("type")
                                        + " key=" + rs.getString("key") + " rows=" + rs.getLong("rows"));
                            } else {
                                rows.add(rs.getString("detail"));
                            }
                        }
                    }
                }
                return String.join("; ", rows);
            }, 3000L);
        } catch (Exception e) {
            return "unavailable (" + e.getMessage() + ")";
        }
    }

    /**
     * The only lookups the legacy MSG expansion may widen: one named actor on a Velocity SQLite
     * main-table lookup with no grouping, no negated user, only count flags and no other action.
     */
    private boolean legacyExpansionEligible(Parameters param) {
        return legacyExpansionEligible(param, plugin, sql.isMySQL());
    }

    /**
     * The gate itself, separable from the live dialect so a MySQL database can be rejected without
     * a server: only Velocity over SQLite may widen a lookup.
     */
    static boolean legacyExpansionEligible(Parameters param, IAuxProtect plugin, boolean mysql) {
        if (plugin.getPlatform() != PlatformType.VELOCITY || mysql) return false;
        if (param.getTable() != Table.AUXPROTECT_MAIN) return false;
        if (param.getGroupRange() > 0) return false;
        if (param.isNegateUser() || param.getUIDs().isEmpty()) return false;
        if (param.getUsers().size() != 1) return false;
        if (!param.getActions().isEmpty() && !param.getActions().contains(EntryAction.MSG.id)) {
            return false;
        }
        for (Parameters.Flag flag : param.getFlags()) {
            if (flag != Parameters.Flag.COUNT && flag != Parameters.Flag.COUNT_ONLY) return false;
        }
        return legacyUsername(param) != null;
    }

    /**
     * The single named actor of the lookup, whatever characters the name has.
     */
    private static String legacyUsername(Parameters param) {
        if (param.getUsers().size() != 1) return null;
        String user = param.getUsers().iterator().next();
        return user == null || user.isEmpty() ? null : user;
    }

    private int[] legacyExpansion(Parameters param) throws LookupException {
        if (!legacyExpansionEligible(param)) return null;
        String user = legacyUsername(param);
        try {
            return sql.execute(
                    (ConnectionFunction<int[]>) connection -> expansion(connection, user), 3000L);
        } catch (BusyException e) {
            throw new LookupException(Language.L.DATABASE_BUSY);
        } catch (SQLException e) {
            throw new LookupException(Language.L.ERROR);
        }
    }

    private int[] expansion(Connection connection, String user) throws SQLException {
        return new LegacyMessageActors(connection, sql).resolve(user)
                .map(pair -> new int[]{pair.legacyId(), pair.ownerId()})
                .orElse(null);
    }

    public static Parameters getParametersForGroup(long groupHash) {
        return groupParameterCache.get(groupHash);
    }

    public int count(Parameters... params) throws LookupException {
        try {
            return sql.execute(connection -> {
                int count = 0;
                for (Parameters param : params) {
                    int[] expansion = legacyExpansionEligible(param)
                            ? expansion(connection, legacyUsername(param)) : null;
                    String[] sqlstmts = expansion == null ? param.toSQL(plugin)
                            : param.toSQL(plugin, expansion[0], expansion[1], LegacyMessageActors.CUTOVER);
                    String stmt = countStatement(param, sqlstmts);
                    plugin.debug(stmt);
                    try (PreparedStatement statement = connection.prepareStatement(stmt)) {
                        for (int i = 1; i < sqlstmts.length; i++) {
                            statement.setString(i, sqlstmts[i]);
                        }
                        try (ResultSet rs = statement.executeQuery()) {
                            if (rs.next()) {
                                count += rs.getInt(1);
                            }
                        }
                    }
                }
                return count;
            }, 3000L);
        } catch (BusyException e) {
            throw new LookupException(Language.L.DATABASE_BUSY);
        } catch (Exception e1) {
            plugin.print(e1);
        }
        throw new LookupException(Language.L.ERROR);
    }

    /**
     * Performs a SQL Lookup in the table provided with the statement provided.
     *
     * @param table       The table being utilized. This is not user in the
     *                    statement and is merely provided for entry parsing
     * @param stmt        The statement to be executed
     * @param writeParams An in-order array of parameters to be inserted into ? of
     *                    stmt
     * @return An ArrayList of the DbEntry's meeting the provided conditions
     * @see LookupManager#lookup(dev.heliosares.auxprotect.core.Parameters)
     */
    public ArrayList<DbEntry> lookup(Table table, String stmt, ArrayList<String> writeParams) throws LookupException {
        plugin.debug(stmt, 3);

        ArrayList<DbEntry> output = new ArrayList<>();
        AtomicReference<LookupException> error = new AtomicReference<>();

        try {
            sql.execute(connection -> {
                try {
                    lookup(connection, output, table, stmt, writeParams);
                } catch (LookupException e) {
                    error.set(e);
                }
            }, 3000L);
        } catch (BusyException e) {
            throw new LookupException(Language.L.DATABASE_BUSY);
        } catch (SQLException e) {
            plugin.warning("Error while executing command");
            plugin.warning("SQL Code: " + stmt);
            plugin.print(e);
            throw new LookupException(Language.L.ERROR);
        }
        if (error.get() != null) throw error.get();
        return output;
    }

    /**
     * Performs a SQL Lookup in the table provided with the statement provided.
     *
     * @param table       The table being utilized. This is not user in the
     *                    statement and is merely provided for entry parsing
     * @param output      The List which the entries will be entered into
     * @param stmt        The statement to be executed
     * @param writeParams An in-order array of parameters to be inserted into ? of
     *                    stmt
     * @see LookupManager#lookup(dev.heliosares.auxprotect.core.Parameters)
     */
    protected void lookup(Connection connection, ArrayList<DbEntry> output, Table table, String stmt, ArrayList<String> writeParams) throws LookupException {
        final boolean hasLocation = table.hasLocation(plugin.getPlatform());
        final boolean hasData = table.hasData();
        final boolean hasAction = table.hasActionId();
        final boolean hasLook = table.hasLook();
        plugin.debug(stmt, 3);

        long lookupStart = System.currentTimeMillis();

        try {
            long parseStart;
            try (PreparedStatement pstmt = connection.prepareStatement(stmt)) {

                pstmt.setFetchSize(500);
                if (writeParams != null) {
                    int i1 = 1;
                    plugin.debug("writeParamsSize: " + writeParams.size());
                    for (String param : writeParams) {
                        pstmt.setString(i1++, param);
                    }
                }
                try (ResultSet rs = pstmt.executeQuery()) {

                    int count = 0;
                    parseStart = System.currentTimeMillis();
                    while (rs.next()) {
                        long snowflake = rs.getLong("time");
                        int uid = rs.getInt("uid");
                        int action_id = -1;
                        if (hasAction) {
                            action_id = rs.getInt("action_id");
                        } else {
                            action_id = defaultActionId(table);
                        }
                        String world = null;
                        int x = 0, y = 0, z = 0;
                        if (hasLocation) {
                            world = sql.getWorld(rs.getInt("world_id"));
                            x = rs.getInt("x");
                            y = rs.getInt("y");
                            z = rs.getInt("z");
                        }

                        int pitch = 0, yaw = 180;
                        if (hasLook) {
                            pitch = rs.getInt("pitch");
                            yaw = rs.getInt("yaw");
                        }

                        String data = null;
                        if (hasData) {
                            data = rs.getString("data");
                        }
                        EntryAction entryAction = EntryAction.getAction(table, action_id);
                        if (entryAction == null) {
                            plugin.debug("Unknown action_id: " + action_id, 1);
                            continue;
                        }
                        boolean state = entryAction.hasDual && entryAction.id != action_id;
                        DbEntry entry = null;
                        String target = null;
                        int target_id = -1;
                        if (table.hasStringTarget()) {
                            target = rs.getString("target");
                        } else {
                            target_id = rs.getInt("target_id");
                        }

                        EntryData entryData = new EntryData(table, snowflake, uid, entryAction, state, world, x, y, z, pitch, yaw, target, target_id, data, rs);
                        for (EntryLoader loader : loaders) {
                            if (!loader.applies().test(entryData)) continue;
                            entry = loader.loader().load(entryData);
                            if (entry != null) break;
                        }

                        if (entry == null) {
                            entry = new DbEntry(snowflake, uid, entryAction, state, world, x, y, z, pitch, yaw, target, target_id, data, sql);
                        }

                        if (table.hasBlobID()) {
                            long blobid = rs.getLong("blobid");
                            if (rs.wasNull()) blobid = -1;
                            entry.setBlobID(blobid);
                        }
                        output.add(entry);
                        if (++count > SQLManager.MAX_LOOKUP_SIZE) {
                            throw new LookupException(Language.L.COMMAND__LOOKUP__TOOMANY, count);
                        }
                    }
                }
            }
            plugin.debug("Completed lookup. Total: " + (System.currentTimeMillis() - lookupStart) + "ms Lookup: " + (parseStart - lookupStart) + "ms Parse: " + (System.currentTimeMillis() - parseStart) + "ms", 1);
        } catch (SQLException e) {
            plugin.warning("Error while executing command");
            plugin.warning("SQL Code: " + stmt);
            plugin.print(e);
            throw new LookupException(Language.L.ERROR);
        }
    }

    public void addLoader(EntryLoader loader) {
        loaders.add(loader);
    }

    /**
     * The action of rows in a table that has no action_id column, or -1 when the table has one.
     */
    static int defaultActionId(Table table) {
        if (table == Table.AUXPROTECT_COMMANDS) return EntryAction.COMMAND.id;
        if (table == Table.AUXPROTECT_CHAT) return EntryAction.CHAT.id;
        if (table == Table.AUXPROTECT_XRAY) return EntryAction.VEIN.id;
        if (table == Table.AUXPROTECT_LOOKUPS) return EntryAction.LOOKUP.id;
        return -1;
    }
}
