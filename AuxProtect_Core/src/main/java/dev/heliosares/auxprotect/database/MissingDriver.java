package dev.heliosares.auxprotect.database;

import jakarta.annotation.Nullable;

import java.util.List;

/**
 * Tells a missing database driver from other failures to open the database.
 */
public final class MissingDriver {
    private static final List<String> MYSQL = List.of("com.mysql.cj.jdbc.Driver", "com.mysql.jdbc.Driver");
    private static final List<String> SQLITE = List.of("org.sqlite.JDBC", "org.sqlite.SQLiteConfig");

    private MissingDriver() {
    }

    /**
     * Whether something in the cause chain says that the driver's classes could not be found.
     */
    public static boolean isCause(@Nullable Throwable t, boolean mysql) {
        for (int depth = 0; t != null && depth < 50; t = t.getCause(), depth++) {
            if (t.getMessage() == null) continue;
            String message = t.getMessage().replace('/', '.');
            if (t instanceof ClassNotFoundException || t instanceof NoClassDefFoundError) {
                if (message.contains(mysql ? "com.mysql." : "org.sqlite.")) return true;
            }
            // KshLib and Hikari wrap the error in one that only names the class.
            if ((mysql ? MYSQL : SQLITE).stream().anyMatch(message::contains)) return true;
            if (message.contains("No suitable driver")) return true;
        }
        return false;
    }
}
