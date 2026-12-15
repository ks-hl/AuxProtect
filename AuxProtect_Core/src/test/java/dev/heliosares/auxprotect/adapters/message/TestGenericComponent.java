package dev.heliosares.auxprotect.adapters.message;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class TestGenericComponent {
    @Test
    public void constructor_text_carriesThatText() {
        assertEquals("abc", new GenericComponent("abc").getText());
    }
}
