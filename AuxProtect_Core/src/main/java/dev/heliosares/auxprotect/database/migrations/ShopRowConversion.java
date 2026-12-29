package dev.heliosares.auxprotect.database.migrations;

import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Part of step 20 for databases that started below schema 15. Moves the old shop rows (main table, actions 8
 * and 9, details as text in data) into the transactions table.
 *
 * <p>It assumes it runs after step 20's UidMerge and LongtermRewrite (uids has columns id/value, longterm has
 * target_id) and after the timestamps are scaled. Rows it cannot read, and DynamicShop rows, stay in the main
 * table. It only uses statements on the migration connection.
 */
public final class ShopRowConversion {
    private static final int PAGE = 5000;
    private static final Pattern INT = Pattern.compile("-?\\d+");
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?");

    /**
     * How a row's text was classified.
     */
    public enum Outcome {CONVERT, DYNAMIC_SHOP, UNREADABLE}

    /**
     * The result of parsing one old shop row.
     */
    public record Parsed(Outcome outcome, int actionId, short quantity, double cost, double balance,
                         String otherParty) {
    }

    private static final Parsed UNREADABLE = new Parsed(Outcome.UNREADABLE, 0, (short) 0, 0, 0, null);
    private static final Parsed DYNAMIC = new Parsed(Outcome.DYNAMIC_SHOP, 0, (short) 0, 0, 0, null);

