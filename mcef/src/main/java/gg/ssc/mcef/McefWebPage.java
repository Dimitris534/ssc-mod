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
 * Added by SSC (2026): the page of the SSC Browser app, open to any website.
 */
package gg.ssc.mcef;

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.browser.CefRequestContext;
import org.cef.callback.CefContextMenuParams;
import org.cef.callback.CefJSDialogCallback;
import org.cef.callback.CefMenuModel;
import org.cef.callback.CefBeforeDownloadCallback;
import org.cef.callback.CefDownloadItem;
import org.cef.handler.CefContextMenuHandlerAdapter;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefDownloadHandlerAdapter;
import org.cef.handler.CefJSDialogHandlerAdapter;
import org.cef.handler.CefLoadHandlerAdapter;
import org.cef.handler.CefRequestHandlerAdapter;
import org.cef.misc.BoolRef;
import org.cef.network.CefRequest;

import java.util.regex.Pattern;

/**
 * A page for any website, kept apart from the SSC desktop's: its own cookies,
 * in memory only, and a client without a query handler, so no website reaches the
 * game or the player's SSC session. It saves no files and opens no windows.
 */
public final class McefWebPage extends McefBrowser {
    /** Called on the render thread. */
    public interface Listener {
        /** The address, title, history, loading or error changed. */
        void changed();

        /** A page starts or finished loading. */
        void loaded();

        /** A page tried to save a file, which was stopped. */
        void download();
    }

    private static final Pattern WEB = Pattern.compile("(?i)https?://[^/\\s].*");

    /**
     * Off-screen Chromium drops every new window, so a link meant for one opens
     * here instead. Pop-ups from ads inside frames stay dropped.
     */
    private static final String ONE_WINDOW = """
            (() => {
              if (window.__sscOneWindow) return;
              window.__sscOneWindow = true;
              window.open = (url) => {
                if (url && String(url) !== 'about:blank') location.href = url;
                return window;
              };
              const here = (e) => {
                const el = e.composedPath().find((n) => n instanceof Element && n.matches('a[href], area[href], form'));
                if (!el || (e.type === 'click') === (el.localName === 'form')) return;
                const to = (el.getAttribute('target') || document.querySelector('base[target]')?.target || '').toLowerCase();
                if (to && !['_self', '_top', '_parent'].includes(to) && !document.getElementsByName(to).length) el.setAttribute('target', '_self');
              };
              document.addEventListener('click', here, true);
              document.addEventListener('submit', here, true);
            })();""";

    private static CefClient client;
    // Cookies last until the game closes: a new set each time would ask for every site's consent again.
    private static CefRequestContext context;

    private final Listener listener;
    private String title = "", error = "";
    private boolean loading = true, back, forward;

    private McefWebPage(CefClient client, String url, Listener listener) {
        super(client, url);
        this.listener = listener;
    }

    /** Whether this is an address the page may go to: websites only, none of Chromium's own pages or files. */
    public static boolean allowed(String url) {
        return url != null && WEB.matcher(url).matches();
    }

    static McefWebPage open(CefApp app, String url, int width, int height, Listener listener) {
        if (client == null) {
            client = app.createClient();
            context = CefRequestContext.createContext(null);
            handle(client);
        }
        McefWebPage page = new McefWebPage(client, url, listener);
        page.setCloseAllowed();
        page.createImmediately();
        page.resize(width, height);
        return page;
    }

    static void dispose() {
        if (client == null) return;
        client.dispose();
        context.dispose();
        client = null;
        context = null;
    }

    /** Not handed to the constructor: java-cef would dispose it with the first page closed. */
    @Override
    public CefRequestContext getRequestContext() {
        return context;
    }

    public String title() {
        return title;
    }

    /** Chromium's name for what went wrong with the page asked for, or empty. */
    public String error() {
        return error;
    }

    public boolean loading() {
        return loading;
    }

    public boolean back() {
        return back;
    }

    public boolean forward() {
        return forward;
    }

