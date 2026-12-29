package dev.heliosares.auxprotect.towny;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TestTownyBalances {
    @Test
    void newestBalances_severalRowsPerTown_keepsTheFirst() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertEquals(Map.of(a, "$30", b, "$5"), TownyManager.newestBalances(List.of(
                new TownyManager.StoredBalance("$t" + a, "$30"),
                new TownyManager.StoredBalance("$t" + b, "$5"),
                new TownyManager.StoredBalance("$t" + a, "$20"),
                new TownyManager.StoredBalance("$t" + a, "$10"))));
    }

    @Test
    void newestBalances_rowsThatAreNoTown_areSkipped() {
        UUID a = UUID.randomUUID();
        assertEquals(Map.of(a, "1.234,50 E"), TownyManager.newestBalances(List.of(
                new TownyManager.StoredBalance("#null", "$1"),
                new TownyManager.StoredBalance("$tnot-an-id", "$1"),
                new TownyManager.StoredBalance("$t" + a, null),
                new TownyManager.StoredBalance("$t" + a, "1.234,50 E"))));
    }
}
