package dev.heliosares.auxprotect.towny;

import com.palmergames.bukkit.towny.TownyEconomyHandler;
import com.palmergames.bukkit.towny.TownyUniverse;
import com.palmergames.bukkit.towny.object.Government;
import dev.heliosares.auxprotect.core.Parameters;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.SpigotDbEntry;
import dev.heliosares.auxprotect.database.Table;
import dev.heliosares.auxprotect.exceptions.LookupException;
import dev.heliosares.auxprotect.exceptions.ParseException;
import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import dev.heliosares.auxprotect.utils.BidiMapCache;
import dev.kshl.kshlib.exceptions.BusyException;
import jakarta.annotation.Nullable;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

public class TownyManager implements Runnable {
    private final AuxProtectSpigot plugin;
    private final SQLManager sql;
    private final BidiMapCache<Integer, String> names = new BidiMapCache<>(300000L, 300000L, true);
    /**
     * The balance last logged for each town and nation, as the text it was stored with.
     */
    private final Map<UUID, String> lastBalances = new HashMap<>();
    private final BalanceLog towns = new BalanceLog(EntryAction.TOWNBALANCE);
    private final BalanceLog nations = new BalanceLog(EntryAction.NATIONBALANCE);
    private final AtomicBoolean polling = new AtomicBoolean();

    public TownyManager(AuxProtectSpigot plugin, SQLManager sql) throws ClassNotFoundException {
        this.plugin = plugin;
        this.sql = sql;

        Class.forName("com.palmergames.bukkit.towny.TownyUniverse");
    }

    public static String getLabel(@Nullable Government gov) {
        if (gov == null) return "#null";
        return "$t" + gov.getUUID().toString();
    }

    public void init() {
        plugin.info("Checking for new towns/nations...");
        TownyUniverse.getInstance().getTowns().forEach((town) -> updateName(town, false));
        TownyUniverse.getInstance().getNations().forEach((nation) -> updateName(nation, false));
    }

    String getNameFromID(int uid, boolean wait) throws SQLException, BusyException {
        if (uid < 0) {
            return null;
        }
        if (uid == 0) {
            return "";
        }
        if (names.containsKey(uid)) {
            return names.get(uid);
        }

        return sql.query("SELECT u.value FROM " + Table.AUXPROTECT_LONGTERM + " LEFT JOIN " + Table.AUXPROTECT_UIDS
                + " AS u ON u.id=target_id WHERE action_id=? AND uid=? ORDER BY time DESC LIMIT 1", rs -> {
            if (!rs.next()) return null;
            String username = rs.getString(1);
            plugin.debug("Resolved UID " + uid + " to " + username);
            if (username != null) {
                names.put(uid, username);
            }
            return username;
        }, 5000L, EntryAction.TOWNYNAME.id, uid);
    }

    public int getIDFromName(String name, boolean wait) throws SQLException, BusyException {
        if (name == null) {
            return -1;
        }
        if (names.containsValue(name)) {
            return names.getKey(name);
        }

        int nameID = sql.getUserManager().getUID(name, false);
        if (nameID <= 0) {
            return -1;
        }
        return sql.query("SELECT uid FROM " + Table.AUXPROTECT_LONGTERM + " WHERE action_id=? AND target_id=? ORDER BY time DESC LIMIT 1", rs -> {
            if (!rs.next()) return -1;
            int uid = rs.getInt("uid");
            plugin.debug("Resolved name " + name + " to " + uid);
            if (uid > 0) names.put(uid, name);
            return uid;
        }, 5000L, EntryAction.TOWNYNAME.id, nameID);
    }

    public void updateName(Government gov, boolean async) {
        this.updateName(gov.getUUID(), gov.getName(), async);
    }

