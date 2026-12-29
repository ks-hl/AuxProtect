package dev.heliosares.auxprotect.database;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Compares a directly upgraded database with a two-hop reference through plain JDBC.
 */
public final class LegacyCompare {
    private static final List<String> ENTRY = List.of("main", "spam", "position", "inventory", "commands", "chat",
            "longterm", "transactions", "towny", "api", "abandoned", "xray", "invdiff");
    private static final List<String> PLAIN = List.of("invblob", "invdiffblob", "lasts", "worlds", "api_actions");

    private LegacyCompare() {
    }

    /**
     * Adds the columns of the current schema that a stored reference, made by an earlier version, does not have.
     */
    public static void addLaterColumns(Connection reference) throws SQLException {
        try (Statement st = reference.createStatement()) {
            st.execute("ALTER TABLE auxprotect_api_actions ADD COLUMN owner varchar(255)");
            st.execute("ALTER TABLE auxprotect_api_actions ADD COLUMN created BIGINT");
        }
    }

    /**
     * Returns the human-readable differences between the two databases; an empty list means equal.
     */
    public static List<String> differences(Connection direct, Connection reference, String prefix, int keptShopRows,
                                           int extraTransactions) throws SQLException {
        List<String> out = new ArrayList<>();
        String base = prefix + "auxprotect_";
        Map<Long, Object> dm = uidMap(direct, base + "uids");
        Map<Long, Object> rm = uidMap(reference, base + "uids");
        List<String> all = new ArrayList<>(ENTRY);
        all.addAll(PLAIN);
        for (String shortName : all) {
            String t = base + shortName;
            List<String> rc = columns(reference, t);
            if (rc == null) continue;
            List<String> dc = columns(direct, t);
            if (dc == null) {
                if (count(reference, t) > 0) out.add(shortName + " is missing in the direct database");
                continue;
            }
            if (!new HashSet<>(rc).equals(new HashSet<>(dc))) {
                out.add(shortName + " columns differ: direct " + new TreeSet<>(dc) + " reference " + new TreeSet<>(rc));
                continue;
            }
            List<String> names = new ArrayList<>(rc);
            java.util.Collections.sort(names);
            if (shortName.equals("main")) {
                Map<List<Object>, Integer> a = rows(direct, t, names, dm, "WHERE action_id NOT IN (8,9,14,15)");
                Map<List<Object>, Integer> b = rows(reference, t, names, rm, "WHERE action_id NOT IN (14,15)");
                long kept = count(direct, t + " WHERE action_id IN (8,9)");
                if (kept != keptShopRows)
                    out.add(kept + " old shop rows left in main, expected " + keptShopRows);
                diff(out, shortName, a, b);
            } else if (shortName.equals("transactions")) {
                Map<List<Object>, Integer> a = rows(direct, t, names, dm, "");
                Map<List<Object>, Integer> b = rows(reference, t, names, rm, "WHERE action_id NOT IN (1504,1505)");
                Map<List<Object>, Integer> missing = minus(b, a);
                if (!missing.isEmpty())
                    out.add("transactions rows missing from the direct database: " + sample(missing));
                int da = total(a), db = total(b);
                if (da - db != extraTransactions)
                    out.add("transactions: " + da + " direct rows, " + db + " reference rows, expected " + extraTransactions + " extra");
            } else {
                diff(out, shortName, rows(direct, t, names, dm, ""), rows(reference, t, names, rm, ""));
            }
        }
        for (String shortName : ENTRY) {
            if (shortName.equals("invdiff")) continue;
            String t = base + shortName;
            if (columns(direct, t) == null) continue;
            try (Statement st = direct.createStatement();
                 ResultSet rs = st.executeQuery("SELECT time FROM " + t + " GROUP BY time HAVING COUNT(*) > 1")) {
                if (rs.next()) out.add("duplicate timestamps in " + shortName + " (e.g. " + rs.getLong(1) + ")");
            }
        }
        return out;
    }