    private static Double firstNumber(String text) {
        Matcher m = NUMBER.matcher(text.replace(",", ""));
        if (!m.find()) return null;
        try {
            return Double.parseDouble(m.group());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Parses the data text of an old shop row; {@code buy} is true for action 9.
     */
    public static Parsed parse(String data, boolean buy) {
        if (data == null) return UNREADABLE;
        String[] parts = data.split(", ");
        if (parts[0].equals("DS")) return DYNAMIC;
        EntryAction action;
        switch (parts[0]) {
            case "SGP" -> action = EntryAction.SHOP_SGP;
            case "ESG" -> action = EntryAction.SHOP_ESG;
            case "CS" -> action = EntryAction.SHOP_CS;
            default -> {
                return UNREADABLE;
            }
        }
        if (parts.length < 3) return UNREADABLE;
        Matcher qm = INT.matcher(parts[2]);
        if (!qm.find()) return UNREADABLE;
        long quantity;
        try {
            quantity = Long.parseLong(qm.group());
        } catch (NumberFormatException e) {
            return UNREADABLE;
        }
        if (quantity < Short.MIN_VALUE || quantity > Short.MAX_VALUE) return UNREADABLE;
        Double value = firstNumber(parts[1]);
        if (value == null) return UNREADABLE;
        double cost = parts[1].contains(" each") ? value * quantity : value;
        if (cost <= 0) cost = 0;
        boolean cs = parts[0].equals("CS");
        int balanceIndex = cs ? 4 : 3;
        double balance = 0;
        if (parts.length > balanceIndex) {
            Double b = firstNumber(parts[balanceIndex]);
            if (b != null) balance = b;
        }
        String other = null;
        if (cs) {
            if (parts.length < 4) return UNREADABLE;
            int space = parts[3].indexOf(' ');
            if (space < 0) return UNREADABLE;
            other = parts[3].substring(space + 1);
        }
        return new Parsed(Outcome.CONVERT, buy ? action.idPos : action.id, (short) quantity, cost, balance, other);
    }

    private record Row(Object time, Object uid, int oldAction, Object world, Object x, Object y, Object z,
                       Object target,
                       Parsed parsed, long target2) {
    }

    /**
     * Converts every readable old shop row to a transactions row and removes it from the main table.
     */
    public void run(MigrationContext ctx) throws SQLException {
        SQLManager sql = ctx.getSql();
        Connection connection = ctx.getConnection();
        String main = Table.AUXPROTECT_MAIN.toString();
        String tx = Table.AUXPROTECT_TRANSACTIONS.toString();
        String uids = Table.AUXPROTECT_UIDS.toString();
        String longterm = Table.AUXPROTECT_LONGTERM.toString();
        if (!sql.tableExists(connection, main) || !sql.tableExists(connection, tx)) return;
        int total;
        try (PreparedStatement ps = connection.prepareStatement("SELECT COUNT(*) FROM " + main + " WHERE action_id IN (8, 9)");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            total = rs.getInt(1);
        }
        if (total == 0) return;
        ctx.setProgress(0, total);
        ctx.getPlugin().info("Converting " + total + " old shop entries");
        Map<String, Long> players = new HashMap<>();
        long cursor = Long.MIN_VALUE;
        int converted = 0, unreadable = 0, dynamicShop = 0;
        while (true) {
            List<Row> keep = new ArrayList<>();
            long last = cursor;
            int read = 0;
            try (PreparedStatement ps = connection.prepareStatement("SELECT time, uid, action_id, world_id, x, y, z, target_id, data FROM "
                    + main + " WHERE action_id IN (8, 9) AND time > ? ORDER BY time LIMIT " + PAGE)) {
                ps.setLong(1, cursor);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        read++;
                        long time = rs.getLong(1);
                        last = time;
                        int action = rs.getInt(3);
                        Parsed p = parse(rs.getString(9), action == 9);
                        ctx.incrementComplete();
                        if (p.outcome() == Outcome.DYNAMIC_SHOP) {
                            dynamicShop++;
                            continue;
                        }
                        if (p.outcome() == Outcome.UNREADABLE) {
                            unreadable++;
                            continue;
                        }
                        long other = 0;
                        if (p.otherParty() != null) {
                            String key = p.otherParty().toLowerCase(Locale.ROOT);
                            Long cached = players.get(key);
                            if (cached == null) {
                                cached = findPlayer(connection, longterm, uids, p.otherParty());
                                players.put(key, cached);
                            }
                            other = cached;
                        }
                        keep.add(new Row(time, rs.getObject(2), action, rs.getObject(4), rs.getObject(5), rs.getObject(6),
                                rs.getObject(7), rs.getObject(8), p, other));
                    }
                }
            }
            if (!keep.isEmpty()) {
                sql.executeBatch(connection, "INSERT INTO " + tx + " (time, uid, action_id, world_id, x, y, z, target_id, data, blobid, "
                                + "quantity, cost, balance, target_id2) VALUES (?,?,?,?,?,?,?,?,'',NULL,?,?,?,?)", keep,
                        r -> java.util.Arrays.asList(r.time(), r.uid(), r.parsed().actionId(), r.world(), r.x(), r.y(), r.z(),
                                r.target(), r.parsed().quantity(), r.parsed().cost(), r.parsed().balance(), r.target2()));
                sql.executeBatch(connection, "DELETE FROM " + main + " WHERE time=? AND action_id=?", keep,
                        r -> List.of(r.time(), r.oldAction()));
                converted += keep.size();
            }
            cursor = last;
            if (read < PAGE) break;
        }
        if (converted > 0) ctx.getPlugin().info("Converted " + converted + " old shop entries to transactions");
        if (unreadable > 0)
            ctx.getPlugin().warning("Left " + unreadable + " old shop entries in place because their text could not be read.");
        if (dynamicShop > 0) ctx.getPlugin().info("Left " + dynamicShop + " old DynamicShop entries in the main table");
    }

    private static long findPlayer(Connection connection, String longterm, String uids, String name) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT l.uid FROM " + longterm + " l JOIN " + uids
                + " n ON n.id = l.target_id WHERE lower(n.value) = lower(?) AND l.action_id = ? ORDER BY l.time DESC LIMIT 1")) {
            ps.setString(1, name);
            ps.setInt(2, EntryAction.USERNAME.id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : -1;
            }
        }
    }
}
