package gg.ssc.capture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import gg.ssc.io.Uploads;
import gg.ssc.world.Chests;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * An owner or manager right-clicked one of their registered shop chests. When its
 * screen closes, the mod reads the slots and sends them as chest_slots, so SSC can
 * leave filler (slots holding other items) out of the chest's capacity. Reading on
 * close catches what they changed while it was open. Its special items tell how they look
 * too, as item_look (ItemLook). Game thread only.
 */
public final class ChestOpen {
    private ChestOpen() {}

    /** How long after the click a container screen still counts as this chest's. */
    private static final long WAIT_MS = 2_000;

    private static Chests.Chest chest;
    private static BlockPos sign;
    private static String dim;
    private static long at;
    private static AbstractContainerScreen<?> screen;

    static void expect(Chests.Chest c, BlockPos s, String d) {
        chest = c;
        sign = s;
        dim = d;
        at = System.currentTimeMillis();
        screen = null;
    }

    /** END_CLIENT_TICK: notices the chest's screen opening, then closing. */
    public static void tick(Minecraft mc) {
        if (chest == null) return;
        Screen now = mc.gui.screen();
        if (screen == null) {
            if (isContainer(now)) screen = (AbstractContainerScreen<?>) now;
            else if (System.currentTimeMillis() - at > WAIT_MS) chest = null;
            return;
        }
        if (now == screen) return;
        send(screen.getMenu());
        chest = null;
        screen = null;
    }

    /** A chest's or barrel's screen, not the player's own inventory. */
    static boolean isContainer(Screen s) {
        return s instanceof AbstractContainerScreen<?> && !(s instanceof InventoryScreen) && !(s instanceof CreativeModeInventoryScreen);
    }

    private static void send(AbstractContainerMenu menu) {
        JsonArray slots = new JsonArray();
        List<ItemStack> special = new ArrayList<>();
        int size = 0;
        for (Slot slot : menu.slots) {
            if (slot.container instanceof Inventory) continue;
            size++;
            ItemStack st = slot.getItem();
            if (st.isEmpty()) continue;
            JsonArray a = new JsonArray(3);
            a.add(name(st));
            a.add(st.getCount());
            a.add(st.getMaxStackSize());
            slots.add(a);
            if (!st.getComponentsPatch().isEmpty()) special.add(st);
        }
        if (size == 0 || size > 54) return;
        JsonObject raw = new JsonObject();
        raw.addProperty("size", size);
        raw.add("slots", slots);
        JsonObject e = new JsonObject();
        e.addProperty("x", sign.getX());
        e.addProperty("y", sign.getY());
        e.addProperty("z", sign.getZ());
        e.addProperty("dim", dim);
        JsonObject at = e.deepCopy();
        Uploads.send("chest_slots", raw.toString(), e);
        ItemLook.chest(special, at);
        boolean first = !chest.counted;
        chest.counted = true;
        if (RegisterMode.on() && chest.loc == RegisterMode.locationIndex()) RegisterMode.opened(chest, first);
    }

    /**
     * The item under the name SSC keeps it by. ChestShop gives a special item a code
     * ("Potion#jKD") that only the shop's reply tells, so the shop's own item takes it from there.
     */
    private static String name(ItemStack st) {
        String label = label(st), shop = chest.item;
        return shop != null && !shop.equals(label) && !st.getComponentsPatch().isEmpty() && ShopReply.plain(shop).equals(label) ? shop : label;
    }

    /** The item as ChestShop names it: its id in title case ("pale_oak_log" is "Pale Oak Log"). */
    static String label(ItemStack st) {
        String path = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath();
        StringBuilder out = new StringBuilder(path.length());
        for (String word : path.split("_")) {
            if (word.isEmpty()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(word.substring(0, 1).toUpperCase(Locale.ROOT)).append(word.substring(1));
        }
        return out.toString();
    }
}
