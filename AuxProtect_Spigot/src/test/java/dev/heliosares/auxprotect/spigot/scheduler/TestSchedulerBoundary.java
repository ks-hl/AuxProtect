package dev.heliosares.auxprotect.spigot.scheduler;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fails when a Spigot source bypasses the scheduler layer or references Paper-only classes.
 */
class TestSchedulerBoundary {
    private static final String BUKKIT_SCHEDULER = "dev/heliosares/auxprotect/spigot/scheduler/BukkitTaskScheduler.java";
    private static final String BUKKIT_SCHEDULER_CLASS = "BukkitTaskScheduler";
    private static final String[] SCHEDULER_TOKENS = {"getScheduler()", "BukkitRunnable", "BukkitTask", "runTask", ".runTaskTimer"};
    private static final String[] PAPER_TOKENS = {"io.papermc", "teleportAsync"};

    @Test
    void mainSources_useOnlyTheSchedulerAbstraction() throws IOException {
        // Maven runs surefire with the module directory as the working directory.
        Path sources = Paths.get("src", "main", "java").toAbsolutePath();
        assertTrue(Files.isDirectory(sources), "main source directory not found: " + sources);
        assertTrue(Files.isRegularFile(sources.resolve(BUKKIT_SCHEDULER)),
                "the Bukkit scheduler implementation is missing: " + BUKKIT_SCHEDULER);

        List<String> offenders = new ArrayList<>();
        int scanned = 0;
        try (Stream<Path> files = Files.walk(sources)) {
            for (Path file : (Iterable<Path>) files.filter(path -> path.toString().endsWith(".java"))::iterator) {
                scanned++;
                String relative = sources.relativize(file).toString().replace('\\', '/');
                String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                String withoutSchedulerClass = text.replace(BUKKIT_SCHEDULER_CLASS, "");
                if (!relative.equals(BUKKIT_SCHEDULER)) {
                    for (String token : SCHEDULER_TOKENS) {
                        if (withoutSchedulerClass.contains(token)) {
                            offenders.add(relative + " contains " + token);
                        }
                    }
                }
                for (String token : PAPER_TOKENS) {
                    if (text.contains(token)) {
                        offenders.add(relative + " contains " + token);
                    }
                }
            }
        }

        assertFalse(scanned == 0, "no Java sources were scanned under " + sources);
        assertTrue(offenders.isEmpty(),
                "Only " + BUKKIT_SCHEDULER + " may use the Bukkit scheduler, and no Spigot source may use Paper classes: " + offenders);
    }
}
