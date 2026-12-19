package dev.heliosares.auxprotect.core.commands;

import dev.heliosares.auxprotect.adapters.message.ClickEvent;
import dev.heliosares.auxprotect.adapters.message.GenericBuilder;
import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.core.APPermission;
import dev.heliosares.auxprotect.core.Command;
import dev.heliosares.auxprotect.core.DumpUploader;
import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.core.TelemetryBuckets;
import dev.heliosares.auxprotect.database.Results;
import dev.heliosares.auxprotect.database.SQLManager;
import dev.heliosares.auxprotect.database.Table;
import dev.heliosares.auxprotect.exceptions.CommandException;
import dev.heliosares.auxprotect.exceptions.SyntaxException;
import dev.heliosares.auxprotect.utils.StackUtil;
import dev.heliosares.auxprotect.utils.TimeUtil;
import dev.kshl.kshlib.exceptions.BusyException;
import dev.kshl.kshlib.function.ConnectionFunction;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;

public class DumpCommand<S, P extends IAuxProtect, SA extends SenderAdapter<S, P>> extends Command<S, P, SA> {
    private static final String BUSY = "busy (no answer within 3 s)";
    private static final String SLOW = "slow (no answer within 3 s)";
    private static final String SKIPPED = "skipped (time limit)";
    /**
     * How long table counting may run before the rest are skipped; tests shorten it.
     */
    static long countTimeLimitMs = 10_000L;
    /**
     * Replaced by tests so no test reaches mclo.gs.
     */
    static DumpUploader uploader = new DumpUploader.McloGsUploader();
    /**
     * Replaced by tests to simulate slow or busy table counts.
     */
    static TableCounter counter = (sql, table) -> sql.countForDump(table);

    /**
     * Counts one table for the dump; tests replace it to simulate timeouts.
     */
    @FunctionalInterface
    interface TableCounter {
        SQLManager.DumpCount count(SQLManager sql, Table table) throws SQLException, BusyException;
    }

    public DumpCommand(P plugin) {
        super(plugin, "dump", APPermission.ADMIN, true, "stats");
    }

