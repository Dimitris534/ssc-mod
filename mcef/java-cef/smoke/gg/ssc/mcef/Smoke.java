package gg.ssc.mcef;

import com.sun.net.httpserver.HttpServer;
import org.cef.CefApp;
import org.cef.CefBrowserSettings;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefBrowserOsr;
import org.cef.browser.CefFrame;
import org.cef.browser.CefMessageRouter;
import org.cef.callback.CefQueryCallback;
import org.cef.event.CefKeyEvent;
import org.cef.event.CefMouseEvent;
import org.cef.handler.CefMessageRouterHandlerAdapter;
import org.cef.handler.CefRequestHandlerAdapter;

import java.awt.Rectangle;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Executors;

/**
 * Checks a Chromium build without Minecraft (docs/design/ingame-desktop.md): the
 * mod's own code downloads, unpacks and starts it, then a page has to draw, take
 * keys, text and a click, and close cleanly. Usage: Smoke archive.tar.gz workdir
 */
public final class Smoke {
    private static final int W = 640, H = 480;
    private static final int SHIFT = 0x1, CTRL = 0x40, CMD = 0x400;   // SDL modifier bits
    private static final String PAGE = """
            <!doctype html><meta charset=utf-8>
            <body style="margin:0;background:rgb(10,120,200)">
            <input id=t style="position:absolute;left:0;top:0;width:300px;height:30px">
            <button id=b style="position:absolute;left:0;top:100px;width:200px;height:60px"
              onclick="clicks++">click</button>
            <script>
            var clicks = 0, keys = [], t = document.getElementById('t');
            addEventListener('keydown', e => keys.push(e.key + '/' + e.code + '/' + e.keyCode));
            t.focus();
            </script>""";

    private static CefApp app;
    private static Page page;
    private static String answer;
    private static int failures;

    private static final class Page extends CefBrowserOsr {
        int blue = -1, green = -1, red = -1;

        Page(CefClient client, String url) {
            super(client, url, false, null, settings());
            browser_rect_ = new Rectangle(0, 0, W, H);
        }

        private static CefBrowserSettings settings() {
            CefBrowserSettings s = new CefBrowserSettings();
            s.windowless_frame_rate = 30;
            return s;
        }

        @Override
        public void onPaint(CefBrowser browser, boolean popup, Rectangle[] dirty, ByteBuffer pixels, int width, int height) {
            int at = (width * (height - 5) + width - 5) * 4;
            blue = pixels.get(at) & 0xFF;
            green = pixels.get(at + 1) & 0xFF;
            red = pixels.get(at + 2) & 0xFF;
        }

        void key(int sdl, int mods) {
            for (int id : new int[]{CefKeyEvent.KEY_PRESS, CefKeyEvent.KEY_RELEASE}) {
                int key = McefKeys.key(sdl);
                // As SDL does: pressing left Shift already counts as Shift held.
                int held = sdl == 225 && id == CefKeyEvent.KEY_PRESS ? mods | SHIFT : mods;
                CefKeyEvent e = new CefKeyEvent(id, key, (char) key, McefKeys.modifiers(held));
                e.scancode = McefKeys.windowsScancode(sdl);
                sendKeyEvent(e);
            }
        }

        void type(String text) {
            for (char c : text.toCharArray()) sendKeyEvent(new CefKeyEvent(CefKeyEvent.KEY_TYPE, c, c, 0));
        }

        void click(int x, int y) {
            setFocus(true);
            sendMouseEvent(new CefMouseEvent(CefMouseEvent.MOUSE_MOVED, x, y, 0, 0, 0));
            sendMouseEvent(new CefMouseEvent(1, x, y, 1, 0, CefMouseEvent.BUTTON1_MASK));
            sendMouseEvent(new CefMouseEvent(0, x, y, 1, 0, 0));
        }
    }

