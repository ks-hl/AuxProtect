package dev.heliosares.auxprotect.utils;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.time.ZoneOffset;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class TestFileStamp {
    @Test
    public void format_vectors() {
        assertEquals("1970-01-01_00-00-00", FileStamp.format(0, ZoneOffset.UTC));
        assertEquals("2026-12-13_21-45-07", FileStamp.format(1797198307000L, ZoneOffset.UTC));
    }

    @Test
    public void parse_validStamps_returnMillis() {
        assertEquals(Long.valueOf(1797198307000L), FileStamp.parse("2026-12-13_21-45-07", ZoneOffset.UTC));
        assertEquals(Long.valueOf(1797198307000L), FileStamp.parse("2026-12-13_21-45-07-2", ZoneOffset.UTC));
    }

    @Test
    public void parse_invalid_returnsNull() {
        assertNull(FileStamp.parse("1797198307000", ZoneOffset.UTC));
        assertNull(FileStamp.parse("yesterday", ZoneOffset.UTC));
        assertNull(FileStamp.parse("2026-13-40_00-00-00", ZoneOffset.UTC));
        assertNull(FileStamp.parse(null, ZoneOffset.UTC));
    }

    @Test
    public void unique_existingFiles_getCounter() throws Exception {
        File dir = Files.createTempDirectory("filestamp").toFile();
        try {
            String stamp = "2026-12-13_21-45-07";
            File first = FileStamp.unique(dir, "dump-", stamp, ".txt");
            assertEquals("dump-2026-12-13_21-45-07.txt", first.getName());
            assertEquals(true, first.createNewFile());
            File second = FileStamp.unique(dir, "dump-", stamp, ".txt");
            assertEquals("dump-2026-12-13_21-45-07-2.txt", second.getName());
            assertEquals(true, second.createNewFile());
            assertEquals("dump-2026-12-13_21-45-07-3.txt", FileStamp.unique(dir, "dump-", stamp, ".txt").getName());
        } finally {
            File[] files = dir.listFiles();
            if (files != null) for (File f : files) f.delete();
            dir.delete();
        }
    }
}
