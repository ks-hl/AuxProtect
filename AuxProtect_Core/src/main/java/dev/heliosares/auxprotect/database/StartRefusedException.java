package dev.heliosares.auxprotect.database;

import jakarta.annotation.Nullable;

import java.sql.SQLException;

/**
 * AuxProtect will not open this database; the message tells the server owner why, so no stack trace is needed.
 */
public class StartRefusedException extends SQLException {
    StartRefusedException(String message) {
        super(message);
    }

    StartRefusedException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * Finds the refusal behind a failed start, or returns null when it failed for another reason.
     */
    @Nullable
    public static StartRefusedException in(@Nullable Throwable t) {
        for (int depth = 0; t != null && depth < 50; t = t.getCause(), depth++) {
            if (t instanceof StartRefusedException refused) return refused;
        }
        return null;
    }
}
