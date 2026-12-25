package gg.ssc.ui;

import gg.ssc.Config;
import gg.ssc.SscClient;
import gg.ssc.capture.RegisterMode;
import gg.ssc.desktop.Chromium;
import gg.ssc.desktop.ChromiumFiles;
import gg.ssc.link.Link;
import net.minecraft.client.Minecraft;

/**
 * The few screens the mod draws itself (ADR-0043): Welcome, Link account, which has to
 * come before the desktop can sign in, and DesktopStatus, which says why the desktop
 * isn't open. Everything else is the SSC desktop.
 */
public final class Screens {
    private Screens() {}

    /** The SSC key and /ssc: the link code until linked, then the SSC desktop, or why it can't open. */
    public static void openSsc() {
        Look.refresh();
        if (!Link.linked()) Minecraft.getInstance().gui.setScreen(new LinkAccount());
        else if (ChromiumFiles.ready()) Chromium.openDesktop();
        else Minecraft.getInstance().gui.setScreen(new DesktopStatus(null));
    }

    private static void copy(String text) {
        Minecraft.getInstance().keyboardHandler.setClipboard(text);
        Toasts.show("copy", "Copied", text);
    }

    // ---------- Welcome ----------

    /** On joining a server with the mod, until Never show this again. OK, the X and Esc close it until the next join. */
    public static final class Welcome extends SscScreen {
        public Welcome() { super("Welcome"); }

        @Override
        protected void body(Ui ui) {
            String key = SscClient.keyName();
            ui.title("Open SSC any time");
            ui.keycap(key);
            ui.sub("Press " + key + " or type /ssc. You can change the key in Controls, under SSC.");
            ui.footer(new Ui.Btn("Never show this again", () -> {
                Config.get().welcomeHidden = true;
                Config.get().save();
                onClose();
            }), new Ui.Btn("OK", this::onClose));
        }
    }

    // ---------- Link account ----------

    /** The device code to enter on the website. It closes by itself once the code is entered. */
    public static final class LinkAccount extends SscScreen {
        public LinkAccount() { super("Link account"); }

        @Override
        protected void init() {
            if (Link.state() != Link.State.WAITING) Link.start();
        }

        @Override
        public void tick() {
            if (Link.state() == Link.State.LINKED) onClose();
        }

        @Override
        public void removed() {
            super.removed();
            if (Link.state() == Link.State.WAITING) Link.cancel();
        }

        @Override
        protected void body(Ui ui) {
            ui.title("Link your Minecraft account");
            String code = Link.userCode();
            switch (Link.state()) {
                case WAITING -> {
                    ui.big(code == null ? "...." : code, false);
                    ui.sub("Enter it on the SSC website: Account, Link account");
                    long left = Math.max(0, Link.expiresAt() - System.currentTimeMillis()) / 1000;
                    ui.sub("Waiting for the code. Expires in " + left / 60 + ":" + String.format("%02d", left % 60));
                    ui.footer(new Ui.Btn("Copy code", () -> { if (code != null) copy(code); }));
                }
                case FAILED -> {
                    ui.big(code == null ? "----" : code, true);
                    ui.sub(Link.problem() == null ? "This code expired" : Link.problem());
                    ui.footer(new Ui.Btn("New code", Link::start));
                }
                default -> {
                    ui.big("....", true);
                    ui.sub("Getting a code from SSC");
                }
            }
        }
    }

    // ---------- the desktop isn't open ----------

    /**
     * The SSC desktop's download as a progress bar, or what went wrong. When the
     * download ends while this is open, the desktop opens in its place.
     */
    public static final class DesktopStatus extends SscScreen {
        private String problem;
        private boolean opening;
        // The dev preview's fixed state, else null.
        private ChromiumFiles.State sample;

        /** problem: why opening the desktop failed, or null to show the download. */
        public DesktopStatus(String problem) {
            super("SSC");
            this.problem = problem;
        }

        /** For the dev preview: the screen in a given state. */
        public static DesktopStatus sample(ChromiumFiles.State state) {
            DesktopStatus d = new DesktopStatus(null);
            d.sample = state;
            return d;
        }

        private ChromiumFiles.State state() {
            return sample != null ? sample : ChromiumFiles.state();
        }

        @Override
        public void tick() {
            if (sample == null && problem == null && !opening && ChromiumFiles.ready()) open();
        }

        private void open() {
            problem = null;
            opening = true;
            Chromium.openDesktop();
        }

        @Override
        protected void body(Ui ui) {
            // Register mode is stopped from the desktop, so it needs a way out here too.
            Ui.Btn other = RegisterMode.on()
                    ? new Ui.Btn("Stop registering", RegisterMode::stop)
                    : new Ui.Btn("Open SSC website", () -> openUrl(webRoot()));
            if (opening) {
                ui.title("Opening the SSC desktop");
                return;
            }
            if (problem != null) {
                ui.title("The SSC desktop didn't open");
                ui.sub(problem);
                ui.footer(other, new Ui.Btn("Try again", this::open));
                return;
            }
            if (sample == null && !ChromiumFiles.enabled()) {
                ui.title("The SSC desktop is turned off");
                ui.sub("To use it, set \"desktopOff\" to false in config/ssc.json and restart the game.");
                ui.footer(other);
                return;
            }
            switch (state()) {
                case FAILED -> {
                    ui.title("The SSC desktop didn't download");
                    ui.sub("Check your internet connection and free disk space, then try again.");
                    ui.footer(other, new Ui.Btn("Try again", ChromiumFiles::prepare));
                }
                case UNSUPPORTED -> {
                    ui.title("The SSC desktop doesn't run on this computer");
                    ui.sub("It needs Windows or Linux with a 64-bit Intel or AMD processor, or a Mac with macOS 13 or newer.");
                    ui.footer(other);
                }
                default -> {
                    float done = sample != null ? 0.4f : ChromiumFiles.progress();
                    ui.title("Getting the SSC desktop ready");
                    ui.progress(done);
                    ui.sub((ChromiumFiles.unpacking() ? "Unpacking, " : "Downloading, ") + (int) (done * 100) + "%");
                    ui.sub("You can close this and keep playing. Press " + SscClient.keyName() + " to check on it.");
                    ui.footer(other);
                }
            }
        }
    }
}
