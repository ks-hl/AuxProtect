package dev.heliosares.auxprotect.core;

import dev.heliosares.auxprotect.utils.yaml.YamlConfig;
import org.junit.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Checks every bundled language file in lang/ against en-us.yml: the same keys (nested sub-keys included),
 * the same kind of value, the same placeholders, and a version number the reset logic can use.
 */
public class TestLangFiles {
    private static final Pattern PLACEHOLDER = Pattern.compile("<[a-z_]+>");
    /**
     * The English plural "'s" helper; other languages may leave it out.
     */
    private static final String OPTIONAL_S = "<optional_s>";

    private static File langDir() throws Exception {
        URL url = TestLangFiles.class.getClassLoader().getResource("lang/en-us.yml");
        assertNotNull("lang/en-us.yml is not on the test classpath", url);
        return new File(url.toURI()).getParentFile();
    }

    private static Map<String, Object> load(File file) throws Exception {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        try (InputStream in = Files.newInputStream(file.toPath())) {
            Object root = new Yaml(options).load(new InputStreamReader(in, StandardCharsets.UTF_8));
            assertTrue(file.getName() + " is not a YAML map", root instanceof Map);
            Map<String, Object> flat = new LinkedHashMap<>();
            flatten("", (Map<?, ?>) root, flat);
            return flat;
        } catch (RuntimeException e) {
            throw new AssertionError(file.getName() + " failed to parse: " + e.getMessage(), e);
        }
    }

