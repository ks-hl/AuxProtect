package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.utils.TestPlugin;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertTrue;

/**
 * A start that writes missing keys back must keep the comments of the owner's config.yml.
 */
public class TestConfigComments {
    @Test
    public void load_writingMissingKeysBack_keepsComments() throws Exception {
        File dir = Files.createTempDirectory("auxprotect-comments-").toFile();
        File file = new File(dir, "config.yml");
        Files.writeString(file.toPath(), "# header comment\n"
                + "# comment above a key\n"
                + "checkforupdates: false # my note\n", StandardCharsets.UTF_8);
        try (TestPlugin plugin = new TestPlugin(null, null, null, null, null, null)) {
            new APConfig().load(plugin, file, null);
        }
        String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        assertTrue(text, text.contains("# header comment"));
        assertTrue(text, text.contains("# comment above a key"));
        assertTrue(text, text.contains("# my note"));
        assertTrue(text, text.contains("checkforupdates: false"));
        assertTrue("missing keys are written back: " + text, text.contains("AutoPurge") && text.contains("Enabled"));
    }
}
