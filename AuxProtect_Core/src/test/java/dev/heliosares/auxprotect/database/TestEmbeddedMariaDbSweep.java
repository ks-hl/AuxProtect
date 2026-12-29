package dev.heliosares.auxprotect.database;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * EmbeddedMariaDb.sweep removes stale per-class dirs and old base dirs without starting MariaDB.
 */
public class TestEmbeddedMariaDbSweep {
    private static final long HOUR = 60L * 60 * 1000;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void sweep_oldClassDirAndOtherBase_deletesOnlyThose() throws Exception {
        long now = System.currentTimeMillis();
        Path tmp = folder.getRoot().toPath();
        Path shared = Files.createDirectories(tmp.resolve("auxprotect-mariadb4j"));

        Path oldClass = Files.createDirectories(tmp.resolve("auxprotect-mariadb4j-class-old"));
        Files.writeString(Files.createDirectories(oldClass.resolve("data")).resolve("ibdata"), "x");
        Files.setLastModifiedTime(oldClass, FileTime.fromMillis(now - 7 * HOUR));
        Path freshClass = Files.createDirectories(tmp.resolve("auxprotect-mariadb4j-class-fresh"));
        Path unrelated = Files.createDirectories(tmp.resolve("something-else"));
        Files.setLastModifiedTime(unrelated, FileTime.fromMillis(now - 7 * HOUR));
        Path baseOld = Files.createDirectories(shared.resolve("base-old"));
        Files.writeString(Files.createDirectories(baseOld.resolve("bin")).resolve("mariadbd"), "x");
        Path baseKeep = Files.createDirectories(shared.resolve("base-keep"));
        Path lock = Files.writeString(shared.resolve("start.lock"), "");

        EmbeddedMariaDb.sweep(tmp, shared, "base-keep", now);

        assertFalse("old class dir deleted", Files.exists(oldClass));
        assertTrue("fresh class dir kept", Files.exists(freshClass));
        assertTrue("unrelated dir kept", Files.exists(unrelated));
        assertFalse("other base dir deleted", Files.exists(baseOld));
        assertTrue("current base dir kept", Files.exists(baseKeep));
        assertTrue("lock file kept", Files.exists(lock));
    }

    @Test
    public void sweep_classDirJustUnderSixHours_isKept() throws Exception {
        long now = System.currentTimeMillis();
        Path tmp = folder.getRoot().toPath();
        Path shared = Files.createDirectories(tmp.resolve("auxprotect-mariadb4j"));
        Path young = Files.createDirectories(tmp.resolve("auxprotect-mariadb4j-class-young"));
        Files.setLastModifiedTime(young, FileTime.fromMillis(now - 6 * HOUR + 60_000));

        EmbeddedMariaDb.sweep(tmp, shared, "base-keep", now);

        assertTrue("class dir younger than 6 h kept", Files.exists(young));
    }

    @Test
    public void sweep_missingDirectories_doesNotThrow() {
        Path missing = folder.getRoot().toPath().resolve("missing");
        EmbeddedMariaDb.sweep(missing, missing.resolve("shared"), "base-keep", System.currentTimeMillis());
    }
}
