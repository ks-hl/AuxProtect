package dev.heliosares.auxprotect.core.commands;

import org.junit.Test;

import java.util.Locale;

import static org.junit.Assert.assertEquals;

public class TestDumpPercent {
    @Test
    public void formatPercent_knownRatios_matchesLegacyFormatter() {
        assertEquals("0%", DumpCommand.formatPercent(0));
        assertEquals("0%", DumpCommand.formatPercent(0.0004));
        assertEquals("0%", DumpCommand.formatPercent(0.00049));
        assertEquals("0.1%", DumpCommand.formatPercent(0.0005));
        assertEquals("12.5%", DumpCommand.formatPercent(0.125));
        assertEquals("12.3%", DumpCommand.formatPercent(0.1234));
        assertEquals("50%", DumpCommand.formatPercent(0.5));
        assertEquals("100%", DumpCommand.formatPercent(1.0));
        assertEquals("99.9%", DumpCommand.formatPercent(0.999));
        assertEquals("10%", DumpCommand.formatPercent(0.1));
        assertEquals("10%", DumpCommand.formatPercent(0.0996));
    }

    @Test
    public void formatPercent_germanLocale_usesDotSeparator() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);
            assertEquals("12.5%", DumpCommand.formatPercent(0.125));
            assertEquals("100%", DumpCommand.formatPercent(1.0));
        } finally {
            Locale.setDefault(previous);
        }
    }
}
