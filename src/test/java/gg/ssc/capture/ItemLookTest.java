package gg.ssc.capture;

import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.zip.InflaterInputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemLookTest {
    private static JsonObject look(String name, boolean typed) {
        JsonObject o = new JsonObject();
        o.addProperty("label", "Paper");
        o.addProperty("name", name);
        o.addProperty("typed", typed);
        return o;
    }

    @BeforeAll
    static void game() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // The game fills these in when a world loads.
        for (Item i : new Item[] {Items.PAPER, Items.IRON_PICKAXE})
            i.builtInRegistryHolder().bindComponents(DataComponentMap.builder()
                    .set(DataComponents.ITEM_NAME, Component.translatable(i.getDescriptionId())).build());
    }

    @Test
    void theServersNameComesBeforeAPlayers() {
        ItemStack st = new ItemStack(Items.PAPER);
        assertEquals(look("", false), ItemLook.named(st, "Paper"));
        // What an anvil makes.
        st.set(DataComponents.CUSTOM_NAME, Component.literal("Washed Ruby"));
        assertEquals(look("Washed Ruby", true), ItemLook.named(st, "Paper"));
        // A plugin's item, by its item name or by a coloured custom name.
        st.set(DataComponents.ITEM_NAME, Component.literal("Washed Peridot"));
        assertEquals(look("Washed Peridot", false), ItemLook.named(st, "Paper"));
        ItemStack coloured = new ItemStack(Items.PAPER);
        coloured.set(DataComponents.CUSTOM_NAME, Component.literal("Washed Peridot").withStyle(ChatFormatting.GREEN));
        assertEquals(look("Washed Peridot", false), ItemLook.named(coloured, "Paper"));
        // Extra data without a name.
        ItemStack damaged = new ItemStack(Items.IRON_PICKAXE);
        damaged.set(DataComponents.REPAIR_COST, 3);
        assertEquals("", ItemLook.named(damaged, "Iron Pickaxe").get("name").getAsString());
    }

    @Test
    void aNameWithoutAnyStyleLooksTyped() {
        // What an anvil makes: AnvilMenu sets Component.literal(text).
        assertTrue(ItemLook.typed(Component.literal("Washed Peridot")));
        assertTrue(ItemLook.typed(Component.empty().append("Washed Peridot")));
        assertFalse(ItemLook.typed(Component.literal("Washed Peridot").withStyle(ChatFormatting.GREEN)));
        assertFalse(ItemLook.typed(Component.literal("Washed Peridot").withStyle(s -> s.withItalic(false))));
        assertFalse(ItemLook.typed(Component.empty().append(Component.literal("Washed Peridot").withStyle(ChatFormatting.GREEN))));
    }

    @Test
    void anItemWithNothingToTellIsNotSent() {
        assertTrue(ItemLook.says(look("Washed Peridot", false)));
        assertFalse(ItemLook.says(look("", false)));
        // SSC doesn't use a name a player typed.
        assertFalse(ItemLook.says(look("Washed Ruby", true)));
        JsonObject drawn = look("", false);
        drawn.add("picture", new JsonObject());
        assertTrue(ItemLook.says(drawn));
    }

    @Test
    void thePictureStaysOutWhenItWouldBeTooLong() {
        JsonObject o = look("Washed Peridot", false);
        String plain = o.toString();
        JsonObject picture = new JsonObject();
        picture.addProperty("data", "x".repeat(100));
        o.add("picture", picture);
        assertEquals(o.toString(), ItemLook.raw(o));
        picture.addProperty("data", "x".repeat(4_000));
        assertEquals(plain, ItemLook.raw(o));
        assertTrue(o.has("picture"));
    }

    @Test
    void pixelsAreRedGreenBlueAlpha() throws Exception {
        JsonObject p = ItemLook.pixels(2, 1, new int[] {0xFF112233, 0x00000000});
        assertEquals(2, p.get("w").getAsInt());
        assertEquals(1, p.get("h").getAsInt());
        byte[] raw = new InflaterInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(p.get("data").getAsString()))).readAllBytes();
        assertArrayEquals(new byte[] {0x11, 0x22, 0x33, (byte) 0xFF, 0, 0, 0, 0}, raw);
    }

    @Test
    void theCodeComesFromTheFullName() {
        for (String c : new String[] {"iteminfo", "IInfo ", "chestshop:iteminfo"}) assertTrue(ItemAsk.asks(c), c);
        for (String c : new String[] {"iteminfo diamond", "shopinfo", "msg Steve iteminfo"}) assertFalse(ItemAsk.asks(c), c);
        assertEquals("Paper#jEM", ItemAsk.code("Item Information:\nFull Name: Paper#jEM\nShop Sign: Paper#jEM"));
        assertEquals("Iron Pickaxe#k2B", ItemAsk.code("Full Name: Iron Pickaxe#k2B"));
        // The sign's name may be cut short, and an item without a code needs nothing.
        assertNull(ItemAsk.code("Shop Sign: Paper#jEM"));
        assertNull(ItemAsk.code("Full Name: Paper"));
        assertNull(ItemAsk.code("Steve: Full Name: Paper#jEM"));
    }
}
