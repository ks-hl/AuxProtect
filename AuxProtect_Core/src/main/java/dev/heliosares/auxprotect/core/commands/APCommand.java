package dev.heliosares.auxprotect.core.commands;

import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.core.APPermission;
import dev.heliosares.auxprotect.core.Command;
import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.database.MigrationManager;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.transfer.TransferCommandParser;
import dev.heliosares.auxprotect.database.transfer.TransferProgress;
import dev.heliosares.auxprotect.database.transfer.TransferService;
import dev.heliosares.auxprotect.exceptions.CommandException;
import dev.heliosares.auxprotect.exceptions.NotPlayerException;
import dev.heliosares.auxprotect.exceptions.PlatformException;
import dev.heliosares.auxprotect.exceptions.SyntaxException;
import dev.heliosares.auxprotect.utils.yaml.ConfigSyntaxException;
import dev.kshl.kshlib.function.ConnectionFunction;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class APCommand<S, P extends IAuxProtect, SA extends SenderAdapter<S, P>> extends Command<S, P, SA> {

    protected final Map<String, Command<S, P, SA>> commands = new HashMap<>();

    public APCommand(P plugin, String label, String... aliases) {
        super(plugin, label, APPermission.NONE, false, aliases);

        add(new LookupCommand<>(plugin));
        add(new PurgeCommand<>(plugin));
        add(new HelpCommand<>(plugin, Collections.unmodifiableCollection(commands.values())));
        add(new SQLCommand<>(plugin));
        add(new TimeCommand<>(plugin));
        add(new DumpCommand<>(plugin));
        add(new PlaytimeCommand<>(plugin));
        add(new DismissUpdateCommand<S, P, SA>(plugin).setTabComplete(false));
    }

    public void add(Command<S, P, SA> command) {
        commands.put(command.getLabel(), command);
    }

    public static List<String> tabCompletePlayerAndTime(IAuxProtect plugin, SenderAdapter<?, ?> sender, String[] args) {
        if (args.length == 2) {
            return new ArrayList<>(allPlayers(plugin, true));
        } else if (args.length == 3) {
            String currentArg = args[args.length - 1];
            if (APPermission.INV.hasPermission(sender)) {
                List<String> out = new ArrayList<>();
                if (currentArg.isEmpty()) {
                    for (int i = 1; i <= 10; i++) out.add(String.valueOf(i));
                } else if (currentArg.matches("\\d+")) {
                    out.add(currentArg + "ms");
                    out.add(currentArg + "s");
                    out.add(currentArg + "m");
                    out.add(currentArg + "h");
                    out.add(currentArg + "d");
                    out.add(currentArg + "w");
                }
                return out;
            }
        }
        return null;
    }

    public static Set<String> allPlayers(IAuxProtect plugin, boolean cache) {
        Set<String> out = new HashSet<>(plugin.listPlayers());
        if (cache) {
            out.addAll(plugin.getSqlManager().getUserManager().getCachedUsernames());
        }
        return out;
    }

    private void tellSyntaxError(SA sender, ConfigSyntaxException e) {
        String msg = e.getMessage() + ".";
        if (!sender.isConsole()) sender.sendMessageRaw(msg);
        plugin.warning(msg);
    }

    @Override
    public void onCommand(SA sender, String label, String[] args) {
        if (args.length > 0) {
            boolean match = false;
            for (Command<S, P, SA> c : commands.values()) {
                if (!c.exists() || !c.matches(args[0])) {
                    continue;
                }
                match = true;
                if (c.hasPermission(sender)) {
                    Runnable run = () -> {
                        try {
                            c.onCommand(sender, label, args);
                        } catch (PlatformException ignored) {
                        } catch (NotPlayerException e) {
                            sender.sendLang(Language.L.NOTPLAYERERROR);
                        } catch (SyntaxException e) {
                            sender.sendLang(Language.L.INVALID_SYNTAX);
                            List<String> help = HelpCommand.getHelpFor(c.getLabel());
                            if (help != null) {
                                for (String helpLine : help) {
                                    sender.sendMessageRaw(helpLine);
                                }
                            }
                        } catch (CommandException e) {
                            if (e.getMessage() != null) {
                                sender.sendMessageRaw(e.getMessage());
                            } else {
                                sender.sendLang(Language.L.ERROR);
                            }
                        } catch (Throwable t) {
                            sender.sendLang(Language.L.ERROR);
                            plugin.print(t);
                        }
                    };
                    if (c.isAsync()) plugin.runAsync(run);
                    else run.run();
                } else {
                    sender.sendLang(Language.L.NO_PERMISSION);
                }
                break;
            }
            if (match) {
                return;
            }
            if (args[0].equalsIgnoreCase("debug")) {
                if (!APPermission.ADMIN.hasPermission(sender)) {
                    sender.sendLang(Language.L.NO_PERMISSION);
                    return;
                }
                int verbosity = -1;
                if (args.length == 2) {
                    try {
                        verbosity = Integer.parseInt(args[1]);
                    } catch (NumberFormatException ignored) {
                    }
                    if (verbosity < 0 || verbosity > 5) {
                        sender.sendMessageRaw("&cInvalid verbosity level. /ap debug [0-5]"); // TODO lang
                        return;
                    }
                } else {
                    if (plugin.getAPConfig().getDebug() > 0) {
                        verbosity = 0;
                    } else {
                        verbosity = 1;
                    }
                }
                try {
                    plugin.getAPConfig().setDebug(verbosity);
                } catch (ConfigSyntaxException e) {
                    tellSyntaxError(sender, e);
                    return;
                } catch (IOException e) {
                    sender.sendLang(Language.L.ERROR);
                    plugin.print(e);
                    return;
                }
                sender.sendMessageRaw("Debug " + (verbosity > 0 ? "&aenabled. &7Level: " + verbosity : "&cdisabled."));
                return;
            } else if (args[0].equalsIgnoreCase("info")) {
                sendInfo(sender);
                return;
            } else if (args[0].equalsIgnoreCase("reload")) {
                if (!APPermission.ADMIN.hasPermission(sender)) {
                    sender.sendLang(Language.L.NO_PERMISSION);
                    return;
                }
                try {
                    plugin.getAPConfig().reload();
                } catch (ConfigSyntaxException e) {
                    tellSyntaxError(sender, e);
                    return;
                } catch (IOException e) {
                    plugin.print(e);
                    sender.sendLang(Language.L.ERROR);
                    return;
                }
                sender.sendLang(Language.L.COMMAND__AP__CONFIG_RELOADED);
                try {
                    Language.load(plugin);
                    String msg = Language.L.COMMAND__AP__LANG_RELOADED.translate(Language.getLocale());
                    if (!sender.isConsole()) sender.sendMessageRaw(msg);
                    plugin.info(msg);
                } catch (FileNotFoundException e) {
                    String msg = Language.L.COMMAND__AP__LANG_NOT_FOUND.translate("lang/" + Language.getLocale() + ".yml");
                    if (!sender.isConsole()) sender.sendMessageRaw(msg);
                    plugin.info(msg);
                } catch (IOException e) {
                    sender.sendLang(Language.L.ERROR);
                    plugin.print(e);
                }
                return;
            } else if (args[0].equalsIgnoreCase("backup")) {
                if (!APPermission.SQL.hasPermission(sender) || !sender.isConsole()) {
                    sender.sendLang(Language.L.NO_PERMISSION);
                    return;
                }
                if (plugin.getSqlManager().isMySQL()) {
                    sender.sendLang(Language.L.BACKUP_SQLITEONLY);
                    return;
                }
                plugin.runAsync(() -> {
                    String backup = null;
                    try {
                        backup = plugin.getSqlManager().execute((ConnectionFunction<String>) connection -> plugin.getSqlManager().backup(connection), 30000L);
                    } catch (Exception e) {
                        plugin.print(e);
                    }
                    if (backup == null) {
                        sender.sendMessageRaw("&cBackup failed; see the console for the reason.");
                        return;
                    }
                    sender.sendLang(Language.L.COMMAND__AP__BACKUP_CREATED, backup);
                });
                return;
            } else if (args[0].equalsIgnoreCase("export") || args[0].equalsIgnoreCase("import")) {
                boolean importing = args[0].equalsIgnoreCase("import");
                if (!APPermission.SQL.hasPermission(sender) || !sender.isConsole()) {
                    sender.sendLang(Language.L.NO_PERMISSION);
                    return;
                }
                SQLManager sql = plugin.getSqlManager();
                if (sql == null || !sql.isMySQL()) {
                    sender.sendLang(Language.L.TRANSFER_MYSQLONLY);
                    return;
                }
                String subcommand = args[0].toLowerCase(Locale.ROOT);
                String usage = "/" + plugin.getCommandAlias() + " " + subcommand + " <filename> [-confirm]";
                TransferCommandParser.Parsed parsed = TransferCommandParser.parse(args);
                if (!parsed.ok()) {
                    sender.sendLang(Language.L.COMMAND__AP__TRANSFER_USAGE, usage);
                    return;
                }
                String command = "/" + plugin.getCommandAlias() + " " + subcommand + " " + parsed.file() + " -confirm";
                String action = subcommand;
                plugin.runAsync(() -> {
                    sender.sendLang(Language.L.COMMAND__AP__TRANSFER_STARTED, action, parsed.file());
                    TransferService.TransferResult result;
                    try {
                        TransferService service = new TransferService(plugin);
                        TransferProgress.Sink sink = (done, total, percent, table) -> sender.sendLang(
                                Language.L.COMMAND__AP__TRANSFER_PROGRESS, importing ? "Import" : "Export",
                                String.format(Locale.ROOT, "%,d", done), String.format(Locale.ROOT, "%,d", total),
                                percent, table);
                        result = importing
                                ? service.importFile(parsed.file(), parsed.confirm(), sink)
                                : service.export(parsed.file(), parsed.confirm(), sink);
                    } catch (Throwable e) {
                        plugin.print(e);
                        sender.sendLang(Language.L.COMMAND__AP__TRANSFER_FAILED,
                                e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                        return;
                    }
                    switch (result.getStatus()) {
                        case OK -> {
                            for (Map.Entry<String, Long> row : result.getRows().entrySet()) {
                                sender.sendLang(Language.L.COMMAND__AP__TRANSFER_TABLE, row.getKey(), row.getValue());
                            }
                            sender.sendLang(Language.L.COMMAND__AP__TRANSFER_DONE, action, parsed.file(),
                                    result.getRows().size(), result.getTotalRows());
                            if (!result.getSkipped().isEmpty()) {
                                sender.sendLang(Language.L.COMMAND__AP__TRANSFER_SKIPPED,
                                        String.join(", ", result.getSkipped()));
                            }
                            if (result.getMerged() > 0) {
                                sender.sendLang(Language.L.COMMAND__AP__TRANSFER_MERGED, result.getMerged());
                            }
                        }
                        case NOT_MYSQL -> sender.sendLang(Language.L.TRANSFER_MYSQLONLY);
                        case NOT_CONNECTED -> sender.sendLang(Language.L.COMMAND__AP__TRANSFER_NOTCONNECTED);
                        case BUSY -> sender.sendLang(Language.L.COMMAND__AP__TRANSFER_BUSY);
                        case BAD_NAME -> sender.sendLang(Language.L.COMMAND__AP__TRANSFER_BADNAME);
                        case FILE_EXISTS -> sender.sendLang(Language.L.COMMAND__AP__EXPORT_EXISTS,
                                parsed.file(), command);
                        case FILE_MISSING -> sender.sendLang(Language.L.COMMAND__AP__IMPORT_MISSING, parsed.file());
                        case NOT_AUXPROTECT_DB -> sender.sendLang(Language.L.COMMAND__AP__IMPORT_NOTDB);
                        case VERSION_MISMATCH -> sender.sendLang(Language.L.COMMAND__AP__IMPORT_VERSION,
                                result.getFileVersion(), MigrationManager.TARGET_DB_VERSION);
                        case DATA_EXISTS -> sender.sendLang(Language.L.COMMAND__AP__IMPORT_EXISTS, command);
                        case FAILED -> sender.sendLang(Language.L.COMMAND__AP__TRANSFER_FAILED, result.getDetail());
                    }
                });
                return;
            } else {
                sender.sendLang(Language.L.UNKNOWN_SUBCOMMAND);
                return;
            }
        }
        sendInfo(sender);
        if (APPermission.HELP.hasPermission(sender)) {
            sender.sendLang(Language.L.COMMAND__AP__HELP);
        }
    }

    private void sendInfo(SA sender) {
        sender.sendMessageRaw("&9AuxProtect"
                + (APPermission.ADMIN.hasPermission(sender) ? (" &7v" + plugin.getPluginVersion()) : ""));
        sender.sendMessageRaw("&7" + Language.L.COMMAND__AP__DEVELOPED_BY.translate() + " &9Heliosares");
        if (APPermission.ADMIN.hasPermission(sender)) {
            sender.sendMessageRaw("&7&ohttps://github.com/ks-hl/AuxProtect");
        }
    }

    @Override
    public boolean exists() {
        return true;
    }

    @Override
    public List<String> onTabComplete(SA sender, String label, String[] args) {
        List<String> out = new ArrayList<>();
        String currentArg = args[args.length - 1];

        if (args.length == 1) {
            out.add("info");
            if (APPermission.ADMIN.hasPermission(sender)) {
                out.add("debug");
                out.add("reload");
                out.add("stats");
                if (sender.isConsole()) {
                    out.add("sqli");
                    out.add("sqlu");
                }
            }
            if (APPermission.SQL.hasPermission(sender) && sender.isConsole()) {
                out.add("export");
                out.add("import");
            }
        }

        if (args.length >= 2 && args.length <= 3
                && (args[0].equalsIgnoreCase("export") || args[0].equalsIgnoreCase("import"))
                && APPermission.SQL.hasPermission(sender) && sender.isConsole()) {
            if (args.length == 3) {
                out.add("-confirm");
            } else if (args[0].equalsIgnoreCase("import")) {
                File[] files = new File(plugin.getDataFolder(), "database").listFiles();
                if (files != null) {
                    for (File file : files) {
                        String name = file.getName();
                        if (file.isFile() && (name.endsWith(".db") || name.endsWith(".sqlite"))) {
                            out.add(name);
                        }
                    }
                }
            }
        }

        for (Command<S, P, SA> c : commands.values()) {
            if (!c.exists() || (!c.matches(args[0]) && args.length > 1) || !c.doTabComplete()) {
                continue;
            }
            if (c.hasPermission(sender)) {
                if (args.length == 1) {
                    out.add(c.getLabel());
                } else {
                    Collection<String> add = (c.onTabComplete(sender, label, args));
                    if (add != null) {
                        out.addAll(add);
                    }
                }
            }
        }
        final String currentArg_ = currentArg.toLowerCase(Locale.ROOT);
        return out.stream().filter((s) -> s.toLowerCase(Locale.ROOT).startsWith(currentArg_)).collect(Collectors.toList());
    }
}
