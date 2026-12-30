package gg.ssc.capture;

import com.mojang.blaze3d.platform.NativeImage;
import gg.ssc.io.Jpeg;
import gg.ssc.io.Worker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Base64;
import java.util.function.Consumer;

/**
 * A screenshot of the game as proof of an in-game deposit (ADR-0026): the world,
 * the HUD and chat with the server's reply. At most 1280 pixels wide, as JPEG, so
 * it stays well under a Discord upload. Hands back base64, or null on failure.
 */
public final class Proof {
    private Proof() {}

    private static final int MAX_WIDTH = 1280;

    /** Game thread. The answer arrives on the I/O thread. */
    public static void take(Consumer<String> then) {
        Minecraft mc = Minecraft.getInstance();
        try {
            Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> {
                int w = image.getWidth(), h = image.getHeight();
                int[] argb;
                try (NativeImage img = image) {
                    argb = img.getPixels();
                }
                Worker.run(() -> then.accept(encode(argb, w, h)));
            });
        } catch (RuntimeException e) {
            gg.ssc.SscClient.LOG.warn("[SSC] screenshot failed", e);
            Worker.run(() -> then.accept(null));
        }
    }

    private static String encode(int[] argb, int w, int h) {
        try {
            BufferedImage full = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            full.setRGB(0, 0, w, h, argb, 0, w);
            BufferedImage out = full;
            if (w > MAX_WIDTH) {
                int sh = Math.round(h * (MAX_WIDTH / (float) w));
                out = new BufferedImage(MAX_WIDTH, sh, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = out.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(full, 0, 0, MAX_WIDTH, sh, null);
                g.dispose();
            }
            return Base64.getEncoder().encodeToString(Jpeg.encode(out, 0.8f));
        } catch (Exception e) {
            gg.ssc.SscClient.LOG.warn("[SSC] screenshot encoding failed", e);
            return null;
        }
    }
}
