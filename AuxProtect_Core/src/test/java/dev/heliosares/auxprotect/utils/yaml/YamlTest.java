package dev.heliosares.auxprotect.utils.yaml;

import org.junit.Before;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class YamlTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();
    YamlConfig yamlConfig;
    File file;

    @Before
    public void init() {
        file = tmp.getRoot().toPath().resolve("test.yaml").toFile();
        assertFalse(file.exists());
        yamlConfig = new YamlConfig(file, null);
        yamlConfig.initializeDataMap();
    }

    private void reload() throws IOException {
        final int preSaveHash = yamlConfig.hashCode();
        yamlConfig.save();
        yamlConfig = new YamlConfig(file, null).load();

        System.out.println("==============");
        System.out.println(yamlConfig);
        System.out.println("==============");

        assertEquals(preSaveHash, yamlConfig.hashCode());
    }

    @Test
    public void testSections() throws IOException {
        yamlConfig.set("section1.section2.bool", true);

        for (String s : new String[]{"a", "b", "c"}) {
            YamlConfig section = yamlConfig.getOrCreateSection("section." + s);
            section.set("val", s);
        }

        reload();

        assert yamlConfig.getSection("section1").isPresent();
        assert yamlConfig.getSection("section1").flatMap(s -> s.getSection("section2")).flatMap(s2 -> s2.getBoolean("bool")).orElseThrow();
        assert yamlConfig.getBoolean("section1.section2.bool").orElseThrow();

        assertEquals("a", yamlConfig.getString("section.a.val").orElseThrow());
        assertEquals("b", yamlConfig.getString("section.b.val").orElseThrow());
        assertEquals("c", yamlConfig.getString("section.c.val").orElseThrow());
    }

    @Test
    public void testBasicValues() throws IOException {
        yamlConfig.set("hi", "hello!");
        yamlConfig.set("i", 1);
        yamlConfig.set("l", Long.MAX_VALUE);
        yamlConfig.set("hib", true);
        yamlConfig.set("yes", "Yes");
        yamlConfig.set("no", "No");

        reload();

        assertEquals("hello!", yamlConfig.getString("hi").orElseThrow());

        assertEquals(Integer.valueOf(1), yamlConfig.getIntResult("i").orElseThrow());
        assertEquals(Long.valueOf(1), yamlConfig.getLongResult("i").orElseThrow());
        assertEquals(Double.valueOf(1), yamlConfig.getDoubleResult("i").orElseThrow());

        assertEquals(Long.valueOf(Long.MAX_VALUE), yamlConfig.getLongResult("l").orElseThrow());

        assert yamlConfig.getBoolean("hib").orElse(false);

        // There were issues with "yes"/"no" being converted to booleans
        assertEquals("Yes", yamlConfig.getString("yes").orElseThrow());
        assertEquals("No", yamlConfig.getString("no").orElseThrow());
        assert !yamlConfig.getKeys(false).isEmpty();
    }

    @Test
    public void testSectionLists() throws IOException {
        List<YamlConfig> sectionList = new ArrayList<>();
        YamlConfig one = YamlConfig.empty();
        sectionList.add(one);
        one.set("index", 1);
        one.set("other_thing", 1);
        YamlConfig two = YamlConfig.empty();
        sectionList.add(two);
        two.set("index", 2);
        two.set("other_thing", 1);
        yamlConfig.set("sectionlist", sectionList);

        for (String s : new String[]{"a", "b", "c"}) {
            YamlConfig section = yamlConfig.getOrCreateSection("section." + s);
            section.set("val", s);
        }

        reload();

        assertEquals("a", yamlConfig.getString("section.a.val").orElseThrow());
        assertEquals("b", yamlConfig.getString("section.b.val").orElseThrow());
        assertEquals("c", yamlConfig.getString("section.c.val").orElseThrow());
        assert !yamlConfig.getKeys(false).isEmpty();

        List<YamlConfig> section = yamlConfig.getSectionList("sectionlist").orElseThrow();


        assertEquals("sectionlist[0]", section.get(0).getFullKey());

        assertEquals(2, section.size());

    }

    @Test
    public void testInvalidKeys() {
        assertThrows(IllegalArgumentException.class, () -> yamlConfig.set(".df", null));
        assertThrows(IllegalArgumentException.class, () -> yamlConfig.set("df.", null));
        assertThrows(IllegalArgumentException.class, () -> yamlConfig.set("", null));
        assertThrows(IllegalArgumentException.class, () -> yamlConfig.set(null, null));
    }

    @Test
    public void testEnum() throws IOException {
        yamlConfig.set("enum", FakeEnum.ENUM1);
        yamlConfig.set("enum2", FakeEnum.ENUM2.toString().toLowerCase());
        reload();
        assertEquals("ENUM1", yamlConfig.getString("enum").orElseThrow());
        assertEquals(FakeEnum.ENUM1, yamlConfig.getEnumResult("enum", FakeEnum.class).orElseThrow());
        assertEquals(FakeEnum.ENUM2, yamlConfig.getEnumResult("enum2", FakeEnum.class).orElseThrow());
    }

    @Test
    public void testResultErrorMessages() {
        var result1 = yamlConfig.getIntResult("irgjiue");
        try {
            result1.orElseThrow();
            assert false;
        } catch (IllegalArgumentException e) {
            assertEquals("Missing 'irgjiue'", e.getMessage());
        }

        yamlConfig.set("hi.hi", "hi");
        var result2 = yamlConfig.getIntResult("hi.hi");
        try {
            result2.orElseThrow();
            assert false;
        } catch (IllegalArgumentException e) {
            assertEquals("'hi.hi' is wrong type. Expected 'Integer', is 'java.lang.String'", e.getMessage());
        }
    }

    @Test
    public void testUUID() {
        UUID uuid = UUID.randomUUID();
        yamlConfig.set("uuid", uuid);
        assertEquals(uuid, yamlConfig.getUUID("uuid").orElseThrow());

        yamlConfig.set("not_uuid", "not a uuid");
        assertTrue(yamlConfig.getUUID("not_uuid").isEmpty());
    }

    @Test
    public void getDoubleOrSetKeepsWholeNumber() throws IOException {
        yamlConfig.set("speed", 1);
        assertEquals(Double.valueOf(1.0), yamlConfig.getDoubleOrSet("speed", 0.5));
        assertEquals(Optional.of(1), yamlConfig.getInt("speed"));
        reload();
        assertEquals(Double.valueOf(1.0), yamlConfig.getDoubleOrSet("speed", 0.5));
    }

    @Test
    public void getDoubleOrSetNested() {
        yamlConfig.set("quests.mine.money_factor", 2);
        assertEquals(Double.valueOf(2.0), yamlConfig.getDoubleOrSet("quests.mine.money_factor", 1D));
    }

    @Test
    public void getDoubleOrSetMissingSetsDefault() {
        assertEquals(Double.valueOf(0.5), yamlConfig.getDoubleOrSet("absent", 0.5));
        assertEquals(Optional.of(0.5), yamlConfig.getDouble("absent"));
    }

    @Test
    public void getDoubleOrSetWrongTypeSetsDefault() {
        yamlConfig.set("speed", "fast");
        assertEquals(Double.valueOf(0.5), yamlConfig.getDoubleOrSet("speed", 0.5));
        assertEquals(Optional.of(0.5), yamlConfig.getDouble("speed"));
    }

    @Test
    public void getLongOrSetKeepsInt() {
        yamlConfig.set("n", 5);
        assertEquals(Long.valueOf(5L), yamlConfig.getLongOrSet("n", 9L));
    }

    @Test
    public void savesUtf8() throws IOException {
        yamlConfig.set("greeting", "привет 你好");
        yamlConfig.save();
        assertTrue(java.nio.file.Files.readString(file.toPath(), java.nio.charset.StandardCharsets.UTF_8).contains("привет 你好"));
        String raw = new String(java.nio.file.Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.ISO_8859_1);
        String needle = new String("привет".getBytes(java.nio.charset.StandardCharsets.UTF_8), java.nio.charset.StandardCharsets.ISO_8859_1);
        assertTrue(raw.contains(needle));
        assertEquals(Optional.of("привет 你好"), new YamlConfig(file, null).load().getString("greeting"));
    }
}
