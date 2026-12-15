package dev.heliosares.auxprotect.utils;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

public class TestCommandRedaction {
    private static final List<String> HIDDEN = List.of("login", "register");

    @Test
    public void redact_hiddenLabelWithArguments_replacesThemWithStars() {
        assertEquals("/login ***", CommandRedaction.redact("/login hunter2", HIDDEN));
    }

    @Test
    public void redact_labelCase_isIgnoredButKeptAsTyped() {
        assertEquals("/LOGIN ***", CommandRedaction.redact("/LOGIN hunter2", HIDDEN));
    }

    @Test
    public void redact_namespacedLabel_isMatchedAndKept() {
        assertEquals("/authme:login ***", CommandRedaction.redact("/authme:login hunter2", HIDDEN));
    }

    @Test
    public void redact_registerWithTwoArguments_collapsesToOneMarker() {
        assertEquals("/register ***", CommandRedaction.redact("/register a a", HIDDEN));
    }

    @Test
    public void redact_hiddenLabelWithoutArguments_isUnchanged() {
        assertEquals("/login", CommandRedaction.redact("/login", HIDDEN));
    }

    @Test
    public void redact_labelThatOnlyStartsWithAHiddenLabel_isUnchanged() {
        assertEquals("/loginx hunter2", CommandRedaction.redact("/loginx hunter2", HIDDEN));
    }

    @Test
    public void redact_otherCommand_isUnchanged() {
        assertEquals("/say hi", CommandRedaction.redact("/say hi", HIDDEN));
    }

    @Test
    public void redact_nullOrEmpty_isReturnedAsIs() {
        assertEquals(null, CommandRedaction.redact(null, HIDDEN));
        assertEquals("", CommandRedaction.redact("", HIDDEN));
    }
}