    /**
     * Builds the diagnostic dump; a full dump writes Plugin, Server, Database and Tables sections, then the detail sections.
     */
    public static String dump(IAuxProtect plugin, boolean simple, boolean chat, boolean config, boolean stats) throws Exception {
        StringBuilder trace = new StringBuilder();

        // A lock wait is almost always global: a deadlocked writer holds the single write lock, so
        // once one table cannot get the connection the rest cannot either. Mark them busy without
        // waiting again. A plain query timeout only affects the table that hit it, and a count loop
        // that runs long gives up on the remaining tables instead of running past the time limit.
        boolean mysql = plugin.getSqlManager().isMySQL();
        boolean stalled = false;
        long rowTotal = 0;
        int busyCount = 0;
        int slowCount = 0;
        int skippedCount = 0;
        ArrayList<String[]> counts = new ArrayList<>();
        int widest = 0;
        long countStart = System.nanoTime();
        for (Table table : Table.values()) {
            if (!table.exists(plugin)) {
                continue;
            }
            String[] arr;
            if (stalled) {
                busyCount++;
                arr = new String[]{table.toString(), BUSY};
            } else if (System.nanoTime() - countStart >= countTimeLimitMs * 1_000_000L) {
                skippedCount++;
                arr = new String[]{table.toString(), SKIPPED};
            } else {
                try {
                    SQLManager.DumpCount count = counter.count(plugin.getSqlManager(), table);
                    rowTotal += count.value();
                    arr = new String[]{table.toString(), (count.estimated() ? "~" : "") + count.value()};
                } catch (BusyException e) {
                    stalled = true;
                    busyCount++;
                    arr = new String[]{table.toString(), BUSY};
                } catch (SQLException e) {
                    if (e instanceof SQLTimeoutException || isTimeout(e)) {
                        slowCount++;
                        arr = new String[]{table.toString(), SLOW};
                    } else {
                        arr = new String[]{table.toString(), "error (" + e.getMessage() + ")"};
                    }
                }
            }
            int width = arr[0].length() + arr[1].length();
            if (width > widest) {
                widest = width;
            }
            counts.add(arr);
        }

        String latencyLine = null;
        if (mysql) {
            latencyLine = "Latency: " + (stalled ? "unavailable" : TelemetryBuckets.latencyLine(plugin.getSqlManager().measureLatency(10, 3000))) + "\n";
        }
        String key = plugin.getAPConfig().isDonor() ? "donor." + plugin.getAPConfig().getKeyHolder() : "none";
        String version = plugin.getPluginVersion() + (plugin.isPrivate() ? " PRIVATE" : "");
        String database = TelemetryBuckets.databaseServer(mysql, plugin.getSqlManager().getServerVersion()).label();
        String accessLine = null;
        double[] usage = plugin.getSqlManager().getUsageTimeRatios();
        if (usage != null) {
            Function<Double, String> format = DumpCommand::formatPercent;
            accessLine = String.format("Access 5s/1m/5m: %s/%s/%s", format.apply(usage[0]), format.apply(usage[1]), format.apply(usage[2]));
        }
        StringBuilder rowCount = new StringBuilder("Row count: ").append(mysql ? "~" : "").append(rowTotal);
        if (busyCount > 0) {
            rowCount.append(" (").append(busyCount).append(" tables busy)");
        }
        if (slowCount > 0) {
            rowCount.append(" (").append(slowCount).append(" tables slow)");
        }
        if (skippedCount > 0) {
            rowCount.append(" (").append(skippedCount).append(" tables skipped)");
        }
        rowCount.append("\n");

        if (stats) {
            trace.append("Plugin version: ").append(version).append("\n");
            trace.append("Key: ").append(key).append("\n");
            trace.append("Language: ").append(Language.getLocale()).append("\n");
            trace.append("DB version: ").append(plugin.getSqlManager().getVersion()).append("\n");
            trace.append("Database: ").append(database).append("\n");
            trace.append("Original DB version: ").append(plugin.getSqlManager().getOriginalVersion()).append("\n");
            if (latencyLine != null) {
                trace.append(latencyLine);
            }
            trace.append("Queued: ").append(plugin.queueSize()).append("\n");
            if (accessLine != null) {
                trace.append(accessLine).append("\n");
            }
            trace.append(rowCount);
            return redactSecrets(trace.toString().replaceAll("[\n ]*$", ""), secretValues(plugin));
        }

        trace.append("Generated: ");
        try {
            trace.append(java.time.ZonedDateTime.now().format(TimeUtil.entryTimeFormat));
        } catch (DateTimeException e) {
            trace.append("[ERR:").append(e.getMessage()).append("]");
        }
        trace.append(" (").append(System.currentTimeMillis()).append(")\n");

        heading(trace, "Plugin");
        trace.append("Version: ").append(version).append("\n");
        trace.append("Key: ").append(key).append("\n");
        trace.append("Language: ").append(Language.getLocale()).append("\n");
        trace.append("Connected: ");
        try {
            trace.append(Instant.ofEpochMilli(plugin.getSqlManager().getTimeConnected()).atZone(ZoneId.systemDefault()).format(TimeUtil.entryTimeFormat));
        } catch (DateTimeException e) {
            trace.append("[ERR:").append(e.getMessage()).append("]");
        }
        trace.append(" (").append(plugin.getSqlManager().getTimeConnected()).append(")\n");
        trace.append("Queued: ").append(plugin.queueSize()).append("\n");
        if (accessLine != null) {
            trace.append(accessLine).append("\n");
        }

        heading(trace, "Server");
        trace.append("Platform: ").append(plugin.getPlatform()).append("\n");
        trace.append("Server version: ").append(plugin.getPlatformVersion()).append("\n");
        trace.append("OS: ").append(System.getProperty("os.name")).append(" ")
                .append(System.getProperty("os.version")).append(" (")
                .append(System.getProperty("os.arch")).append(")\n");
        trace.append("Java: ").append(System.getProperty("java.vendor")).append(" ")
                .append(javaVersionForDump(System.getProperty("java.version"))).append("\n");

        heading(trace, "Database");
        trace.append("Database: ").append(database).append("\n");
        if (!mysql) {
            boolean size = false;
            try {
                File sqliteFile = plugin.getSqlManager().getSqliteFile();
                if (sqliteFile != null && sqliteFile.exists()) {
                    long bytes = Files.size(sqliteFile.toPath());
                    String formatted = bytes < 1024L * 1024L
                            ? (bytes / 1024L) + "KB"
                            : String.format(Locale.ROOT, "%.1fMB", bytes / 1024.0 / 1024.0);
                    trace.append("File size: ").append(formatted).append("\n");
                    size = true;
                }
            } catch (Exception ignored) {
            }
            if (!size) {
                trace.append("*No file\n");
            }
        }
        trace.append("Schema version: ").append(plugin.getSqlManager().getVersion())
                .append(" (originally ").append(plugin.getSqlManager().getOriginalVersion()).append(")\n");
        if (latencyLine != null) {
            trace.append(latencyLine);
        }
        trace.append(rowCount);
        if (chat && simple) {
            return redactSecrets(trace.toString().replaceAll("[\n ]*$", ""), secretValues(plugin));
        }

        if (!simple) {
            heading(trace, "Tables");
            for (String[] arr : counts) {
                StringBuilder pad = new StringBuilder();
                int width = arr[0].length() + arr[1].length();
                pad.append(".".repeat(Math.max(0, widest - width + 3)));
                trace.append("  ").append(arr[0]).append(pad).append(arr[1]).append("\n");
            }
        }

        boolean[] stalledRef = {stalled};
        if (mysql) {
            appendMysqlTableSizes(trace, plugin, stalledRef);
        }
        appendSchemaHistory(trace, plugin, stalledRef);
        appendIndexes(trace, plugin, stalledRef);
        appendQueues(trace, plugin);
        appendPlugins(trace, plugin);

        if (config) {
            heading(trace, "config.yml");
            try {
                String contents = dumpContents(plugin);
                trace.append(contents.startsWith("\n") ? contents.substring(1) : contents);
            } catch (Exception e) {
                trace.append("Error reading config.yml\n");
            }
        }

        heading(trace, "Error log");
        String errorLog = tailStackLog(plugin.getStackLog());
        trace.append(errorLog);
        if (!errorLog.isEmpty() && !errorLog.endsWith("\n")) {
            trace.append("\n");
        }

        if (!simple) {
            heading(trace, "Threads");
            trace.append(StackUtil.dumpThreadStack(l -> l.contains("auxprotect")));
            trace.append("\n");
        }

        File dumpdir = new File(plugin.getDataFolder(), "dump");
        if (!dumpdir.isDirectory() && !dumpdir.mkdirs()) {
            throw new IOException("Could not create dump directory " + dumpdir.getAbsolutePath());
        }
        File dump = dev.heliosares.auxprotect.utils.FileStamp.unique(dumpdir, "dump-",
                dev.heliosares.auxprotect.utils.FileStamp.format(System.currentTimeMillis(), ZoneId.systemDefault()), ".txt");
        Files.writeString(dump.toPath(), redactSecrets(trace.toString(), secretValues(plugin)), StandardCharsets.UTF_8);
        return dump.getAbsolutePath();
    }

