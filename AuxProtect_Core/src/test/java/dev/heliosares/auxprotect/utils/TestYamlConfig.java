package dev.heliosares.auxprotect.utils;

import dev.heliosares.auxprotect.database.MigrationFixtures;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Optional;

import static org.junit.Assert.assertEquals;

public class TestYamlConfig {
    private static YamlConfig load() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "config.yml");
        Files.writeString(file.toPath(), "MySQL:\n  port: 3307\n  password: 12345678\n  host: db.example\n"
                + "AutoPurge:\n  default: -1\n  other: 0\nflag: true\nratio: 1.5\n", StandardCharsets.UTF_8);
        YamlConfig config = new YamlConfig(file, null);
        config.load();
        return config;
    }

    @Test
    public void getString_numbersAndBooleans_readAsText() throws Exception {
        YamlConfig c = load();
        assertEquals(Optional.of("3307"), c.getString("MySQL.port"));
        assertEquals(Optional.of("12345678"), c.getString("MySQL.password"));
        assertEquals(Optional.of("db.example"), c.getString("MySQL.host"));
        assertEquals(Optional.of("-1"), c.getString("AutoPurge.default"));
        assertEquals(Optional.of("0"), c.getString("AutoPurge.other"));
        assertEquals(Optional.of("true"), c.getString("flag"));
        assertEquals(Optional.of("1.5"), c.getString("ratio"));
        assertEquals(Optional.empty(), c.getString("missing"));
    }

    @Test
    public void getString_section_readsAsMissing() throws Exception {
        assertEquals(Optional.empty(), load().getString("MySQL"));
    }

    @Test
    public void getStringOrSet_numericValue_isNotOverwritten() throws Exception {
        YamlConfig c = load();
        assertEquals("3307", c.getStringOrSet("MySQL.port", "3306"));
        assertEquals(Optional.of(3307), c.get("MySQL.port"));
    }
}
