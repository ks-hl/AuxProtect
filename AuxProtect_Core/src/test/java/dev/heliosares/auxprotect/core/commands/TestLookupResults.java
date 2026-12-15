package dev.heliosares.auxprotect.core.commands;

import dev.heliosares.auxprotect.database.Results;
import org.junit.Test;

import java.util.ArrayList;
import java.util.UUID;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class TestLookupResults {

    private static Results emptyResults() {
        return new Results(null, new ArrayList<>(), null, null);
    }

    @Test
    public void forgetResults_afterPut_getResultsForIsNull() {
        UUID uuid = UUID.randomUUID();
        Results results = emptyResults();
        LookupCommand.putResults(uuid, results);
        assertSame(results, LookupCommand.getResultsFor(uuid));
        LookupCommand.forgetResults(uuid);
        assertNull(LookupCommand.getResultsFor(uuid));
    }

    @Test
    public void forgetResults_onlyRemovesThatPlayer() {
        UUID leaving = UUID.randomUUID();
        UUID staying = UUID.randomUUID();
        LookupCommand.putResults(leaving, emptyResults());
        LookupCommand.putResults(staying, emptyResults());
        LookupCommand.forgetResults(leaving);
        assertNotNull(LookupCommand.getResultsFor(staying));
        LookupCommand.forgetResults(staying);
    }

    @Test
    public void forgetResults_nullOrUnknownUuid_doesNotThrow() {
        LookupCommand.forgetResults(null);
        LookupCommand.forgetResults(UUID.randomUUID());
    }

    @Test
    public void putResults_nullUuidOrResults_isIgnored() {
        LookupCommand.putResults(null, emptyResults());
        LookupCommand.putResults(UUID.randomUUID(), null);
        assertNull(LookupCommand.getResultsFor(null));
    }
}