    private static void diff(List<String> out, String name, Map<List<Object>, Integer> a, Map<List<Object>, Integer> b) {
        if (a.equals(b)) return;
        out.add(name + " differs: only in direct " + sample(minus(a, b)) + " only in reference " + sample(minus(b, a)));
    }

    private static String sample(Map<List<Object>, Integer> m) {
        List<List<Object>> l = new ArrayList<>();
        outer:
        for (Map.Entry<List<Object>, Integer> e : m.entrySet()) {
            for (int i = 0; i < e.getValue(); i++) {
                if (l.size() >= 5) break outer;
                l.add(e.getKey());
            }
        }
        return l.toString();
    }

    private static Map<List<Object>, Integer> minus(Map<List<Object>, Integer> a, Map<List<Object>, Integer> b) {
        Map<List<Object>, Integer> r = new LinkedHashMap<>();
        for (Map.Entry<List<Object>, Integer> e : a.entrySet()) {
            int n = e.getValue() - b.getOrDefault(e.getKey(), 0);
            if (n > 0) r.put(e.getKey(), n);
        }
        return r;
    }

    private static int total(Map<List<Object>, Integer> m) {
        int n = 0;
        for (int v : m.values()) n += v;
        return n;
    }

    private static long count(Connection c, String tableAndWhere) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + tableAndWhere)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    /**
     * Lower-cased column labels, or null when the table does not exist.
     */
    private static List<String> columns(Connection c, String table) {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT * FROM " + table + " LIMIT 0")) {
            ResultSetMetaData md = rs.getMetaData();
            List<String> l = new ArrayList<>();
            for (int i = 1; i <= md.getColumnCount(); i++) l.add(md.getColumnLabel(i).toLowerCase());
            return l;
        } catch (SQLException e) {
            return null;
        }
    }

    private static Map<Long, Object> uidMap(Connection c, String table) throws SQLException {
        List<String> cols = columns(c, table);
        Map<Long, Object> m = new HashMap<>();
        if (cols == null) return m;
        String q = cols.contains("value") ? "SELECT id, value FROM " + table : "SELECT uid, uuid FROM " + table;
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(q)) {
            while (rs.next()) m.put(rs.getLong(1), rs.getObject(2));
        }
        return m;
    }

    private static Map<List<Object>, Integer> rows(Connection c, String table, List<String> names, Map<Long, Object> uids,
                                                   String where) throws SQLException {
        StringBuilder q = new StringBuilder("SELECT ");
        for (int i = 0; i < names.size(); i++) q.append(i > 0 ? "," : "").append('`').append(names.get(i)).append('`');
        q.append(" FROM ").append(table).append(' ').append(where);
        Map<List<Object>, Integer> m = new HashMap<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(q.toString())) {
            while (rs.next()) {
                Object[] row = new Object[names.size()];
                for (int i = 0; i < row.length; i++) row[i] = norm(names.get(i), rs.getObject(i + 1), uids);
                m.merge(Arrays.asList(row), 1, Integer::sum);
            }
        }
        return m;
    }

    private static Object norm(String col, Object v, Map<Long, Object> uids) {
        if (col.equals("uid") || col.equals("target_id") || col.equals("target_id2")) {
            if (v instanceof Number n && n.longValue() > 0) {
                Object mapped = uids.get(n.longValue());
                return mapped != null ? mapped : n.longValue();
            }
        }
        if (col.equals("quantity") || col.equals("cost") || col.equals("balance")) {
            double d = v instanceof Number n ? n.doubleValue() : 0.0;
            return Math.round(d * 1000.0) / 1000.0;
        }
        if (v instanceof Boolean b) return b ? 1L : 0L;
        if (v instanceof Number n) return n.longValue();
        if (v instanceof byte[] bytes) {
            StringBuilder sb = new StringBuilder();
            for (byte x : bytes) sb.append(String.format("%02x", x));
            return sb.toString();
        }
        return v;
    }
}
