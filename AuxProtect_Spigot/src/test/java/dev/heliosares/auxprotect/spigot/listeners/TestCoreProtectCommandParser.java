package dev.heliosares.auxprotect.spigot.listeners;

import dev.heliosares.auxprotect.database.EntryAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the pure CoreProtect command parsing: which commands produce a rollback row and with what data.
 */
public class TestCoreProtectCommandParser {
    private static final Set<String> ALL_PERMISSIONS = Set.of(
            CoreProtectCommandParser.ROLLBACK_PERMISSION,
            CoreProtectCommandParser.RESTORE_PERMISSION);

    private CoreProtectCommandParser.Memory memory;
    private String senderKey;

    @BeforeEach
    public void setUp() {
        memory = new CoreProtectCommandParser.Memory();
        senderKey = "00000000-0000-0000-0000-000000000001";
    }

    private Optional<CoreProtectCommandParser.ParsedRollback> parse(String command) {
        return parse(command, ALL_PERMISSIONS);
    }

    private Optional<CoreProtectCommandParser.ParsedRollback> parse(String command, Set<String> permissions) {
        return CoreProtectCommandParser.parse(command, permissions::contains, memory, senderKey);
    }

    @Test
    public void parse_playerRollbackWithUsersAndRadius_returnsRollbackWithFullParams() {
        CoreProtectCommandParser.ParsedRollback parsed = parse("/co rollback u:Heliosares t:1h r:20").orElseThrow();
        assertEquals(EntryAction.ROLLBACK, parsed.action());
        assertEquals(List.of("Heliosares"), parsed.users());
        assertEquals("u:Heliosares t:1h r:20", parsed.data());
    }

    @Test
    public void parse_consoleRestoreWithTwoUsers_returnsRestoreWithBothUsers() {
        CoreProtectCommandParser.ParsedRollback parsed = parse("coreprotect rs u:Heliosares,Omlio t:2d").orElseThrow();
        assertEquals(EntryAction.RESTORE, parsed.action());
        assertEquals(List.of("Heliosares", "Omlio"), parsed.users());
        assertEquals("u:Heliosares,Omlio t:2d", parsed.data());
    }

    @Test
    public void parse_radiusOnlyRollback_returnsNoUsers() {
        CoreProtectCommandParser.ParsedRollback parsed = parse("/co rb t:1h r:10").orElseThrow();
        assertEquals(EntryAction.ROLLBACK, parsed.action());
        assertTrue(parsed.users().isEmpty());
        assertEquals("t:1h r:10", parsed.data());
    }

    @Test
    public void parse_rollbackWithoutTime_returnsEmpty() {
        assertFalse(parse("/co rollback u:Heliosares r:10").isPresent());
    }

    @Test
    public void parse_rollbackWithoutUserOrRadius_returnsEmpty() {
        assertFalse(parse("/co rollback t:1h").isPresent());
    }

    @Test
    public void parse_withoutCoreProtectPermission_returnsEmpty() {
        assertFalse(parse("/co rollback u:Heliosares t:1h r:10", Set.of()).isPresent());
    }

    @Test
    public void parse_lookupCommand_returnsEmpty() {
        assertFalse(parse("/co lookup u:Heliosares t:1h").isPresent());
    }

    @Test
    public void parse_previewThenApply_returnsRollbackOfThePreview() {
        assertFalse(parse("/co rollback u:Heliosares t:1h #preview").isPresent());
        CoreProtectCommandParser.ParsedRollback parsed = parse("/co apply").orElseThrow();
        assertEquals(EntryAction.ROLLBACK, parsed.action());
        assertEquals(List.of("Heliosares"), parsed.users());
        assertEquals("u:Heliosares t:1h (applied preview)", parsed.data());
    }

    @Test
    public void parse_previewWithLeadingTokenThenApply_dropsOnlyTheToken() {
        assertFalse(parse("/co rollback #preview u:Heliosares t:1h").isPresent());
        CoreProtectCommandParser.ParsedRollback parsed = parse("/co apply").orElseThrow();
        assertEquals("u:Heliosares t:1h (applied preview)", parsed.data());
    }

    @Test
    public void forget_clearsPreviewAndLastEntry() {
        assertFalse(parse("/co rollback u:Heliosares t:1h #preview").isPresent());
        parse("/co rollback u:Heliosares t:1h r:10").orElseThrow();

        memory.forget(senderKey);

        assertFalse(parse("/co undo").isPresent(), "the last logged entry is forgotten too");
        CoreProtectCommandParser.ParsedRollback applied = parse("/co apply").orElseThrow();
        assertEquals("apply (preview unknown)", applied.data());
    }

    @Test
    public void parse_applyWithoutPreview_returnsUnknownPreviewRollback() {
        CoreProtectCommandParser.ParsedRollback parsed = parse("/co apply").orElseThrow();
        assertEquals(EntryAction.ROLLBACK, parsed.action());
        assertTrue(parsed.users().isEmpty());
        assertEquals("apply (preview unknown)", parsed.data());
    }

    @Test
    public void parse_rollbackThenUndo_returnsRestoreWithSameUsers() {
        parse("/co rollback u:Heliosares,Omlio t:1h r:10").orElseThrow();
        CoreProtectCommandParser.ParsedRollback parsed = parse("/co undo").orElseThrow();
        assertEquals(EntryAction.RESTORE, parsed.action());
        assertEquals(List.of("Heliosares", "Omlio"), parsed.users());
        assertEquals("undo", parsed.data());
    }

    @Test
    public void parse_undoWithoutLoggedEntry_returnsEmpty() {
        assertFalse(parse("/co undo").isPresent());
    }

    @Test
    public void parse_namespacedAlias_returnsRollback() {
        CoreProtectCommandParser.ParsedRollback parsed = parse("/coreprotect:co ro u:Omlio t:5m").orElseThrow();
        assertEquals(EntryAction.ROLLBACK, parsed.action());
        assertEquals(List.of("Omlio"), parsed.users());
        assertEquals("u:Omlio t:5m", parsed.data());
    }
}
