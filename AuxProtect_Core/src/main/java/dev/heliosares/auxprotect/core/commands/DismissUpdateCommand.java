package dev.heliosares.auxprotect.core.commands;

import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.core.APPermission;
import dev.heliosares.auxprotect.core.Command;
import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.database.SQLUserManager;
import dev.heliosares.auxprotect.exceptions.CommandException;
import dev.heliosares.auxprotect.exceptions.NotPlayerException;
import dev.heliosares.auxprotect.exceptions.SyntaxException;
import dev.kshl.kshlib.exceptions.BusyException;

import java.sql.SQLException;
import java.util.List;
import java.util.regex.Pattern;

/**
 * /ap dismissupdate &lt;version&gt;: the update notice's Dismiss button; hides that version's notice for this admin.
 */
public class DismissUpdateCommand<S, P extends IAuxProtect, SA extends SenderAdapter<S, P>> extends Command<S, P, SA> {
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9._+-]+");

    /**
     * Not async: the sender and argument checks answer on the calling thread, so an RCON console gets its reply
     * before the connection closes; only the database write runs off-thread.
     */
    public DismissUpdateCommand(P plugin) {
        super(plugin, "dismissupdate", APPermission.ADMIN, false);
    }

    @Override
    public void onCommand(SA sender, String label, String[] args) throws CommandException {
        if (sender.isConsole()) {
            throw new NotPlayerException();
        }
        if (args.length != 2 || args[1].length() > 64 || !VERSION.matcher(args[1]).matches()) {
            throw new SyntaxException();
        }
        String version = args[1];
        plugin.runAsync(() -> {
            try {
                SQLUserManager users = plugin.getSqlManager().getUserManager();
                int uid = users.getUID("$" + sender.getUniqueId(), true);
                users.setSetting(uid, SQLUserManager.SETTING_UPDATE_DISMISSED, version);
            } catch (SQLException | BusyException e) {
                plugin.print(e);
                sender.sendLang(Language.L.ERROR);
                return;
            }
            sender.sendLang(Language.L.UPDATE_DISMISSED, version);
        });
    }

    @Override
    public List<String> onTabComplete(SA sender, String label, String[] args) {
        return List.of();
    }

    @Override
    public boolean exists() {
        return true;
    }
}
