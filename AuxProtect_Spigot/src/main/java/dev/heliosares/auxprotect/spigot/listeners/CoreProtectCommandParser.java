package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.database.EntryAction;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Turns one CoreProtect command line into the rollback or restore row it should log.
 */
final class CoreProtectCommandParser {
    static final String ROLLBACK_PERMISSION = "coreprotect.rollback";
    static final String RESTORE_PERMISSION = "coreprotect.restore";

    private CoreProtectCommandParser() {
    }

    /**
     * Parses one command; the text may carry one leading slash, as a player message does.
     */
    static Optional<ParsedRollback> parse(String command, Predicate<String> hasPermission, Memory memory,
                                          String senderKey) {
        if (command == null) {
            return Optional.empty();
        }
        String text = command.startsWith("/") ? command.substring(1) : command;
        text = text.trim();
        if (text.isEmpty()) {
            return Optional.empty();
        }

        int firstEnd = wordEnd(text, 0);
        String first = text.substring(0, firstEnd).toLowerCase(Locale.ROOT);
        if (first.startsWith("coreprotect:")) {
            first = first.substring("coreprotect:".length());
        }
        if (!first.equals("co") && !first.equals("core") && !first.equals("coreprotect")) {
            return Optional.empty();
        }

        int secondStart = skipWhitespace(text, firstEnd);
        if (secondStart >= text.length()) {
            return Optional.empty();
        }
        int secondEnd = wordEnd(text, secondStart);
        String subcommand = text.substring(secondStart, secondEnd).toLowerCase(Locale.ROOT);
        String params = text.substring(secondEnd).trim();

        EntryAction action;
        switch (subcommand) {
            case "rollback", "rb", "ro" -> action = EntryAction.ROLLBACK;
            case "restore", "rs", "re" -> action = EntryAction.RESTORE;
            case "apply" -> {
                return apply(hasPermission, memory, senderKey);
            }
            case "undo" -> {
                return undo(hasPermission, memory, senderKey);
            }
            default -> {
                return Optional.empty();
            }
        }
        return rollbackOrRestore(action, params, hasPermission, memory, senderKey);
    }

    private static Optional<ParsedRollback> rollbackOrRestore(EntryAction action, String params,
                                                              Predicate<String> hasPermission, Memory memory,
                                                              String senderKey) {
        if (!hasPermission.test(permissionOf(action))) {
            return Optional.empty();
        }
        String[] tokens = tokens(params);
        boolean hasTime = false;
        boolean hasUserOrRadius = false;
        boolean preview = false;
        List<String> users = new ArrayList<>();
        for (String token : tokens) {
            String lower = token.toLowerCase(Locale.ROOT);
            if (lower.startsWith("t:") || lower.startsWith("time:")) {
                hasTime = true;
            } else if (lower.startsWith("u:") || lower.startsWith("user:") || lower.startsWith("users:")) {
                hasUserOrRadius = true;
                int colon = token.indexOf(':');
                for (String user : token.substring(colon + 1).split(",")) {
                    String trimmed = user.trim();
                    if (!trimmed.isEmpty()) {
                        users.add(trimmed);
                    }
                }
            } else if (lower.startsWith("r:") || lower.startsWith("radius:")) {
                hasUserOrRadius = true;
            }
            if (lower.equals("#preview")) {
                preview = true;
            }
        }
        if (!hasTime || !hasUserOrRadius) {
            return Optional.empty();
        }
        if (preview) {
            memory.preview(senderKey, new Pending(action, users, params));
            return Optional.empty();
        }
        ParsedRollback parsed = new ParsedRollback(action, users, params);
        memory.last(senderKey, parsed);
        return Optional.of(parsed);
    }

    private static Optional<ParsedRollback> apply(Predicate<String> hasPermission, Memory memory, String senderKey) {
        Pending pending = memory.preview(senderKey);
        if (pending != null) {
            if (!hasPermission.test(permissionOf(pending.action()))) {
                return Optional.empty();
            }
            memory.clearPreview(senderKey, pending);
            ParsedRollback parsed = new ParsedRollback(pending.action(), pending.users(),
                    withoutPreviewToken(pending.params()) + " (applied preview)");
            memory.last(senderKey, parsed);
            return Optional.of(parsed);
        }
        if (!hasPermission.test(ROLLBACK_PERMISSION)) {
            return Optional.empty();
        }
        ParsedRollback parsed = new ParsedRollback(EntryAction.ROLLBACK, List.of(), "apply (preview unknown)");
        memory.last(senderKey, parsed);
        return Optional.of(parsed);
    }

    private static Optional<ParsedRollback> undo(Predicate<String> hasPermission, Memory memory, String senderKey) {
        ParsedRollback last = memory.last(senderKey);
        if (last == null) {
            return Optional.empty();
        }
        EntryAction opposite = last.action() == EntryAction.ROLLBACK ? EntryAction.RESTORE : EntryAction.ROLLBACK;
        if (!hasPermission.test(permissionOf(opposite))) {
            return Optional.empty();
        }
        ParsedRollback parsed = new ParsedRollback(opposite, new ArrayList<>(last.users()), "undo");
        memory.last(senderKey, parsed);
        return Optional.of(parsed);
    }

    private static String permissionOf(EntryAction action) {
        return action == EntryAction.RESTORE ? RESTORE_PERMISSION : ROLLBACK_PERMISSION;
    }

    /**
     * Drops the whitespace-separated #preview token from the parameters logged for a live preview.
     */
    private static String withoutPreviewToken(String params) {
        StringBuilder out = new StringBuilder();
        for (String token : tokens(params)) {
            if (token.equalsIgnoreCase("#preview")) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append(' ');
            }
            out.append(token);
        }
        return out.toString();
    }

    private static String[] tokens(String params) {
        String trimmed = params.trim();
        return trimmed.isEmpty() ? new String[0] : trimmed.split("\\s+");
    }

    private static int skipWhitespace(String text, int index) {
        while (index < text.length() && Character.isWhitespace(text.charAt(index))) {
            index++;
        }
        return index;
    }

    private static int wordEnd(String text, int start) {
        int index = start;
        while (index < text.length() && !Character.isWhitespace(text.charAt(index))) {
            index++;
        }
        return index;
    }

    /**
     * The rollback or restore row a command produces.
     */
    record ParsedRollback(EntryAction action, List<String> users, String data) {
    }

    private record Pending(EntryAction action, List<String> users, String params) {
    }

    /**
     * Per-sender parser state: a pending preview and the last logged entry.
     */
    static final class Memory {
        // Region threads handle different players at the same time, so the maps must be concurrent.
        private final Map<String, Pending> previews = new ConcurrentHashMap<>();
        private final Map<String, ParsedRollback> lastLogged = new ConcurrentHashMap<>();

        private void preview(String senderKey, Pending pending) {
            previews.put(senderKey, pending);
        }

        private Pending preview(String senderKey) {
            return previews.get(senderKey);
        }

        /**
         * Removes the preview only when it is still the one that was read.
         */
        private void clearPreview(String senderKey, Pending pending) {
            previews.remove(senderKey, pending);
        }

        private void last(String senderKey, ParsedRollback parsed) {
            lastLogged.put(senderKey, parsed);
        }

        private ParsedRollback last(String senderKey) {
            return lastLogged.get(senderKey);
        }

        void forget(String senderKey) {
            previews.remove(senderKey);
            lastLogged.remove(senderKey);
        }
    }
}
