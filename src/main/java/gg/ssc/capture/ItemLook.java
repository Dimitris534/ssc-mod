package gg.ssc.capture;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import gg.ssc.SscClient;
import gg.ssc.io.Uploads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.zip.DeflaterOutputStream;

/**
 * How an item with extra data looks in the game: its name, and its picture from the server's
 * resource pack. ChestShop only calls a profession item "Paper#jEM", so SSC learns the rest
 * from here (ADR-0077). Nothing is sent for an item that looks like any other of its kind.
 * Game thread only.
 */
final class ItemLook {
    private ItemLook() {}

    /** SSC refuses an event whose raw text is longer. */
    private static final int MAX_RAW = 4_000;
    /** The largest picture SSC takes, in pixels a side. */
    private static final int MAX_SIDE = 64;
    /** A flat item is one pixel of a block deep; anything deeper is a real model. */
    private static final double FLAT = 1.0 / 16 + 0.001;
    /** The most kinds of item one chest tells about. */
    private static final int MAX_KINDS = 8;
    /** What the game calls the packs a server sent. The player's own packs don't count. */
    private static final Predicate<String> SERVER_PACK = id -> id.startsWith("server/");

    /** Sent this game session, so opening a chest again sends nothing new. */
    private static final Set<String> sent = new HashSet<>();

    /**
     * The special items of an opened shop chest. SSC knows which kind the shop sells but not
     * which of two different Papers has its code, so a kind with more than one look is left out.
     */
    static void chest(List<ItemStack> stacks, JsonObject at) {
        List<ItemStack> different = new ArrayList<>();
        for (ItemStack st : stacks)
            if (!st.getComponentsPatch().isEmpty() && different.stream().noneMatch(d -> ItemStack.isSameItemSameComponents(d, st)))
                different.add(st);
        Map<String, Set<JsonObject>> kinds = new LinkedHashMap<>();
        for (ItemStack st : different)
            kinds.computeIfAbsent(ChestOpen.label(st), k -> new HashSet<>()).add(look(st, null));
        kinds.values().stream().filter(k -> k.size() == 1).map(k -> k.iterator().next()).filter(ItemLook::says)
                .limit(MAX_KINDS).forEach(l -> send(l, at.deepCopy()));
    }

    /** An item whose code ChestShop printed. False when SSC can learn nothing from it. */
    static boolean known(ItemStack st, String code) {
        JsonObject look = look(st, code);
        if (!says(look)) return false;
        send(look, new JsonObject());
        return true;
    }

    private static void send(JsonObject look, JsonObject at) {
        String raw = raw(look);
        if (sent.add(at + raw)) Uploads.send("item_look", raw, at);
    }

    private static JsonObject look(ItemStack st, String code) {
        JsonObject o = named(st, ChestOpen.label(st));
        if (code != null) o.addProperty("item", code);
        JsonObject picture = picture(st, SERVER_PACK);
        if (picture != null) o.add("picture", picture);
        return o;
    }

    /** Whether a look has a name or a picture SSC can use. */
    static boolean says(JsonObject look) {
        return look.has("picture") || (!look.get("name").getAsString().isEmpty() && !look.get("typed").getAsBoolean());
    }

    /** The event's raw text. The picture stays out when it would make it too long. */
    static String raw(JsonObject look) {
        String full = look.toString();
        if (full.length() <= MAX_RAW || !look.has("picture")) return full;
        JsonObject plain = look.deepCopy();
        plain.remove("picture");
        return plain.toString();
    }

    /**
     * The item's kind, the name on it (empty when it has none) and whether that name looks
     * typed. The server's own item name comes first: no player can change it.
     */
    static JsonObject named(ItemStack st, String label) {
        Component server = st.get(DataComponents.ITEM_NAME);
        if (server != null && server.equals(st.getPrototype().get(DataComponents.ITEM_NAME))) server = null;
        Component custom = st.get(DataComponents.CUSTOM_NAME);
        Component name = server != null ? server : custom;
        JsonObject o = new JsonObject();
        o.addProperty("label", label);
        o.addProperty("name", name == null ? "" : name.getString());
        o.addProperty("typed", server == null && custom != null && typed(custom));
        return o;
    }

    /** Whether a name looks typed by a player: an anvil writes it without any colour or style. */
    static boolean typed(Component name) {
        return name.visit((style, text) -> style.isEmpty() ? Optional.empty() : Optional.of(true), Style.EMPTY).isEmpty();
    }

    /**
     * The picture of a flat item, as the server's pack has it. Null when the item looks like
     * any other of its kind, is a 3D model (SSC keeps its icon), or its picture is not from
     * a pack that counts.
     */
    static JsonObject picture(ItemStack st, Predicate<String> packs) {
        Identifier model = st.get(DataComponents.ITEM_MODEL);
        boolean own = model != null && !model.equals(st.getPrototype().get(DataComponents.ITEM_MODEL));
        if (!own && !st.has(DataComponents.CUSTOM_MODEL_DATA)) return null;
        Minecraft mc = Minecraft.getInstance();
        try {
            ItemStackRenderState state = new ItemStackRenderState();
            mc.getItemModelResolver().updateForTopItem(state, st, ItemDisplayContext.GUI, mc.level, null, 0);
            if (state.isEmpty() || state.usesBlockLight() || state.getModelBoundingBox().getZsize() > FLAT) return null;
            var material = state.pickParticleMaterial(RandomSource.create(0));
            if (material == null) return null;
            SpriteContents sprite = material.sprite().contents();
            int w = sprite.width(), h = sprite.height();
            if (w > MAX_SIDE || h > MAX_SIDE) return null;
            Identifier file = sprite.name().withPath(p -> "textures/" + p + ".png");
            // Of the packs that count, the last one that has the file is the one the game draws.
            Resource from = null;
            for (Resource r : mc.getResourceManager().getResourceStack(file)) if (packs.test(r.sourcePackId())) from = r;
            if (from == null) return null;
            try (var in = from.open(); NativeImage image = NativeImage.read(in)) {
                if (image.getWidth() < w || image.getHeight() < h) return null;
                int[] argb = new int[w * h];
                for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) argb[y * w + x] = image.getPixel(x, y);
                return pixels(w, h, argb);
            }
        } catch (IOException | RuntimeException e) {
            SscClient.LOG.warn("[SSC] No picture for {}: {}", model, e.toString());
            return null;
        }
    }

    /** Pixels as SSC takes them: RGBA bytes, deflated, in base64. */
    static JsonObject pixels(int w, int h, int[] argb) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream zip = new DeflaterOutputStream(out)) {
            for (int p : argb) {
                zip.write(p >> 16);
                zip.write(p >> 8);
                zip.write(p);
                zip.write(p >>> 24);
            }
        }
        JsonObject o = new JsonObject();
        o.addProperty("w", w);
        o.addProperty("h", h);
        o.addProperty("data", Base64.getEncoder().encodeToString(out.toByteArray()));
        return o;
    }
}
