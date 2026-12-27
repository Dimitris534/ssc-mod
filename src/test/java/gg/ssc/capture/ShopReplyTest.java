package gg.ssc.capture;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Replies as Stoneworks sends them, split into chat messages the way ChestShop sends them. */
class ShopReplyTest {
    private static void reads(String item, String plain, String owner, String... messages) {
        ShopReply r = ShopReply.of(List.of(messages));
        assertEquals(item, r.item());
        assertEquals(owner, r.owner());
        assertEquals(plain, ShopReply.plain(r.item()));
    }

    @Test
    void readsTheFirstMessagesLines() {
        reads("Pale Oak Log", "Pale Oak Log", "_Mutton",
                "Shop Information:\nOwner: _Mutton\nStock: 3392\nItem: Pale Oak Log", "Buy 64 for 230 Coins", "Sell 64 for 225 Coins");
        reads("Enchanted Book#krn", "Enchanted Book", "YoNoble",
                "Shop Information:\nOwner: YoNoble\nStock: 1\nItem: Enchanted Book#krn", "Mending I\nDamage Undead III\nThorns II", "Buy 1 for 180000 Coins");
        reads("Written Book#hAR", "Written Book", "29bt",
                "Shop Information:\nOwner: 29bt\nStock: 0\nItem: Written Book#hAR",
                "Book Title: Sailors lady\nBook Author: Filconja\nBook Pages: 3", "Book Generation: Copy Of Copy", "Buy 1 for 1000 Coins");
    }

    @Test
    void loreCannotPassForTheItemOrOwner() {
        reads("Potion#jYd", "Potion", "Mister_Sparx",
                "Shop Information:\nOwner: Mister_Sparx\nStock: 0\nItem: Potion#jYd",
                "Lore:\nItem: Diamond\nOwner: Nobody\n\n[*****]\nBarrel aged", "Buy 1 for 170 Coins");
    }

    @Test
    void readsOneLinePerMessageToo() {
        reads("Diamond Pickaxe:12", "Diamond Pickaxe", "Steve", "Shop Information:", "Owner: Steve", "Stock: 1", "Item: Diamond Pickaxe:12", "Buy 1 for 5 Coins");
    }

    @Test
    void knowsPriceLines() {
        assertTrue(ShopReply.isPrice("Buy 1 for 170 Coins"));
        assertTrue(ShopReply.isPrice("Sell 64 for 225 Coins"));
        assertFalse(ShopReply.isPrice("Lore:\nBuy 2 get 1"));
        assertFalse(ShopReply.isPrice("Mending I"));
    }

    @Test
    void knowsTheCommandAndItsAliases() {
        for (String c : new String[] {"shopinfo", "ShopInfo ", "sinfo", "shop", "chestshop:shopinfo"}) assertTrue(ShopReply.asks(c), c);
        for (String c : new String[] {"shops", "shop buy", "csn history", ""}) assertFalse(ShopReply.asks(c), c);
    }
}