    private static void handle(CefClient client) {
        client.addRequestHandler(new CefRequestHandlerAdapter() {
            @Override
            public boolean onBeforeBrowse(CefBrowser browser, CefFrame frame, CefRequest request, boolean gesture, boolean redirect) {
                if (!frame.isMain()) return false;
                if (!allowed(request.getURL()) && !"about:blank".equals(request.getURL())) return true;
                if (browser instanceof McefWebPage p) p.error = "";
                return false;
            }

            @Override
            public boolean onOpenURLFromTab(CefBrowser browser, CefFrame frame, String url, boolean gesture) {
                if (gesture && allowed(url)) browser.loadURL(url);
                return true;
            }

            @Override
            public void onRenderProcessTerminated(CefBrowser browser, TerminationStatus status, int code, String text) {
                if (browser instanceof McefWebPage p) p.failed("CRASHED");
            }
        });
        client.addDisplayHandler(new CefDisplayHandlerAdapter() {
            @Override
            public void onAddressChange(CefBrowser browser, CefFrame frame, String url) {
                if (frame.isMain() && browser instanceof McefWebPage p) p.listener.changed();
            }

            @Override
            public void onTitleChange(CefBrowser browser, String title) {
                if (!(browser instanceof McefWebPage p)) return;
                p.title = title == null ? "" : title;
                p.listener.changed();
            }
        });
        client.addLoadHandler(new CefLoadHandlerAdapter() {
            @Override
            public void onLoadingStateChange(CefBrowser browser, boolean loading, boolean back, boolean forward) {
                if (!(browser instanceof McefWebPage p)) return;
                p.loading = loading;
                p.back = back;
                p.forward = forward;
                p.listener.changed();
            }

            @Override
            public void onLoadStart(CefBrowser browser, CefFrame frame, CefRequest.TransitionType type) {
                loaded(browser, frame);
            }

            @Override
            public void onLoadEnd(CefBrowser browser, CefFrame frame, int status) {
                loaded(browser, frame);
            }

            private void loaded(CefBrowser browser, CefFrame frame) {
                if (!frame.isMain() || !(browser instanceof McefWebPage p)) return;
                frame.executeJavaScript(ONE_WINDOW, "", 0);
                p.listener.loaded();
            }

            @Override
            public void onLoadError(CefBrowser browser, CefFrame frame, ErrorCode code, String text, String url) {
                // Aborted: stopped by the player, or gone to another page meanwhile.
                if (frame.isMain() && code != ErrorCode.ERR_ABORTED && browser instanceof McefWebPage p) p.failed(code.name());
            }
        });
        client.addDownloadHandler(new CefDownloadHandlerAdapter() {
            @Override
            public boolean onBeforeDownload(CefBrowser browser, CefDownloadItem item, String name, CefBeforeDownloadCallback callback) {
                if (browser instanceof McefWebPage p) p.listener.download();
                // Not continued, so Chromium cancels it.
                return false;
            }
        });
        // Windows of the system's own would open over or behind the game.
        client.addDialogHandler((browser, mode, title, path, filters, extensions, descriptions, callback) -> {
            callback.Cancel();
            return true;
        });
        client.addJSDialogHandler(new CefJSDialogHandlerAdapter() {
            @Override
            public boolean onJSDialog(CefBrowser browser, String origin, JSDialogType type, String message, String prompt, CefJSDialogCallback callback, BoolRef suppress) {
                suppress.set(true);
                return false;
            }

            @Override
            public boolean onBeforeUnloadDialog(CefBrowser browser, String message, boolean reload, CefJSDialogCallback callback) {
                callback.Continue(true, "");
                return true;
            }
        });
        client.addContextMenuHandler(new CefContextMenuHandlerAdapter() {
            @Override
            public void onBeforeContextMenu(CefBrowser browser, CefFrame frame, CefContextMenuParams params, CefMenuModel model) {
                model.clear();
            }
        });
    }

    private void failed(String why) {
        error = why;
        loading = false;
        listener.changed();
    }
}
