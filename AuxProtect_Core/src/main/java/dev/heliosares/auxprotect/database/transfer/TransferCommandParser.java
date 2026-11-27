package dev.heliosares.auxprotect.database.transfer;

/**
 * Parses {@code /ap export <file> [-confirm]} and {@code /ap import <file> [-confirm]}.
 *
 * <p>Pure: the first argument is the subcommand, the second the file and the optional third must
 * be {@code -confirm}. Anything else is an error the caller turns into the usage message.
 */
public final class TransferCommandParser {
    private TransferCommandParser() {
    }

    /**
     * The parsed command; {@link #error()} is non-null when the arguments are not acceptable, in
     * which case {@link #file()} and {@link #subcommand()} are null.
     */
    public record Parsed(String subcommand, String file, boolean confirm, String error) {
        public boolean ok() {
            return error == null;
        }
    }

    public static Parsed parse(String[] args) {
        if (args == null || args.length == 0) {
            return error("Missing subcommand.");
        }
        String subcommand = args[0];
        if (args.length < 2 || args[1] == null || args[1].isEmpty()) {
            return error("Missing file name.");
        }
        String file = args[1];
        if (args.length > 3) {
            return error("Too many arguments.");
        }
        boolean confirm = false;
        if (args.length == 3) {
            if (args[2] == null || !args[2].equalsIgnoreCase("-confirm")) {
                return error("Unknown option: " + args[2]);
            }
            confirm = true;
        }
        return new Parsed(subcommand, file, confirm, null);
    }

    private static Parsed error(String message) {
        return new Parsed(null, null, false, message);
    }
}