    public static void main(String[] args) throws Exception {
        // A hang must fail the run too. Daemon, so a clean finish does not wait for it.
        Thread limit = new Thread(() -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                return;
            }
            System.out.println("FAIL  not finished after 60 seconds");
            Runtime.getRuntime().halt(2);
        });
        limit.setDaemon(true);

        Path archive = Path.of(args[0]).toAbsolutePath(), work = Path.of(args[1]).toAbsolutePath();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/build.tar.gz", x -> {
            x.sendResponseHeaders(200, Files.size(archive));
            try (var out = x.getResponseBody()) {
                Files.copy(archive, out);
            }
        });
        server.createContext("/page", x -> {
            byte[] html = PAGE.getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().set("Content-Type", "text/html");
            x.sendResponseHeaders(200, html.length);
            try (var out = x.getResponseBody()) {
                out.write(html);
            }
        });
        server.start();
        String host = "http://127.0.0.1:" + server.getAddress().getPort();

        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (var in = Files.newInputStream(archive)) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) != -1; ) sha.update(buf, 0, n);
        }
        McefDownloader.ensure(new McefDownloader.Pin(host + "/build.tar.gz", HexFormat.of().formatHex(sha.digest())),
                work, (task, fraction) -> {});
        System.out.println("ok    downloaded and unpacked");
        limit.start();

        McefPlatform platform = McefPlatform.getPlatform();
        McefSetup.useFiles(platform, work);
        if (!CefApp.startup(McefSetup.SWITCHES)) throw new IllegalStateException("CefApp.startup said no");
        app = CefApp.getInstance(McefSetup.SWITCHES, McefSetup.settings(work.resolve("cache")));
        CefClient client = app.createClient();
        if (CefApp.getState() != CefApp.CefAppState.INITIALIZED)
            throw new IllegalStateException("Chromium did not start, its state is " + CefApp.getState());
        client.addMessageRouter(CefMessageRouter.create(new CefMessageRouterHandlerAdapter() {
            @Override
            public boolean onQuery(CefBrowser b, CefFrame f, long id, String request, boolean persistent, CefQueryCallback callback) {
                answer = request;
                callback.success("");
                return true;
            }
        }));
        client.addRequestHandler(new CefRequestHandlerAdapter() {
            @Override
            public void onRenderProcessTerminated(CefBrowser b, TerminationStatus status, int code, String error) {
                failures++;
                System.out.println("FAIL  the page's process ended: " + status + " " + code + " " + error);
            }
        });
        page = new Page(client, host + "/page");
        page.setCloseAllowed();
        page.createImmediately();
        page.setFocus(true);
        System.out.println("ok    started " + app.getVersion());

        waitFor(() -> page.blue >= 0 && "true".equals(ask("String(!!document.getElementById('t'))")), 20_000);
        waitFor(() -> page.blue == 200, 5_000);
        check("the page draws (red, green, blue)", "10 120 200", page.red + " " + page.green + " " + page.blue);

        page.click(100, 15);
        page.type("aą λé!");
        text("typed text", "aą λé!");
        page.key(42, 0);
        text("Backspace", "aą λé");
        page.key(74, 0);
        page.type("H");
        text("Home", "Haą λé");
        page.key(77, 0);
        page.type("E");
        text("End", "Haą λéE");
        page.key(80, 0);
        page.key(80, 0);
        page.key(76, 0);
        text("Left and Delete", "Haą λE");
        page.key(77, SHIFT);
        page.type("S");
        text("Shift and End select", "Haą λS");
        shortcut(platform, 4);
        String all = "t.selectionStart + ' ' + t.selectionEnd";
        check("select all", "0 6", settled(all, "0 6"));
        shortcut(platform, 6);
        page.key(77, 0);
        check("copy, then End", "6 6", settled(all, "6 6"));
        shortcut(platform, 25);
        text("paste", "Haą λSHaą λS");

        page.click(100, 130);
        check("a click", "1", settled("String(clicks)", "1"));

        ask("(keys = [], '')");
        for (int sdl : new int[]{4, 30, 40, 41, 43, 58, 73, 75, 78, 82, 84, 89, 225}) page.key(sdl, 0);
        // Windows names number pad keys by scancode, which they share with / and End.
        boolean windows = McefPlatform.getPlatform() == McefPlatform.WINDOWS_AMD64;
        String want = List.of("a/65", "1/49", "Enter/13", "Escape/27", "Tab/9", "F1/112", "Insert/45", "PageUp/33",
                "PageDown/34", "ArrowUp/38", windows ? "//191" : "//111", windows ? "End/35" : "1/97", "Shift/16").toString();
        String got = settled("'[' + keys.map(k => k.replace(/\\/[^/]*\\/(\\d+)$/, '/$1')).join(', ') + ']'", want);
        System.out.println("keys as key/code/keyCode: " + ask("keys.join('  ')"));
        check("key names", want, got);
        // Empty where the natives do not know the position. A wrong one would trigger a page's shortcuts.
        String code = ask("keys[1].split('/')[1]");
        check("key position of 1", "Digit1 or none", "Digit1".equals(code) || "".equals(code) ? "Digit1 or none" : code);

        // As the mod does when the game stops: an open page, then everything goes.
        page.close(true);
        client.dispose();
        app.dispose();
        waitFor(() -> CefApp.getState() == CefApp.CefAppState.TERMINATED, 5_000);
        check("Chromium stopped", "TERMINATED", CefApp.getState().toString());
        // On Linux, Chromium's zygotes end with this process: run.sh looks for them after it.
        long until = System.currentTimeMillis() + 5_000;
        while (!platform.isLinux() && helpers() > 0 && System.currentTimeMillis() < until) Thread.sleep(50);
        if (!platform.isLinux()) check("helper processes left", "0", String.valueOf(helpers()));

        System.out.println(failures == 0 ? "PASSED" : failures + " FAILED");
        System.out.flush();
        // halt: a crash on the way out is the game's own shutdown, checked by hand.
        Runtime.getRuntime().halt(failures == 0 ? 0 : 1);
    }

    private static long helpers() {
        return ProcessHandle.current().descendants().filter(p -> p.info().command().orElse("").contains("jcef")).count();
    }

    /** Ctrl and a letter. On a Mac Cmd, which the mod turns into the page's own edit commands. */
    private static void shortcut(McefPlatform platform, int sdl) {
        page.key(sdl, platform.isMacOS() ? CMD : CTRL);
        if (!platform.isMacOS()) return;
        CefFrame frame = page.getFocusedFrame();
        switch (McefKeys.macEdit(sdl, CMD)) {
            case COPY -> frame.copy();
            case PASTE -> frame.paste();
            case SELECT_ALL -> frame.selectAll();
            default -> throw new IllegalStateException();
        }
    }

    private static void text(String what, String want) throws Exception {
        check(what, want, settled("t.value", want));
    }

    /** What the page answers, once it is {@code want} or two seconds are over. */
    private static String settled(String js, String want) throws Exception {
        String[] last = new String[1];
        waitFor(() -> want.equals(last[0] = ask(js)), 2_000);
        return last[0];
    }

    private static void check(String what, String want, String got) {
        boolean ok = want.equals(got);
        if (!ok) failures++;
        System.out.println((ok ? "ok    " : "FAIL  ") + what + (ok ? "" : ": wanted " + want + ", got " + got));
    }

    private interface Condition {
        boolean met() throws Exception;
    }

    private static void waitFor(Condition condition, long ms) throws Exception {
        long until = System.currentTimeMillis() + ms;
        while (!condition.met() && System.currentTimeMillis() < until) pump();
    }

    private static void pump() throws InterruptedException {
        app.N_DoMessageLoopWork();
        Thread.sleep(5);
    }

    private static String ask(String js) throws Exception {
        answer = null;
        page.executeJavaScript("window.cefQuery && window.cefQuery({request: 'x' + (" + js + ")})", "smoke", 0);
        long until = System.currentTimeMillis() + 500;
        while (answer == null && System.currentTimeMillis() < until) pump();
        return answer == null ? null : answer.substring(1);
    }
}
