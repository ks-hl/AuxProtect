package dev.heliosares.auxprotect.utils.yaml;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.assertEquals;

public class YamlCommentsTest {
    private static final String FIXTURE = "# Header line one\n# Header line two\n\n# Editing this after creating your databases will cause all past data to be lost\ntable-prefix: ap_\nMySQL:\n  # Whether to use MySQL\n  use: false\n  host: localhost # the database host\n  port: 3306\nActions:\n  # Per-action settings\n  chat:\n    Enabled: true\n  swing:\n    Enabled: false\nlang: en-us\n# end of file\n";
    private static final String EXPECTED = "# Header line one\n# Header line two\n\n# Editing this after creating your databases will cause all past data to be lost\ntable-prefix: ap_\nMySQL:\n  # Whether to use MySQL\n  use: false\n  host: localhost # the database host\n  port: 3307\nActions:\n  # Per-action settings\n  chat:\n    Enabled: true\n  swing:\n    Enabled: false\n  hotbar:\n    Enabled: true\n# end of file\n";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File write(String name, String text) throws IOException {
        Path p = tmp.getRoot().toPath().resolve(name);
        Files.writeString(p, text, StandardCharsets.UTF_8);
        return p.toFile();
    }

    private static String read(File f) throws IOException {
        return Files.readString(f.toPath(), StandardCharsets.UTF_8);
    }

    @Test
    public void keepsCommentsThroughEdits() throws IOException {
        File file = write("a.yaml", FIXTURE);
        YamlConfig config = new YamlConfig(file, null).load();
        config.set("MySQL.port", 3307);
        config.set("Actions.hotbar.Enabled", true);
        config.set("lang", null);
        config.save();
        assertEquals(EXPECTED, read(file));

        YamlConfig reloaded = new YamlConfig(file, null).load();
        assertEquals(Optional.of(3307), reloaded.getInt("MySQL.port"));
        assertEquals(Optional.of(true), reloaded.getBoolean("Actions.hotbar.Enabled"));
    }

    @Test
    public void unchangedRoundTripIsIdentical() throws IOException {
        File file = write("a.yaml", FIXTURE);
        new YamlConfig(file, null).load().save();
        assertEquals(FIXTURE, read(file));
    }

    @Test
    public void streamConfigKeepsCommentsInCopy() throws IOException {
        YamlConfig config = new YamlConfig(null, () -> new ByteArrayInputStream(FIXTURE.getBytes(StandardCharsets.UTF_8))).load();
        File copy = tmp.getRoot().toPath().resolve("copy.yaml").toFile();
        config.saveCopyTo(copy);
        assertEquals(FIXTURE, read(copy));
    }

    @Test
    public void configWithoutCommentsSavesAsBefore() throws IOException {
        File file = tmp.getRoot().toPath().resolve("n.yaml").toFile();
        YamlConfig config = new YamlConfig(file, null);
        config.initializeDataMap();
        config.set("a.b", 1);
        config.set("c", "text");
        config.set("list", List.of("x", "y"));
        config.save();

        Map<String, Object> a = new LinkedHashMap<>();
        a.put("b", 1);
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("a", a);
        map.put("c", "text");
        map.put("list", List.of("x", "y"));
        DumperOptions opts = new DumperOptions();
        opts.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        opts.setPrettyFlow(true);
        assertEquals(new Yaml(opts).dump(map), read(file));
    }

    @Test
    public void reloadReplacesComments() throws IOException {
        File file = write("a.yaml", FIXTURE);
        YamlConfig config = new YamlConfig(file, null).load();
        Files.writeString(file.toPath(), "# only\nk: v\n", StandardCharsets.UTF_8);
        config.load();
        config.save();
        assertEquals("# only\nk: v\n", read(file));
    }
}
