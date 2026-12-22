package gg.ssc.io;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import gg.ssc.Config;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;

import java.io.IOException;

/**
 * Sends the game's item IDs to SSC once per game session (ADR-0049), so SSC
 * can match ChestShop item names to icons, new items included. One POST of
 * /mod/registry on the ssc-io thread after the first join; it tries again on
 * the next join if it failed. No per-tick work (ADR-0023).
 */
public final class ItemRegistry {
    private ItemRegistry() {}

    // Game thread only.
    private static boolean sent;

    /** On joining a world: sends the list unless this session already did. */
    public static void joined() {
        if (sent) return;
        String token = Config.get().token(Minecraft.getInstance().getUser().getProfileId());
        if (token == null) return;
        JsonArray ids = new JsonArray();
        for (var key : BuiltInRegistries.ITEM.keySet())
            if ("minecraft".equals(key.getNamespace()) && !"air".equals(key.getPath())) ids.add(key.getPath());
        JsonObject body = new JsonObject();
        body.add("ids", ids);
        sent = true;
        Worker.run(() -> {
            boolean ok = false;
            try {
                ok = Api.call("POST", "/registry", body, token, null).ok();
            } catch (IOException ignored) {
                // Tried again on the next join.
            }
            if (!ok) Worker.toGame(() -> sent = false);
        });
    }
}