    private static void heading(StringBuilder trace, String name) {
        trace.append("\n== ").append(name).append(" ==\n");
    }

    /**
     * Rewrites a four-part Java version so the upload service does not mask it as an IP address.
     */
    static String javaVersionForDump(String version) {
        if (version == null) {
            return "unknown";
        }
        java.util.regex.Matcher m = Pattern.compile("^(\\d+\\.\\d+\\.\\d+)\\.(\\d+)(.*)$").matcher(version);
        return m.matches() ? m.group(1) + " patch " + m.group(2) + m.group(3) : version;
    }

    private static boolean isTimeout(SQLException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLTimeoutException) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    private static void appendSchemaHistory(StringBuilder trace, IAuxProtect plugin, boolean[] stalled) {
        heading(trace, "Schema history");
        if (stalled[0]) {
            trace.append("  ").append(BUSY).append("\n");
            return;
        }
        try {
            List<String> rows = plugin.getSqlManager().execute((ConnectionFunction<List<String>>) connection -> {
                List<String> lines = new ArrayList<>();
                try (Statement statement = connection.createStatement()) {
                    statement.setQueryTimeout(3);
                    try (ResultSet rs = statement.executeQuery("SELECT time, version FROM "
                            + Table.AUXPROTECT_VERSION + " ORDER BY time ASC")) {
                        while (rs.next()) {
                            lines.add(Instant.ofEpochMilli(rs.getLong(1)).toString() + " v" + rs.getInt(2));
                        }
                    }
                }
                return lines;
            }, 3000L);
            for (String row : rows) {
                trace.append("  ").append(row).append("\n");
            }
        } catch (BusyException | SQLTimeoutException e) {
            stalled[0] = true;
            trace.append("  ").append(BUSY).append("\n");
        } catch (SQLException e) {
            if (isTimeout(e)) {
                stalled[0] = true;
                trace.append("  ").append(BUSY).append("\n");
            } else {
                trace.append("  error (").append(e.getMessage()).append(")\n");
            }
        }
    }

