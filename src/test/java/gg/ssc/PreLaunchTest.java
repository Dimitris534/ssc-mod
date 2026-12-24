package gg.ssc;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertSame;

/** Before launch no Minecraft class may load, or other mods' changes to it are lost and the game can crash. */
class PreLaunchTest {
    /** Loads SSC's classes itself and refuses Minecraft's. */
    private static final class NoMinecraft extends ClassLoader {
        NoMinecraft() { super(PreLaunchTest.class.getClassLoader()); }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("net.minecraft.") || name.startsWith("com.mojang."))
                throw new ClassNotFoundException("Loaded before launch: " + name);
            if (!name.startsWith("gg.ssc.")) return super.loadClass(name, resolve);
            Class<?> c = findLoadedClass(name);
            if (c != null) return c;
            try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                if (in == null) throw new ClassNotFoundException(name);
                byte[] b = in.readAllBytes();
                return defineClass(name, b, 0, b.length);
            } catch (IOException e) {
                throw new ClassNotFoundException(name, e);
            }
        }
    }

    @Test
    void whatRunsBeforeLaunchLoadsNoMinecraftClass() throws Exception {
        NoMinecraft loader = new NoMinecraft();
        for (String name : new String[]{"gg.ssc.PreLaunch", "gg.ssc.Config", "gg.ssc.desktop.ChromiumFiles",
                "gg.ssc.mcef.McefDownloader", "gg.ssc.mcef.McefPlatform"}) {
            // true: links, verifies and initialises, as the launch does.
            assertSame(loader, Class.forName(name, true, loader).getClassLoader());
        }
    }
}
