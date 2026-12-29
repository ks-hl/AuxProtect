package dev.heliosares.auxprotect.utils;

import java.util.Collection;

/**
 * Hides the arguments of commands that carry secrets, such as passwords typed into auth plugins.
 */
public final class CommandRedaction {
    private CommandRedaction() {
    }

    /**
     * Returns the command with its arguments replaced by three asterisks when its label is hidden.
     * The command starts with a slash; spaces after the slash and a namespace prefix on the label are
     * ignored when matching.
     */
    public static String redact(String command, Collection<String> hiddenLabels) {
        if (command == null || command.isEmpty() || !command.startsWith("/")) return command;
        int start = 1;
        while (start < command.length() && command.charAt(start) == ' ') start++;
        int space = command.indexOf(' ', start);
        if (space < 0 || command.substring(space + 1).isBlank()) return command;
        String typed = command.substring(start, space);
        String label = typed.substring(typed.lastIndexOf(':') + 1);
        for (String hidden : hiddenLabels) {
            if (hidden.equalsIgnoreCase(label)) {
                return command.substring(0, space) + " ***";
            }
        }
        return command;
    }
}
