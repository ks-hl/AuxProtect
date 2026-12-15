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
     * The command starts with a slash; a namespace prefix on the label is ignored when matching.
     */
    public static String redact(String command, Collection<String> hiddenLabels) {
        if (command == null || command.isEmpty() || !command.startsWith("/")) return command;
        int space = command.indexOf(' ');
        if (space < 0 || command.substring(space + 1).isBlank()) return command;
        String typed = command.substring(1, space);
        String label = typed.substring(typed.lastIndexOf(':') + 1);
        for (String hidden : hiddenLabels) {
            if (hidden.equalsIgnoreCase(label)) {
                return "/" + typed + " ***";
            }
        }
        return command;
    }
}
