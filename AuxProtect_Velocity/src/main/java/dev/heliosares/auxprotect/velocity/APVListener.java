package dev.heliosares.auxprotect.velocity;

import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import dev.heliosares.auxprotect.adapters.sender.VelocitySenderAdapter;
import dev.heliosares.auxprotect.core.APPermission;
import dev.heliosares.auxprotect.core.commands.LookupCommand;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.utils.CommandRedaction;
import dev.heliosares.auxprotect.velocity.events.APCommandLoggedEvent;
import dev.kshl.kshlib.exceptions.BusyException;

import java.sql.SQLException;
import java.util.concurrent.TimeUnit;

public class APVListener {
    private final AuxProtectVelocity plugin;

    public APVListener(AuxProtectVelocity plugin) {
        this.plugin = plugin;
    }

    @Subscribe(order = PostOrder.LAST)
    public void onChatEvent(PlayerChatEvent e) {
        if (!e.getResult().isAllowed()) return;
        if (plugin.isDefaultChatLogging()) {
            plugin.add(new DbEntry(AuxProtectVelocity.getLabel(e.getPlayer()), EntryAction.CHAT, false, "", e.getMessage().trim()));
        }
    }

    @Subscribe(order = PostOrder.LAST)
    public void on(CommandExecuteEvent e) {
        // A command forwarded to the backend reports isAllowed() false but still runs; only a denied one is skipped.
        if (!e.getResult().isAllowed() && !e.getResult().isForwardToServer()) return;
        String command = CommandRedaction.redact("/" + e.getCommand().trim(), plugin.getAPConfig().getHiddenCommandArguments());
        plugin.getProxy().getEventManager().fire(new APCommandLoggedEvent(e.getCommandSource(), command)).thenAccept(result -> {
            if (!result.getResult().isAllowed()) return;

            plugin.add(new DbEntry(AuxProtectVelocity.getLabel(result.getCommandSource()), EntryAction.COMMAND, false, result.getCommand(), ""));
        });
    }

    @Subscribe
    public void onServerKickEvent(KickedFromServerEvent e) {
        plugin.add(new DbEntry(AuxProtectVelocity.getLabel(e.getPlayer()), EntryAction.KICK, false, e.getServer().getServerInfo().getName(), e.getServerKickReason().map(AuxProtectVelocity::toString).orElse("")));
        plugin.removeOfflineAPPlayers(e.getPlayer().getUniqueId());
    }

    @Subscribe
    public void onLoginEvent(LoginEvent e) {
        String ip_ = e.getPlayer().getRemoteAddress().getAddress().toString();
        if (ip_.startsWith("/")) {
            ip_ = ip_.substring(1);
        }

        final String ip = ip_;

        final java.util.UUID loginUuid = e.getPlayer().getUniqueId();
        final String loginName = e.getPlayer().getUsername();
        SQLManager sql = plugin.getSqlManager();
        if (sql != null) sql.runWhenReady(() -> {
            try {
                sql.getUserManager().updateUsernameAndIP(loginUuid, loginName, ip);
            } catch (BusyException ex) {
                plugin.warning("Database Busy: Unable to update username/ip for " + loginName + ", this may cause issues with lookups but will resolve when they relog and the database is not busy.");
            } catch (SQLException ex) {
                plugin.print(ex);
            }
        });
        String target = "";
        if (plugin.getAPConfig().isSessionLogIP()) target = ip;

        plugin.add(new DbEntry(AuxProtectVelocity.getLabel(e.getPlayer().getUniqueId()), EntryAction.SESSION, true, target, e.getResult().isAllowed() ? "" : "CANCELLED"));

        if (!e.getResult().isAllowed()) {
            plugin.add(new DbEntry(AuxProtectVelocity.getLabel(e.getPlayer()), EntryAction.KICK, false, "", e.getResult().getReasonComponent().map(AuxProtectVelocity::toString).orElse("")));
            plugin.add(new DbEntry(AuxProtectVelocity.getLabel(e.getPlayer()), EntryAction.SESSION, false, "", ""));
            plugin.removeOfflineAPPlayers(e.getPlayer().getUniqueId());
        }
    }

    @Subscribe
    public void onPostLogin(PostLoginEvent e) {
        if (plugin.update == null) return;
        VelocitySenderAdapter sender = new VelocitySenderAdapter(plugin, e.getPlayer());
        if (!APPermission.ADMIN.hasPermission(sender)) return;
        plugin.getProxy().getScheduler().buildTask(plugin, () -> {
            if (e.getPlayer().isActive()) plugin.tellAboutUpdate(sender);
        }).delay(1, TimeUnit.SECONDS).schedule();
    }

    @Subscribe(order = PostOrder.LATE)
    public void onServerConnectedEvent(ServerConnectedEvent e) {
        plugin.add(new DbEntry(AuxProtectVelocity.getLabel(e.getPlayer()), EntryAction.CONNECT, false, e.getServer().getServerInfo().getName(), ""));
    }

    @Subscribe
    public void onPlayerDisconnectEvent(DisconnectEvent e) {
        // A refused second login of someone who is still online: a logout row would end that session.
        if (e.getLoginStatus() == DisconnectEvent.LoginStatus.CONFLICTING_LOGIN) return;
        plugin.add(new DbEntry(AuxProtectVelocity.getLabel(e.getPlayer()), EntryAction.SESSION, false, "", ""));
        plugin.removeOfflineAPPlayers(e.getPlayer().getUniqueId());
        LookupCommand.forgetResults(e.getPlayer().getUniqueId());
    }

}