    /**
     * Flattens nested maps into dotted keys; a list or a scalar is a leaf.
     */
    private static void flatten(String prefix, Map<?, ?> map, Map<String, Object> out) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = prefix + String.valueOf(entry.getKey());
            if (entry.getValue() instanceof Map<?, ?> child) {
                flatten(key + ".", child, out);
            } else {
                out.put(key, entry.getValue());
            }
        }
    }

    private static Set<String> placeholders(String value) {
        Set<String> out = new TreeSet<>();
        Matcher m = PLACEHOLDER.matcher(value);
        while (m.find()) out.add(m.group());
        out.remove(OPTIONAL_S);
        return out;
    }

    private static List<File> localeFiles() throws Exception {
        File[] files = langDir().listFiles((dir, name) -> name.endsWith(".yml") && !name.equals("en-us.yml"));
        assertNotNull(files);
        List<File> list = new ArrayList<>(Arrays.asList(files));
        list.sort(null);
        assertTrue("expected at least three translations besides en-us, found " + list, list.size() >= 3);
        return list;
    }

    @Test
    public void everyLocale_matchesEnglishKeysKindsAndPlaceholders() throws Exception {
        Map<String, Object> english = load(new File(langDir(), "en-us.yml"));
        List<String> problems = new ArrayList<>();
        if (english.containsKey("version")) problems.add("en-us.yml: version key must be removed");
        for (File file : localeFiles()) {
            String locale = file.getName();
            Map<String, Object> lang = load(file);
            for (Map.Entry<String, Object> entry : english.entrySet()) {
                String key = entry.getKey();
                Object en = entry.getValue();
                if (!lang.containsKey(key)) {
                    problems.add(locale + ": missing " + key);
                    continue;
                }
                Object value = lang.get(key);
                if (en instanceof List<?>) {
                    if (!(value instanceof List<?> list)) {
                        problems.add(locale + ": " + key + " must be a list");
                    } else if (list.isEmpty()) {
                        problems.add(locale + ": " + key + " is an empty list");
                    }
                    // Help lists: their <...> text is literal and may be translated.
                    continue;
                }
                if (value instanceof List<?> || value instanceof Map<?, ?>) {
                    problems.add(locale + ": " + key + " must be a single value");
                    continue;
                }
                if (en instanceof String && !(value instanceof String)) {
                    problems.add(locale + ": " + key + " must be text, found " + value);
                    continue;
                }
                String enText = String.valueOf(en);
                String text = String.valueOf(value);
                if (text.isBlank() && !enText.isBlank()) {
                    problems.add(locale + ": " + key + " is empty");
                }
                if (!placeholders(enText).equals(placeholders(text))) {
                    problems.add(locale + ": " + key + " has placeholders " + placeholders(text)
                            + ", expected " + placeholders(enText));
                }
                if (enText.contains("$prefix") && !text.contains("$prefix")) {
                    problems.add(locale + ": " + key + " lost $prefix");
                }
            }
            for (String key : lang.keySet()) {
                if (!english.containsKey(key)) problems.add(locale + ": " + key + " is not in en-us.yml");
            }
            if (lang.containsKey("version")) {
                problems.add(locale + ": version key must be removed");
            }
        }
        if (!problems.isEmpty()) fail(problems.size() + " problem(s):\n" + String.join("\n", problems));
    }

    /**
     * Loads a bundled file the way Language loads the jar copies: an in-memory YamlConfig read from a stream.
     */
    private static YamlConfig loadLikeLanguage(File file) throws Exception {
        try {
            return new YamlConfig(null, () -> {
                try {
                    return Files.newInputStream(file.toPath());
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }).load();
        } catch (RuntimeException e) {
            throw new AssertionError(file.getName() + " failed to load through YamlConfig: " + e.getMessage(), e);
        }
    }

    private static String kind(Object value) {
        if (value instanceof List<?>) return "list";
        if (value instanceof String) return "text";
        return value == null ? "nothing" : value.getClass().getSimpleName() + " " + value;
    }

    @Test
    public void everyLocale_throughYamlConfig_returnsTheSameKindAsEnglish() throws Exception {
        YamlConfig english = loadLikeLanguage(new File(langDir(), "en-us.yml"));
        // Leaf paths as the plugin sees them: stock SnakeYAML reads the keys yes/no as true/false, YamlConfig does not.
        List<String> englishLeaves = Language.leafPaths(english);
        assertEquals("leaf count through YamlConfig and SnakeYAML", load(new File(langDir(), "en-us.yml")).size(), englishLeaves.size());
        List<File> files = new ArrayList<>(localeFiles());
        List<String> problems = new ArrayList<>();
        Map<String, String> englishKinds = new LinkedHashMap<>();
        for (String key : englishLeaves) {
            Optional<Object> value = english.get(key);
            if (value.isEmpty()) {
                problems.add("en-us.yml: " + key + " is null through YamlConfig");
                continue;
            }
            String kind = kind(value.get());
            if (!kind.equals("text") && !kind.equals("list")) {
                problems.add("en-us.yml: " + key + " must be text or a list through YamlConfig, found " + kind);
                continue;
            }
            englishKinds.put(key, kind);
        }
        for (File file : files) {
            YamlConfig lang = loadLikeLanguage(file);
            for (Map.Entry<String, String> entry : englishKinds.entrySet()) {
                String kind = kind(lang.get(entry.getKey()).orElse(null));
                if (!kind.equals(entry.getValue())) {
                    problems.add(file.getName() + ": " + entry.getKey() + " must be " + entry.getValue()
                            + " through YamlConfig, found " + kind);
                }
            }
        }
        if (!problems.isEmpty()) fail(problems.size() + " problem(s):\n" + String.join("\n", problems));
    }

    private static final Pattern VARIABLE = Pattern.compile("<([a-zA-Z0-9_-]+)>");

    /**
     * Returns the L constant whose name is the key, or else the one with the longest name that is a section prefix of it.
     */
    private static Language.L owner(String key) {
        Language.L best = null;
        for (Language.L l : Language.L.values()) {
            if (l.name.equals(key)) return l;
            if (key.startsWith(l.name + ".") && (best == null || l.name.length() > best.name.length())) best = l;
        }
        return best;
    }

    @Test
    public void everyBundledMessage_usesOnlyDeclaredVariables() throws Exception {
        List<File> files = new ArrayList<>();
        files.add(new File(langDir(), "en-us.yml"));
        files.addAll(localeFiles());
        List<String> problems = new ArrayList<>();
        for (File file : files) {
            for (Map.Entry<String, Object> entry : load(file).entrySet()) {
                // Lists are skipped: their <params>-style text is literal.
                if (entry.getValue() instanceof List<?> || entry.getValue() == null) continue;
                String key = entry.getKey();
                Matcher m = VARIABLE.matcher(String.valueOf(entry.getValue()));
                Language.L owner = null;
                boolean looked = false;
                while (m.find()) {
                    if (!looked) {
                        owner = owner(key);
                        looked = true;
                        if (owner == null) {
                            problems.add(file.getName() + ": " + key + " has variables but no Language.L constant owns it");
                            break;
                        }
                    }
                    if (!owner.variables().contains(m.group(1))) {
                        problems.add(file.getName() + ": " + key + " uses <" + m.group(1) + ">, which "
                                + owner.name() + " does not declare " + owner.variables());
                    }
                }
            }
        }
        if (!problems.isEmpty()) fail(problems.size() + " problem(s):\n" + String.join("\n", problems));
    }

    @Test
    public void english_hasEveryKeyTheCodeUses() throws Exception {
        Map<String, Object> english = load(new File(langDir(), "en-us.yml"));
        List<String> missing = new ArrayList<>();
        for (Language.L l : Language.L.values()) {
            // A key may name a leaf or a whole section (L.ACTIONS is the actions map).
            String section = l.name + ".";
            boolean found = english.containsKey(l.name)
                    || english.keySet().stream().anyMatch(k -> k.startsWith(section));
            if (!found) missing.add(l.name);
        }
        assertEquals("en-us.yml lacks keys the code uses", List.of(), missing);
    }
}