    public void updateName(UUID uuid, String name, boolean async) {
        Runnable run = () -> {
            int uid = -1;
            try {
                uid = sql.getUserManager().getUID("$t" + uuid, true);
            } catch (SQLException | BusyException e) {
                plugin.print(e);
            }
            if (uid <= 0) {
                plugin.warning("Failed to insert new town/nation name: " + name);
                return;
            }
            plugin.debug("Handling " + name);

            String newestusername;
            try {
                newestusername = getNameFromID(uid, true);
            } catch (SQLException | BusyException e) {
                plugin.print(e);
                return;
            }
            if (!name.equalsIgnoreCase(newestusername)) {
                plugin.debug("New town name: " + name + " for " + newestusername + " (ID " + uid + ")");
                plugin.add(new TownyEntry("$t" + uuid, EntryAction.TOWNYNAME, false, name, ""));
            }
            names.put(uid, name);
        };
        if (async) {
            sql.runWhenReady(run);
        } else {
            run.run();
        }
    }

    public void cleanup() {
        names.cleanup();
    }

    @Override
    public void run() {
        // A poll that is still running would only queue behind this one, so the next tick returns at once.
        if (!polling.compareAndSet(false, true)) return;
        try {
            if (!TownyEconomyHandler.isActive()) return;

            if (EntryAction.TOWNBANK.isEnabled()) {
                poll(towns, plugin.getAPConfig().getTownBankInterval(), TownyUniverse.getInstance().getTowns());
            }
            if (EntryAction.NATIONBANK.isEnabled()) {
                poll(nations, plugin.getAPConfig().getNationBankInterval(), TownyUniverse.getInstance().getNations());
            }
        } finally {
            polling.set(false);
        }
    }

    private <T extends Government> void poll(BalanceLog log, long interval, Collection<T> governments) {
        long now = System.currentTimeMillis();
        if (interval <= 0 || now - log.lastUpdate < interval) return;
        if (!log.loaded && log.failures < MAX_LOAD_FAILURES) {
            if (now - log.lastFailure < LOAD_RETRY_MS) return;
            if (!load(log)) return;
        }
        log.lastUpdate = now;
        for (T government : governments) {
            String balance = plugin.formatMoney(government.getAccount().getHoldingBalance());
            if (balance.equals(lastBalances.put(government.getUUID(), balance))) continue;
            plugin.add(new SpigotDbEntry(getLabel(government), log.action, false, null, "periodic", balance));
        }
    }

    /**
     * Reads the stored balances; after too many failures the current ones are logged without comparing.
     */
    private boolean load(BalanceLog log) {
        try {
            List<StoredBalance> rows = new ArrayList<>();
            for (DbEntry entry : sql.getLookupManager().lookup(new Parameters(Table.AUXPROTECT_TOWNY).addAction(null, log.action, 0))) {
                rows.add(new StoredBalance(entry.getUserUUID(), entry.getData()));
            }
            newestBalances(rows).forEach(lastBalances::putIfAbsent);
            log.loaded = true;
        } catch (LookupException | ParseException | SQLException | BusyException e) {
            log.lastFailure = System.currentTimeMillis();
            if (log.failures++ == 0) plugin.print(e);
        }
        return log.loaded;
    }

    record StoredBalance(String label, String text) {
    }

    /**
     * Picks the newest stored balance of each town or nation from rows sorted newest first, as lookups return them.
     */
    static Map<UUID, String> newestBalances(List<StoredBalance> rows) {
        Map<UUID, String> out = new HashMap<>();
        for (StoredBalance row : rows) {
            if (row.label() == null || !row.label().startsWith("$t") || row.text() == null) continue;
            try {
                out.putIfAbsent(UUID.fromString(row.label().substring(2)), row.text());
            } catch (IllegalArgumentException ignored) {
                // Not a town or nation.
            }
        }
        return out;
    }

    private static final int MAX_LOAD_FAILURES = 5;
    private static final long LOAD_RETRY_MS = 60_000L;

    private static final class BalanceLog {
        private final EntryAction action;
        private boolean loaded;
        private int failures;
        private long lastFailure;
        private long lastUpdate;

        private BalanceLog(EntryAction action) {
            this.action = action;
        }
    }
}
