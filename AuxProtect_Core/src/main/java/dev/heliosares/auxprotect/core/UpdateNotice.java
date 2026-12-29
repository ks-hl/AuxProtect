package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.adapters.message.ClickEvent;
import dev.heliosares.auxprotect.adapters.message.GenericBuilder;
import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.database.SQLUserManager;
import dev.heliosares.auxprotect.utils.UpdateChecker;
import dev.kshl.kshlib.exceptions.BusyException;

import java.sql.SQLException;
import java.util.UUID;

/**
 * The update notice shown to admins, with a button that hides one version for that admin.
 */
public final class UpdateNotice {
    private UpdateNotice() {
    }

    /**
     * Whether the player dismissed the notice for exactly this version; a player AuxProtect has never seen has not.
     */
    public static boolean isDismissed(IAuxProtect plugin, UUID uuid, String version) throws SQLException, BusyException {
        SQLUserManager users = plugin.getSqlManager().getUserManager();
        int uid = users.getUID("$" + uuid, false);
        if (uid <= 0) return false;
        return version.equals(users.getSetting(uid, SQLUserManager.SETTING_UPDATE_DISMISSED));
    }

    /**
     * Sends the notice: plain text to the console, a clickable notice with a Dismiss button to a player.
     */
    public static void send(IAuxProtect plugin, SenderAdapter<?, ?> sender, String currentVersion, UpdateChecker.Update update) {
        if (sender.isConsole()) {
            sender.sendLang(Language.L.UPDATE, currentVersion, update.version(), update.url());
            return;
        }
        GenericBuilder builder = new GenericBuilder(plugin);
        builder.append(Language.L.UPDATE.translate(currentVersion, update.version(), update.url()))
                .event(new ClickEvent(ClickEvent.Action.OPEN_URL, update.url()));
        builder.newLine();
        builder.append(Language.L.UPDATE_DISMISS_BUTTON.translate())
                .event(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/" + plugin.getCommandPrefix() + " dismissupdate " + update.version()))
                .hover(Language.L.UPDATE_DISMISS_HOVER.translate());
        builder.send(sender);
    }
}
