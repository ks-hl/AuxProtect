package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.utils.yaml.YamlConfig;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.Assert.assertEquals;

public class TestConfigText {
    private static YamlConfig load() throws Exception {
        byte[] bytes = "port: 3307\nflag: true\nname: abc\nsection:\n  a: 1\n".getBytes(StandardCharsets.UTF_8);
        return new YamlConfig(null, () -> new ByteArrayInputStream(bytes)).load();
    }

    @Test
    public void text_number_readsAsText() throws Exception {
        assertEquals(Optional.of("3307"), APConfig.text(load(), "port"));
    }

    @Test
    public void text_boolean_readsAsText() throws Exception {
        assertEquals(Optional.of("true"), APConfig.text(load(), "flag"));
    }

    @Test
    public void text_string_readsAsIs() throws Exception {
        assertEquals(Optional.of("abc"), APConfig.text(load(), "name"));
    }

    @Test
    public void text_sectionOrMissingKey_isEmpty() throws Exception {
        YamlConfig config = load();
        assertEquals(Optional.empty(), APConfig.text(config, "section"));
        assertEquals(Optional.empty(), APConfig.text(config, "missing"));
    }
}
