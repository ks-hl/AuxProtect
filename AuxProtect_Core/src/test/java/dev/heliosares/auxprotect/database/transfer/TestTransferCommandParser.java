package dev.heliosares.auxprotect.database.transfer;

import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.utils.yaml.YamlConfig;
import org.junit.Test;

import java.io.InputStream;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Argument parsing for the transfer commands, and that their messages are shipped in en-us.
 */
public class TestTransferCommandParser {

    @Test
    public void parse_exportWithoutConfirm_ok() {
        TransferCommandParser.Parsed parsed = TransferCommandParser.parse(new String[]{"export", "a.db"});
        assertTrue(parsed.ok());
        assertEquals("export", parsed.subcommand());
        assertEquals("a.db", parsed.file());
        assertFalse(parsed.confirm());
        assertNull(parsed.error());
    }

    @Test
    public void parse_importWithConfirm_ok() {
        TransferCommandParser.Parsed parsed = TransferCommandParser.parse(new String[]{"import", "a.db", "-confirm"});
        assertTrue(parsed.ok());
        assertEquals("import", parsed.subcommand());
        assertEquals("a.db", parsed.file());
        assertTrue(parsed.confirm());
    }

    @Test
    public void parse_confirm_isCaseInsensitive() {
        TransferCommandParser.Parsed parsed = TransferCommandParser.parse(new String[]{"import", "a.db", "-CONFIRM"});
        assertTrue(parsed.ok());
        assertTrue(parsed.confirm());
    }

    @Test
    public void parse_missingFile_isAnError() {
        assertError(new String[]{"export"}, "Missing file name.");
        assertError(new String[]{"import", ""}, "Missing file name.");
        assertError(new String[0], "Missing subcommand.");
        assertError(null, "Missing subcommand.");
    }

    @Test
    public void parse_extraArgument_isAnError() {
        assertError(new String[]{"export", "a.db", "-confirm", "extra"}, "Too many arguments.");
    }

    @Test
    public void parse_unknownFlag_isAnError() {
        assertError(new String[]{"import", "a.db", "-force"}, "Unknown option: -force");
    }

    @Test
    public void newLanguageKeys_haveAnEnglishEntry() throws Exception {
        YamlConfig english;
        try (InputStream in = getClass().getResourceAsStream("/lang/en-us.yml")) {
            assertNotNull("en-us.yml has to be on the test classpath", in);
            english = new YamlConfig(null, () -> in).load();
        }
        List<Language.L> newKeys = List.of(
                Language.L.TRANSFER_MYSQLONLY,
                Language.L.COMMAND__AP__TRANSFER_USAGE,
                Language.L.COMMAND__AP__TRANSFER_STARTED,
                Language.L.COMMAND__AP__TRANSFER_TABLE,
                Language.L.COMMAND__AP__TRANSFER_DONE,
                Language.L.COMMAND__AP__TRANSFER_SKIPPED,
                Language.L.COMMAND__AP__TRANSFER_BADNAME,
                Language.L.COMMAND__AP__TRANSFER_BUSY,
                Language.L.COMMAND__AP__TRANSFER_NOTCONNECTED,
                Language.L.COMMAND__AP__EXPORT_EXISTS,
                Language.L.COMMAND__AP__IMPORT_EXISTS,
                Language.L.COMMAND__AP__IMPORT_MISSING,
                Language.L.COMMAND__AP__IMPORT_NOTDB,
                Language.L.COMMAND__AP__IMPORT_VERSION,
                Language.L.COMMAND__AP__TRANSFER_FAILED);
        for (Language.L key : newKeys) {
            assertTrue("en-us.yml is missing " + key.name,
                    english.getString(key.name).filter(value -> !value.isEmpty()).isPresent());
        }
    }

    private static void assertError(String[] args, String message) {
        TransferCommandParser.Parsed parsed = TransferCommandParser.parse(args);
        assertFalse(parsed.ok());
        assertEquals(message, parsed.error());
    }
}