    private static void appendIndexes(StringBuilder trace, IAuxProtect plugin, boolean[] stalled) {
        heading(trace, "Indexes");
        for (Table table : Table.values()) {
            if (!table.hasAPEntries() || !table.exists(plugin)) {
                continue;
            }
            if (stalled[0]) {
                trace.append("  ").append(table).append(": ").append(BUSY).append("\n");
                continue;
            }
            try {
                Map<String, List<String>> indexes = plugin.getSqlManager().execute((ConnectionFunction<Map<String, List<String>>>) connection -> {
                    Map<String, List<String>> byName = new TreeMap<>();
                    try (ResultSet rs = connection.getMetaData().getIndexInfo(
                            connection.getCatalog(), null, table.toString(), false, true)) {
                        while (rs.next()) {
                            String name = rs.getString("INDEX_NAME");
                            if (name == null) {
                                continue;
                            }
                            byName.computeIfAbsent(name, k -> new ArrayList<>());
                            String column = rs.getString("COLUMN_NAME");
                            if (column != null) {
                                byName.get(name).add(column);
                            }
                        }
                    }
                    return byName;
                }, 3000L);
                if (indexes.isEmpty()) {
                    trace.append("  ").append(table).append(": none\n");
                } else {
                    for (Map.Entry<String, List<String>> entry : indexes.entrySet()) {
                        trace.append("  ").append(table).append(".").append(entry.getKey())
                                .append(" (").append(String.join(", ", entry.getValue())).append(")\n");
                    }
                }
            } catch (BusyException | SQLTimeoutException e) {
                stalled[0] = true;
                trace.append("  ").append(table).append(": ").append(BUSY).append("\n");
            } catch (SQLException e) {
                if (isTimeout(e)) {
                    stalled[0] = true;
                    trace.append("  ").append(table).append(": ").append(BUSY).append("\n");
                } else {
                    trace.append("  ").append(table).append(": error (").append(e.getMessage()).append(")\n");
                }
            }
        }
    }

    private static void appendMysqlTableSizes(StringBuilder trace, IAuxProtect plugin, boolean[] stalled) {
        heading(trace, "Table sizes");
        if (stalled[0]) {
            trace.append("  ").append(BUSY).append("\n");
            return;
        }
        try {
            Map<String, Long> sizes = plugin.getSqlManager().execute((ConnectionFunction<Map<String, Long>>) connection -> {
                Map<String, Long> byName = new HashMap<>();
                try (Statement statement = connection.createStatement()) {
                    statement.setQueryTimeout(3);
                    try (ResultSet rs = statement.executeQuery("SELECT TABLE_NAME,"
                            + " COALESCE(DATA_LENGTH, 0) + COALESCE(INDEX_LENGTH, 0)"
                            + " FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE()")) {
                        while (rs.next()) {
                            byName.put(rs.getString(1), rs.getLong(2));
                        }
                    }
                }
                return byName;
            }, 3000L);
            boolean any = false;
            for (Table table : Table.values()) {
                Long bytes = sizes.get(table.toString());
                if (bytes == null) {
                    continue;
                }
                any = true;
                trace.append("  ").append(table).append(": ")
                        .append(String.format(Locale.ROOT, "%.1fMB", bytes / 1024.0 / 1024.0)).append("\n");
            }
            if (!any) {
                trace.append("  none\n");
            }
        } catch (BusyException | SQLTimeoutException e) {
            stalled[0] = true;
            trace.append("  ").append(BUSY).append("\n");
        } catch (SQLException e) {
            if (isTimeout(e)) {
                stalled[0] = true;
                trace.append("  ").append(BUSY).append("\n");
            } else {
                trace.append("  error (").append(e.getMessage()).append(")\n");
            }
        }
    }

    private static void appendQueues(StringBuilder trace, IAuxProtect plugin) {
        heading(trace, "Queues");
        for (Table table : Table.values()) {
            int size = table.getQueueSize();
            if (size > 0) {
                trace.append("  ").append(table).append(": ").append(size).append("\n");
            }
        }
        trace.append("  Total: ").append(plugin.queueSize()).append("\n");
    }

    private static void appendPlugins(StringBuilder trace, IAuxProtect plugin) {
        heading(trace, "Plugins");
        List<String> plugins = new ArrayList<>(plugin.getPluginList());
        Collections.sort(plugins);
        for (String line : plugins) {
            trace.append("  ").append(line).append("\n");
        }
    }

