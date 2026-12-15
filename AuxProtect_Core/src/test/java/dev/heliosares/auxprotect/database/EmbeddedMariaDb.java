package dev.heliosares.auxprotect.database;

import ch.vorburger.mariadb4j.DB;
import ch.vorburger.mariadb4j.DBConfigurationBuilder;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * Starts embedded MariaDB servers for test classes that run in parallel JVMs.
 * The binaries are unpacked once into a shared base dir; each class gets its own data and tmp dirs.
 */
public final class EmbeddedMariaDb {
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
    }

    /**
     * Starts a server on a free port with its own data dir, serialized across JVMs by a file lock.
     */
    public static Handle start() throws Exception {
        Path shared = Path.of(System.getProperty("java.io.tmpdir"), "auxprotect-mariadb4j");
        String location = DBConfigurationBuilder.newBuilder().build().getBinariesClassPathLocation();
        String versionTag = location.replaceAll("[^A-Za-z0-9._-]", "_");
        Path base = shared.resolve("base-" + versionTag);
        Files.createDirectories(base);

        Path classRoot = Files.createTempDirectory("auxprotect-mariadb4j-class-");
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

        DB db;
        try (FileChannel ch = FileChannel.open(shared.resolve("start.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock ignored = ch.lock()) {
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

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : (Iterable<Path>) walk.sorted(Comparator.reverseOrder())::iterator) {
                Files.deleteIfExists(p);
            }
        }
    }
}
