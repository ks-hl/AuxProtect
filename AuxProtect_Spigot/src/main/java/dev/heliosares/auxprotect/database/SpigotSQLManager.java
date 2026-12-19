package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.spigot.AuxProtectSpigot;
import dev.heliosares.auxprotect.towny.TownyEntry;
import dev.heliosares.auxprotect.towny.TownyManager;
import dev.kshl.kshlib.exceptions.BusyException;
import org.bukkit.plugin.PluginManager;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.concurrent.atomic.AtomicInteger;

public class SpigotSQLManager extends SQLManager {
    private final TownyManager townyManager;
    private final InvDiffManager invDiffManager;

    public SpigotSQLManager(AuxProtectSpigot plugin, String host, String database, String prefix, File sqliteFile, String user, String pass) throws ClassNotFoundException, SQLException, IOException {
        super(plugin, host, database, prefix, sqliteFile, user, pass);

        TownyManager _townyManager = null;
        if (isTownyPresent(plugin.getServer().getPluginManager())) {
            try {
                _townyManager = new TownyManager(plugin, this);

                getLookupManager().addLoader(new EntryLoader(
                        data -> data.table() == Table.AUXPROTECT_TOWNY || data.action().equals(EntryAction.TOWNYNAME),
                        data -> new TownyEntry(data.time(), data.uid(), data.action(), data.state(), data.world(),
                                data.x(), data.y(), data.z(), data.pitch(), data.yaw(), data.target(), data.target_id(), data.data())
                ));
            } catch (ClassNotFoundException e) {
                plugin.info("Towny not detected");
                _townyManager = null;
            } catch (Throwable e) {
                // Includes NoClassDefFoundError when Towny is installed but its classes are missing.
                plugin.warning("Failed to initialize TownyManager, Towny will not be logged for this session");
                plugin.print(e);
                _townyManager = null;
            }
        } else {
            plugin.info("Towny not detected");
        }
        this.townyManager = _townyManager;
        this.invDiffManager = new InvDiffManager(this, plugin);


        getLookupManager().addLoader(new EntryLoader(
                data -> data.table() == Table.AUXPROTECT_POSITION,
                data -> new PosEntry(data.time(), data.uid(), data.action(), data.state(), data.world(), data.x(), data.y(), data.z(), data.rs().getByte("increment"), data.pitch(), data.yaw(), data.target(), data.target_id(), data.data()
                )));

        getLookupManager().addLoader(new EntryLoader(
                data -> data.table().hasBlobID() && data.table().hasItemMeta(),
                data -> {
                    int qty = data.rs().getInt("qty");
                    if (data.rs().wasNull()) qty = -1;
                    int damage = data.rs().getInt("damage");
                    if (data.rs().wasNull()) damage = -1;
                    if (qty < 0 || damage < 0) return null;

                    return new SingleItemEntry(data.time(), data.uid(), data.action(), data.state(), data.world(), data.x(), data.y(), data.z(), data.pitch(), data.yaw(), data.target(), data.target_id(), data.data(), qty, damage);
                }
        ));

        getLookupManager().addLoader(new EntryLoader(
                data -> data.table() == Table.AUXPROTECT_TRANSACTIONS,
                data -> {
                    short quantity = data.rs().getShort("quantity");
                    double cost = data.rs().getDouble("cost");
                    Double balance = readBalance(data.rs());
                    int target_id2 = data.rs().getInt("target_id2");
                    return new TransactionEntry(data.time(), data.uid(), data.action(), data.state(), data.world(), data.x(), data.y(), data.z(), data.pitch(), data.yaw(), data.target_id(), data.data(), quantity, cost, balance, target_id2, this);
                }
        ));
    }

    @Override
    protected void postInit() throws SQLException {
        super.postInit();

        if (townyManager != null) townyManager.init();
    }

    /**
     * Returns true when the Towny plugin is installed, so its classes may be referenced safely.
     */
    static boolean isTownyPresent(PluginManager pluginManager) {
        return pluginManager != null && pluginManager.getPlugin("Towny") != null;
    }

    public TownyManager getTownyManager() {
        return townyManager;
    }

    public InvDiffManager getInvDiffManager() {
        return invDiffManager;
    }

    @Override
    protected void createTables(Connection connection) throws SQLException {
        if (invDiffManager != null) {
            invDiffManager.createTable(connection);
        }
        super.createTables(connection);
    }

    @Override
    protected void tickPuts(Connection connection, boolean force) {
        super.tickPuts(connection, force);
        if (invDiffManager != null) {
            invDiffManager.put(connection);
        }
    }

    @Override
    public void cleanup() {
        super.cleanup();
        if (invDiffManager != null) {
            invDiffManager.cleanup();
        }
        if (townyManager != null) {
            townyManager.cleanup();
        }
    }

    @Override
    protected boolean putPosEntry(PreparedStatement preparedStatement, DbEntry dbEntry, AtomicInteger i) throws SQLException {
        if (dbEntry instanceof PosEntry posEntry) {
            preparedStatement.setByte(i.getAndIncrement(), posEntry.getIncrement());
            return true;
        }
        return false;
    }

    @Override
    protected boolean putSingleItemEntry(PreparedStatement preparedStatement, DbEntry dbEntry, AtomicInteger i) throws SQLException, BusyException {
        if (dbEntry instanceof SingleItemEntry sientry && sientry.getItem() != null) {
            preparedStatement.setInt(i.getAndIncrement(), sientry.getQty());
            preparedStatement.setInt(i.getAndIncrement(), sientry.getDamage());
            return true;
        }
        return false;
    }

    @Override
    protected void putTransaction(PreparedStatement preparedStatement, DbEntry dbEntry, AtomicInteger i) throws SQLException, BusyException {
        if (!(dbEntry instanceof TransactionEntry transactionEntry)) return;

        preparedStatement.setShort(i.getAndIncrement(), transactionEntry.getQuantity());
        preparedStatement.setDouble(i.getAndIncrement(), transactionEntry.getCost());
        bindBalance(preparedStatement, i.getAndIncrement(), transactionEntry.getBalance());
        preparedStatement.setInt(i.getAndIncrement(), transactionEntry.getTargetId2());

    }

    /**
     * Binds a transaction balance, writing SQL NULL when no economy gave one.
     */
    static void bindBalance(PreparedStatement statement, int index, Double balance) throws SQLException {
        if (balance == null) {
            statement.setNull(index, Types.DECIMAL);
        } else {
            statement.setDouble(index, balance);
        }
    }

    /**
     * Reads the balance column of a transaction row; SQL NULL becomes null.
     */
    static Double readBalance(ResultSet rs) throws SQLException {
        double balance = rs.getDouble("balance");
        return rs.wasNull() ? null : balance;
    }

    @Override
    public DbEntry convertToTransactionEntryForMigration(DbEntry entry, EntryAction action, short quantity, double cost, double balance, int target_id2) throws SQLException, BusyException {
        return new TransactionEntry(entry.getTime(), entry.getUid(), action, entry.getState(), entry.getWorld(), entry.getX(), entry.getY(), entry.getZ(), 0, 0, entry.getTargetId(), "", quantity, cost, balance, target_id2, this);
    }
}