    /**
     * Removes secrets from a finished dump: configured values, JDBC and server URLs, and user@host
     * pairs that MySQL errors and connection strings contain.
     */
    static String redactSecrets(String report, Collection<String> secretValues) {
        String out = report;
        for (String value : secretValues) {
            if (isSecretValue(value)) {
                out = out.replaceAll("(?<![A-Za-z0-9_])" + Pattern.quote(value) + "(?![A-Za-z0-9_])", "REDACTED");
            }
        }
        out = out.replaceAll("jdbc:[^\\s'\"]+", "jdbc:REDACTED");
        out = out.replaceAll("(?i)\\b(mysql|mariadb)://[^\\s'\"]+", "$1://REDACTED");
        out = out.replaceAll("'[^'\\s]+'@'[^'\\s]+'", "'REDACTED'@'REDACTED'");
        out = out.replaceAll("\\b[A-Za-z0-9._%+-]+@(?:localhost|[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+)\\b", "REDACTED@REDACTED");
        return out;
    }

    private static boolean isSecretValue(String value) {
        if (value == null || value.length() < 3) {
            return false;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.equals("true") || lower.equals("false")) {
            return false;
        }
        return !value.matches("-?\\d+(\\.\\d+)?");
    }

    /**
     * Collects the configured values whose key marks them secret, so they can be redacted.
     */
    private static Collection<String> secretValues(IAuxProtect plugin) {
        List<String> values = new ArrayList<>();
        collectSecretValues(plugin, "", values);
        return values;
    }

    private static void collectSecretValues(IAuxProtect plugin, String parent, List<String> out) {
        if (!mysqlInUse(plugin) && parent.split("\\.", 2)[0].equalsIgnoreCase("MySQL")) {
            return;
        }
        if (parent.isEmpty()) {
            for (String key : plugin.getAPConfig().getConfig().getData().keySet()) {
                if (!key.isEmpty()) {
                    collectSecretValues(plugin, key, out);
                }
            }
            return;
        }
        if (plugin.getAPConfig().getConfig().getSection(parent).isPresent()) {
            for (String key : plugin.getAPConfig().getConfig().getSection(parent).get().getKeys(false)) {
                if (!key.isEmpty()) {
                    collectSecretValues(plugin, parent + "." + key, out);
                }
            }
            return;
        }
        if (shouldRedact(parent)) {
            Object value = plugin.getAPConfig().getConfig().get(parent);
            if (value != null && !isShippedPlaceholder(value.toString())) {
                out.add(value.toString());
            }
        }
    }

    private static boolean mysqlInUse(IAuxProtect plugin) {
        return String.valueOf(plugin.getAPConfig().getConfig().get("MySQL.use")).equalsIgnoreCase("true");
    }

    private static boolean isShippedPlaceholder(String value) {
        return value.equalsIgnoreCase("localhost") || value.equalsIgnoreCase("database")
                || value.equalsIgnoreCase("username") || value.equalsIgnoreCase("password");
    }

    private static String tailStackLog(String stackLog) {
        if (stackLog == null || stackLog.isEmpty()) {
            return "";
        }
        String[] lines = stackLog.split("\\R", -1);
        int count = lines.length;
        if (count > 0 && lines[count - 1].isEmpty()) {
            count--;
        }
        if (count <= 500) {
            return stackLog;
        }
        return "(" + (count - 500) + " earlier lines omitted)\n"
                + String.join("\n", Arrays.copyOfRange(lines, count - 500, count));
    }

    private static boolean shouldRedact(String path) {
        for (String segment : path.split("\\.")) {
            String lower = segment.toLowerCase(Locale.ROOT);
            if (lower.contains("mysql") || lower.contains("passw") || lower.contains("password")
                    || lower.contains("user") || lower.contains("host") || lower.contains("token")
                    || lower.contains("secret")) {
                return true;
            }
        }
        return false;
    }

    private static String dumpContents(IAuxProtect plugin) {
        return dumpContents(plugin, "", 0);
    }

