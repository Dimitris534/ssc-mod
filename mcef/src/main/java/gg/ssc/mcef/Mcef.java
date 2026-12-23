/*
 *     MCEF (Minecraft Chromium Embedded Framework)
 *     Copyright (C) 2023 CinemaMod Group
 *
 *     This library is free software; you can redistribute it and/or
 *     modify it under the terms of the GNU Lesser General Public
 *     License as published by the Free Software Foundation; either
 *     version 2.1 of the License, or (at your option) any later version.
 *
 *     This library is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *     Lesser General Public License for more details.
 *
 *     You should have received a copy of the GNU Lesser General Public
 *     License along with this library; if not, write to the Free Software
 *     Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301
 *     USA
 *
 * Modified by SSC (2026): MCEF and CefUtil merged into this class for Minecraft
 * 26.3. No mixins, settings file, downloader screen or mod:// scheme: the SSC mod
 * starts Chromium when its desktop first opens. Chromium's switches changed: web
 * security stays on, background features are off and frames are capped at 30.
 */
package gg.ssc.mcef;

import net.minecraft.client.Minecraft;
import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.browser.CefMessageRouter;
import org.cef.handler.CefLoadHandlerAdapter;
import org.cef.handler.CefMessageRouterHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

public final class Mcef {
    private Mcef() {}

    static final Logger LOG = LoggerFactory.getLogger("ssc-mcef");

    /** Chromium's switches (ADR-0043): lean, and never --disable-web-security. */
    private static final String[] SWITCHES = {
            "--off-screen-frame-rate=30",
            "--disable-extensions",
            "--disable-background-networking",
            "--disable-component-update",
            "--disable-sync",
            "--disable-default-apps",
            "--no-first-run",
            "--lang=en-US",
    };

    private static CefApp app;
    private static CefClient client;

    /**
     * Starts Chromium from the files unpacked under {@code libraries}/&lt;platform&gt;.
     * Call on the render thread. Returns false when Chromium cannot start.
     */
    public static synchronized boolean init(Path libraries, Path cache) {
        if (client != null) return true;
        McefPlatform platform = McefPlatform.getPlatform();
        Path jcef = libraries.resolve(platform.getNormalizedName()).toAbsolutePath();
        System.setProperty("jcef.path", jcef.toString());
        if (platform.isLinux()) executable(jcef.resolve("jcef_helper"));
        if (platform.isMacOS()) {
            Path helpers = jcef.resolve("jcef_app.app/Contents/Frameworks");
            for (String name : new String[]{"jcef Helper", "jcef Helper (GPU)", "jcef Helper (Plugin)", "jcef Helper (Renderer)"})
                executable(helpers.resolve(name + ".app/Contents/MacOS/" + name));
        }
        try {
            if (!CefApp.startup(SWITCHES)) return false;
            CefSettings settings = new CefSettings();
            settings.windowless_rendering_enabled = true;
            settings.cache_path = cache.toAbsolutePath().toString();
            settings.locale = "en-US";
            settings.user_agent_product = "SSC-desktop/1";
            app = CefApp.getInstance(SWITCHES, settings);
            client = app.createClient();
        } catch (Throwable t) {
            LOG.error("Chromium could not start", t);
            app = null;
            client = null;
            return false;
        }
        if (platform.isMacOS()) {
            app.macOSTerminationRequestRunnable = () -> {
                shutdown();
                Minecraft.getInstance().stop();
            };
        } else {
            Runtime.getRuntime().addShutdownHook(new Thread(Mcef::shutdown, "ssc-mcef-shutdown"));
        }
        LOG.info("Chromium started on {}", platform.getNormalizedName());
        // java-cef's natives find org.lwjgl.glfw.GLFW by name for every input event.
        try {
            Class.forName("org.lwjgl.glfw.GLFW", false, Mcef.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            LOG.error("org.lwjgl.glfw.GLFW is missing: the page will get no mouse or keyboard input");
        }
        return true;
    }

    public static boolean ready() {
        return client != null;
    }

    /** Lets Chromium do its pending work. Call on the render thread while a browser is open. */
    public static void pump() {
        if (app != null) app.N_DoMessageLoopWork();
    }

    /** One off-screen browser, sized in pixels. */
    public static McefBrowser createBrowser(String url, int width, int height) {
        if (client == null) throw new IllegalStateException("Chromium is not started");
        McefBrowser browser = new McefBrowser(client, url);
        browser.setCloseAllowed();
        browser.createImmediately();
        browser.resize(width, height);
        return browser;
    }

    /** Lets pages call window.cefQuery; the handler answers. Remove it with {@link #removeQueryHandler}. */
    public static CefMessageRouter addQueryHandler(CefMessageRouterHandler handler) {
        if (client == null) throw new IllegalStateException("Chromium is not started");
        CefMessageRouter router = CefMessageRouter.create(handler);
        client.addMessageRouter(router);
        return router;
    }

    /** Runs {@code action} each time a page finishes loading, on the render thread. Replaces the last one set. */
    public static void onPageLoaded(Runnable action) {
        if (client == null) throw new IllegalStateException("Chromium is not started");
        client.removeLoadHandler();
        client.addLoadHandler(new CefLoadHandlerAdapter() {
            @Override
            public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
                if (frame.isMain()) action.run();
            }
        });
    }

    public static void removeQueryHandler(CefMessageRouter router) {
        if (client != null) client.removeMessageRouter(router);
        router.dispose();
    }

    public static synchronized void shutdown() {
        if (client == null) return;
        client.dispose();
        app.dispose();
        client = null;
        app = null;
    }

    private static void executable(Path file) {
        try {
            Files.setPosixFilePermissions(file, Set.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
        } catch (IOException | UnsupportedOperationException e) {
            LOG.error("Could not mark {} executable", file, e);
        }
    }
}
