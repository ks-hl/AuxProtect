package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.database.migrations.ShopRowConversion;
import dev.heliosares.auxprotect.database.migrations.ShopRowConversion.Outcome;
import dev.heliosares.auxprotect.database.migrations.ShopRowConversion.Parsed;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class TestShopRowConversion {
    private static void convert(String data, boolean buy, int action, int qty, double cost, double balance, String other) {
        Parsed p = ShopRowConversion.parse(data, buy);
        assertEquals(data, Outcome.CONVERT, p.outcome());
        assertEquals(data, action, p.actionId());
        assertEquals(data, qty, p.quantity());
        assertEquals(data, cost, p.cost(), 0.0005);
        assertEquals(data, balance, p.balance(), 0.0005);
        if (other == null) assertNull(data, p.otherParty());
        else assertEquals(data, other, p.otherParty());
    }

    private static void unreadable(String data) {
        assertEquals(String.valueOf(data), Outcome.UNREADABLE, ShopRowConversion.parse(data, false).outcome());
    }

    @Test
    public void parse_shopGuiPlus_buyWithBalance() {
        convert("SGP, $12.50, QTY: 5, bal: $1,234.56", true, 1501, 5, 12.5, 1234.56, null);
    }

    @Test
    public void parse_shopGuiPlus_sellWithoutBalance() {
        convert("SGP, $2.5, QTY: 4", false, 1500, 4, 2.5, 0.0, null);
    }

    @Test
    public void parse_economyShopGui_sell() {
        convert("ESG, $100.00, QTY: 64, bal: $5,000.00", false, 1502, 64, 100.0, 5000.0, null);
    }

    @Test
    public void parse_chestShopBuyerRow() {
        convert("CS, $30.00, qty: 3, shop: Omlio, balance: $70.00", true, 1507, 3, 30.0, 70.0, "Omlio");
        convert("CS, $1, qty: 1, shop: Omlio", false, 1506, 1, 1.0, 0.0, "Omlio");
    }

    @Test
    public void parse_chestShopOwnerRow_eachMultipliesByQuantity() {
        convert("CS, $10 each, qty: 3, client: Heliosares, balance: $900", false, 1506, 3, 30.0, 900.0, "Heliosares");
    }

    @Test
    public void parse_oddMoneyText() {
        convert("SGP, $0, QTY: 1, bal: NaN", false, 1500, 1, 0.0, 0.0, null);
        convert("ESG, 5 Coins, QTY: 2, bal: 1,000 Coins", true, 1503, 2, 5.0, 1000.0, null);
        convert("ESG, $1.5 each, QTY: 4, bal: -3", false, 1502, 4, 6.0, -3.0, null);
    }

    @Test
    public void parse_dynamicShop_isLeftAlone() {
        assertEquals(Outcome.DYNAMIC_SHOP, ShopRowConversion.parse("DS, $20, QTY: 2, bal: $80, stock: 14", true).outcome());
    }

    @Test
    public void parse_unreadableText_isUnreadable() {
        unreadable("garbage that cannot be parsed");
        unreadable("SGP, NaN, QTY: 1");
        unreadable("SGP, $5, QTY: 70000");
        unreadable("CS, $5, qty: 2");
        unreadable("XYZ, $5, QTY: 2");
        unreadable("");
        unreadable(null);
    }
}