    private static String dumpContents(IAuxProtect plugin, String parent, int depth) {
        StringBuilder build = new StringBuilder();
        if (!parent.isEmpty()) {
            build.append(" ".repeat(Math.max(0, depth)));
            build.append(parent.substring(parent.lastIndexOf(".") + 1)).append(": ");
            if (shouldRedact(parent)) {
                build.append("REDACTED\n");
                return build.toString();
            }
        }
        if (parent.isEmpty()) {
            build.append("\n");
            for (String key : plugin.getAPConfig().getConfig().getData().keySet()) {
                if (key.isEmpty()) {
                    continue;
                }
                build.append(dumpContents(plugin, key, depth + 2));
            }
            return build.toString();
        }
        if (plugin.getAPConfig().getConfig().getSection(parent).isPresent()) {
            build.append("\n");
            for (String key : plugin.getAPConfig().getConfig().getSection(parent).get().getKeys(false)) {
                if (key.isEmpty()) {
                    continue;
                }
                build.append(dumpContents(plugin, parent + "." + key, depth + 2));
            }
        } else {
            Object value = plugin.getAPConfig().getConfig().get(parent);
            if (value instanceof java.util.Optional<?> optional) {
                value = optional.orElse(null);
            }
            build.append(value == null ? "" : String.valueOf(value)).append("\n");
        }
        return build.toString();
    }

    @Override
    public void onCommand(SA sender, String label, String[] args) throws CommandException {
        boolean simple = false;
        boolean chat = false;
        boolean config = false;
        boolean upload = false;
        boolean stats = args[0].equalsIgnoreCase("stats");
        if (!stats) {
            for (int i = 1; i < args.length; i++) {
                switch (args[i].toLowerCase()) {
                    case "chat" -> chat = true;
                    case "simple" -> simple = true;
                    case "config" -> config = true;
                    case "upload" -> upload = true;
                    default -> throw new SyntaxException();
                }
            }
            sender.sendMessageRaw("&aBuilding trace...");
        }
        try {
            String result = dump(plugin, simple, chat, config, stats);
            if (stats || (chat && simple)) {
                sender.sendMessageRaw("&a" + result);
                if (upload) {
                    sendUploadResult(sender, result, null);
                }
            } else {
                String path = result;
                if (!upload) {
                    sendDumpPath(sender, path);
                }
                if (upload) {
                    try {
                        String content = Files.readString(new File(path).toPath(), StandardCharsets.UTF_8);
                        sendUploadResult(sender, content, path);
                    } catch (IOException e) {
                        sender.sendMessageRaw("&cUpload failed (" + e.getMessage() + "); the dump is saved at " + path);
                    }
                }
            }
        } catch (Exception e) {
            plugin.print(e);
            sender.sendLang(Language.L.ERROR);
        }
        if (config) {
            sender.sendMessageRaw("&cWARNING! &eThis contains the contents of config.yml. Please ensure all &cMySQL passwords &ewere properly removed before sharing.");
        }
    }

    private void sendDumpPath(SA sender, String path) {
        if (sender.isConsole()) {
            sender.sendMessageRaw("&a" + path);
            return;
        }
        new GenericBuilder(plugin).append("&a" + path)
                .hover(Results.clickToCopyHoverEvent)
                .click(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, path))
                .send(sender);
    }

    private void sendUploadResult(SA sender, String content, String path) {
        String url;
        try {
            url = uploader.upload(content);
        } catch (IOException e) {
            sender.sendMessageRaw("&cUpload failed (" + e.getMessage() + ")"
                    + (path == null ? "" : "; the dump is saved at " + path));
            return;
        }
        if (sender.isConsole() || path == null) {
            sender.sendMessageRaw("&aUploaded: " + url);
            if (path != null) {
                sendDumpPath(sender, path);
            }
            return;
        }
        new GenericBuilder(plugin).append("&aUploaded: ")
                .append(url).hover(url)
                .click(new ClickEvent(ClickEvent.Action.OPEN_URL, url))
                .send(sender);
        sendDumpPath(sender, path);
    }

    @Override
    public boolean exists() {
        return true;
    }

    @Override
    public List<String> onTabComplete(SA sender, String label, String[] args) {
        List<String> out = new ArrayList<>();
        out.add("simple");
        out.add("chat");
//        out.add("file");
        out.add("config");
        out.add("upload");
        return out;
    }

    /**
     * Formats a 0..1 ratio as a percentage with at most one decimal, always using '.' as separator.
     */
    static String formatPercent(double ratio) {
        String out = new DecimalFormat("#.0", DecimalFormatSymbols.getInstance(Locale.ROOT)).format(ratio * 100);
        if (out.startsWith(".")) out = "0" + out;
        else if (out.startsWith("-.")) out = "-0" + out.substring(1);
        out = out.replaceFirst("\\.?0+$", "");
        return out + "%";
    }
}
