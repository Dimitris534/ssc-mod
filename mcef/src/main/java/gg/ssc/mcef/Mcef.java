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
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.browser.CefMessageRouter;
import org.cef.handler.CefLoadHandlerAdapter;
import org.cef.handler.CefMessageRouterHandler;
import org.cef.network.CefRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

public final class Mcef {
    private Mcef() {}

    static final Logger LOG = LoggerFactory.getLogger("ssc-mcef");

    private static CefApp app;
    private static CefClient client;

    /**
     * Starts Chromium from the files unpacked under {@code libraries}/&lt;platform&gt;.
     * Call on the render thread. Returns false when Chromium cannot start.
     */
    public static synchronized boolean init(Path libraries, Path cache) {
        if (client != null) return true;
        McefPlatform platform = McefPlatform.getPlatform();
        try {
            McefSetup.useFiles(platform, libraries);
            if (!CefApp.startup(McefSetup.SWITCHES)) return false;
            app = CefApp.getInstance(McefSetup.SWITCHES, McefSetup.settings(cache));
            client = app.createClient();
            // java-cef only reports a failed start through its state. Pages would stay empty.
            if (CefApp.getState() != CefApp.CefAppState.INITIALIZED)
                throw new IllegalStateException("Chromium's state is " + CefApp.getState());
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
        }
        if (platform.isWindows()) {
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

    /** A page for a website, apart from the ones {@link #createBrowser} makes. */
    public static McefWebPage createWebPage(McefWebPage.Site site, String url, int width, int height, McefWebPage.Listener listener) {
        if (client == null) throw new IllegalStateException("Chromium is not started");
        return McefWebPage.open(app, site, url, width, height, listener);
    }

    /** Runs {@code starts} and {@code loaded} as a page starts and finishes loading, on the render thread. Replaces the last ones set. */
    public static void onPageLoaded(Runnable starts, Runnable loaded) {
        if (client == null) throw new IllegalStateException("Chromium is not started");
        client.removeLoadHandler();
        client.addLoadHandler(new CefLoadHandlerAdapter() {
            @Override
            public void onLoadStart(CefBrowser browser, CefFrame frame, CefRequest.TransitionType type) {
                if (frame.isMain()) starts.run();
            }

            @Override
            public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
                if (frame.isMain()) loaded.run();
            }
        });
    }

    public static void removeQueryHandler(CefMessageRouter router) {
        if (client != null) client.removeMessageRouter(router);
        router.dispose();
    }

    /**
     * The game is closing: shuts Chromium down on Linux and Mac. Call on the render
     * thread, the only one Chromium accepts there. On Windows a shutdown hook does it.
     */
    public static void gameStopping() {
        if (client == null || McefPlatform.getPlatform().isWindows()) return;
        CefApp stopping = app;
        shutdown();
        // An open page closes over a few rounds of work, and Chromium stops after the last one.
        long until = System.nanoTime() + 2_000_000_000L;
        while (CefApp.getState() != CefApp.CefAppState.TERMINATED && System.nanoTime() < until) {
            stopping.N_DoMessageLoopWork();
            java.util.concurrent.locks.LockSupport.parkNanos(5_000_000);
        }
    }

    public static synchronized void shutdown() {
        if (client == null) return;
        McefWebPage.dispose();
        client.dispose();
        app.dispose();
        client = null;
        app = null;
    }
}
