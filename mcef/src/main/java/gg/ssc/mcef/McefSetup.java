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
 * Added by SSC (2026): how Chromium is started, taken out of Mcef so that the
 * smoke test (java-cef/smoke) starts it the same way without Minecraft.
 */
package gg.ssc.mcef;

import org.cef.CefSettings;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

/** Chromium's switches, settings and files. Uses no Minecraft class. */
final class McefSetup {
    private McefSetup() {}

    /** Chromium's switches (ADR-0043): lean, and never --disable-web-security. */
    static final String[] SWITCHES = {
            "--off-screen-frame-rate=30",
            "--disable-extensions",
            "--disable-background-networking",
            "--disable-component-update",
            "--disable-sync",
            "--disable-default-apps",
            "--no-first-run",
            "--lang=en-US",
    };

    static CefSettings settings(Path cache) {
        CefSettings settings = new CefSettings();
        settings.windowless_rendering_enabled = true;
        // On Windows Chromium reads the game's own launch arguments, and with Minecraft's
        // --version it refuses to start. SWITCHES still reach it, through java-cef's app handler.
        settings.command_line_args_disabled = true;
        settings.cache_path = cache.toAbsolutePath().toString();
        settings.locale = "en-US";
        settings.user_agent_product = "SSC-desktop/1";
        return settings;
    }

    /** Points java-cef at the files unpacked under {@code libraries}/&lt;platform&gt; and makes its helpers executable. */
    static void useFiles(McefPlatform platform, Path libraries) throws IOException {
        Path jcef = libraries.resolve(platform.getNormalizedName()).toAbsolutePath();
        System.setProperty("jcef.path", jcef.toString());
        if (platform.isLinux()) executable(jcef.resolve("jcef_helper"));
        if (platform.isMacOS()) {
            // One helper app per kind of process. Which kinds there are depends on the CEF version.
            try (DirectoryStream<Path> apps = Files.newDirectoryStream(jcef.resolve("jcef_app.app/Contents/Frameworks"), "*.app")) {
                for (Path app : apps) {
                    String name = app.getFileName().toString();
                    executable(app.resolve("Contents/MacOS").resolve(name.substring(0, name.length() - ".app".length())));
                }
            }
        }
    }

    private static void executable(Path file) throws IOException {
        Files.setPosixFilePermissions(file, Set.of(
                PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
    }
}
