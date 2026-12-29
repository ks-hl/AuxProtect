package dev.heliosares.auxprotect.database;

import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lets a test run once on SQLite and once on an embedded MariaDB server that all test classes share.
 */
final class BothDatabases implements BeforeAllCallback {
    private static final ExtensionContext.Namespace NAMESPACE = ExtensionContext.Namespace.create(BothDatabases.class);
    private static final AtomicInteger SCHEMAS = new AtomicInteger();

    private static volatile EmbeddedMariaDb.Handle server;

    @Override
    public void beforeAll(ExtensionContext context) {
        // The root store outlives the classes and closes its resources at the end of the run.
        server = context.getRoot().getStore(NAMESPACE)
                .getOrComputeIfAbsent("server", key -> new Server(), Server.class).handle;
    }

    /**
     * Opens an empty database: a fresh MariaDB schema, or SQLite in memory.
     */
    static Connection open(boolean mysql) throws SQLException {
        if (!mysql) {
            return DriverManager.getConnection("jdbc:sqlite::memory:");
        }
        return server.open(server.freshSchema("both_databases_" + SCHEMAS.incrementAndGet()));
    }

    private static final class Server implements ExtensionContext.Store.CloseableResource {
        private final EmbeddedMariaDb.Handle handle;

        private Server() {
            try {
                handle = EmbeddedMariaDb.start();
            } catch (Exception e) {
                throw new IllegalStateException("Unable to start the embedded MariaDB server", e);
            }
        }

        @Override
        public void close() {
            EmbeddedMariaDb.stop(handle);
        }
    }
}
