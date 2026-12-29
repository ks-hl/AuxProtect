package dev.heliosares.auxprotect.database;

import ch.vorburger.mariadb4j.DB;
import ch.vorburger.mariadb4j.DBConfigurationBuilder;
import dev.heliosares.auxprotect.utils.TestPlugin;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Starts embedded MariaDB servers for test classes that run in parallel JVMs.
 * The binaries are unpacked once into a shared base dir; each class gets its own data and tmp dirs.
 */
public final class EmbeddedMariaDb {
    public static final String USER = "root";
    public static final String PASS = "";

    static final String CLASS_DIR_PREFIX = "auxprotect-mariadb4j-class-";
    static final long STALE_CLASS_DIR_MS = 6L * 60 * 60 * 1000;

    private EmbeddedMariaDb() {
    }

    /**
     * A running embedded server and the directory that holds its data.
     */
    public static final class Handle {
        public final DB db;
        public final int port;
        final Path classRoot;

        Handle(DB db, int port, Path classRoot) {
            this.db = db;
            this.port = port;
            this.classRoot = classRoot;
        }

        public String hostAndPort() {
            return "localhost:" + port;
        }

        /**
         * Opens a plain connection to a schema; an empty name connects to the server itself.
         */
        public Connection open(String schema) throws SQLException {
            return DriverManager.getConnection("jdbc:mysql://" + hostAndPort() + "/" + schema, USER, PASS);
        }

        /**
         * Drops the schema if it exists, creates it empty and returns its name.
         */
        public String freshSchema(String schema) throws SQLException {
            try (Connection connection = open(""); Statement statement = connection.createStatement()) {
                statement.execute("DROP DATABASE IF EXISTS " + schema);
                statement.execute("CREATE DATABASE " + schema);
            }
            return schema;
        }

        /**
         * Starts a plugin whose live database is the given schema.
         */
        public TestPlugin plugin(String schema) throws Exception {
            return new TestPlugin(hostAndPort(), schema, null, null, USER, PASS);
        }
    }

    /**
     * Starts a server on a free port with its own data dir, serialized across JVMs by a file lock.
     * The lock is exclusive because the install step keeps temporary tables in the shared temp dir, and a
     * second server starting there would delete them.
     */
    public static Handle start() throws Exception {
        Path shared = Path.of(System.getProperty("java.io.tmpdir"), "auxprotect-mariadb4j");
        String location = DBConfigurationBuilder.newBuilder().build().getBinariesClassPathLocation();
        String versionTag = location.replaceAll("[^A-Za-z0-9._-]", "_");
        Path base = shared.resolve("base-" + versionTag);
        Files.createDirectories(base);

        Path classRoot = Files.createTempDirectory(CLASS_DIR_PREFIX);
        Path data = Files.createDirectories(classRoot.resolve("data"));
        Path tmp = Files.createDirectories(classRoot.resolve("tmp"));

        DBConfigurationBuilder config = DBConfigurationBuilder.newBuilder();
        config.setPort(0); // auto-pick a free port
        config.setBaseDir(base.toFile());
        config.setDataDir(data.toFile());
        config.setTmpDir(tmp.toAbsolutePath().toString());
        config.setDeletingTemporaryBaseAndDataDirsOnShutdown(false);
        config.addArg("--skip-grant-tables");       // skip auth overhead
        config.addArg("--skip-name-resolve");        // no DNS lookups
        config.addArg("--performance-schema=off");   // significant memory/time savings
        config.addArg("--skip-log-bin");             // no binary logging
        config.addArg("--debug-no-sync");            // the data is thrown away, so never wait for the disk

        DB db;
        try (FileChannel ch = FileChannel.open(shared.resolve("start.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock ignored = ch.lock()) {
            sweep(classRoot.getParent(), shared, base.getFileName().toString(), System.currentTimeMillis());
            db = DB.newEmbeddedDB(config.build());
            db.start();
        }
        return new Handle(db, config.getPort(), classRoot);
    }

    /**
     * Stops the server and best-effort deletes its per-class directory; never fails the caller.
     */
    public static void stop(Handle h) {
        if (h == null) return;
        try {
            h.db.stop();
        } catch (Exception ignored) {
            // the server may already be gone
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                deleteRecursively(h.classRoot);
                return;
            } catch (Exception ignored) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /**
     * Deletes per-class dirs older than {@link #STALE_CLASS_DIR_MS} in tmpDir and base dirs other than keepBaseName in shared.
     * Younger class dirs may belong to a test JVM running in parallel and are kept. Delete failures are ignored.
     */
    static void sweep(Path tmpDir, Path shared, String keepBaseName, long nowMillis) {
        for (Path dir : listDirs(tmpDir)) {
            if (!dir.getFileName().toString().startsWith(CLASS_DIR_PREFIX)) continue;
            long modified;
            try {
                modified = Files.getLastModifiedTime(dir).toMillis();
            } catch (IOException e) {
                continue;
            }
            if (nowMillis - modified > STALE_CLASS_DIR_MS) deleteQuietly(dir);
        }
        for (Path dir : listDirs(shared)) {
            String name = dir.getFileName().toString();
            if (name.startsWith("base-") && !name.equals(keepBaseName)) deleteQuietly(dir);
        }
    }

    private static List<Path> listDirs(Path parent) {
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(parent)) {
            for (Path p : stream) {
                if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) out.add(p);
            }
        } catch (IOException ignored) {
            // nothing to sweep
        }
        return out;
    }

    private static void deleteQuietly(Path root) {
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(root)) {
            paths = walk.sorted(Comparator.reverseOrder()).toList();
        } catch (IOException | UncheckedIOException e) {
            return;
        }
        for (Path p : paths) {
            try {
                Files.deleteIfExists(p);
            } catch (IOException ignored) {
                // best effort: a later start tries again
            }
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : (Iterable<Path>) walk.sorted(Comparator.reverseOrder())::iterator) {
                Files.deleteIfExists(p);
            }
        }
    }
}
