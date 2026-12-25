# java-cef, as SSC builds it

This folder is CinemaMod's java-cef (BSD licence, `LICENSE.txt`), branch `6533`, commit `dc9a9d057e8fe1f80329ba47206df5bc6b894cc3`, without its Java tests, jogamp and junit. SSC builds Chromium for the in-game desktop from it (ADR-0043), built against CEF 158 (`CEF_VERSION` in `CMakeLists.txt`, Chromium 158.0.8127.108).

- The build runs in GitHub Actions: `.github/workflows/chromium.yml`, started by hand.
- It makes one `<platform>.tar.gz` per platform, trimmed to the `en-US` locale, with its SHA-256. The files are served from the old PC and pinned in `apps/mod/src/main/java/gg/ssc/desktop/ChromiumFiles.java`.
- `smoke/run.sh <platform>.tar.gz` checks an archive without Minecraft: the mod's own code downloads, unpacks and starts it, and a page has to draw, take keys, text and a click, and close cleanly. The workflow runs it on every system and uploads only archives that pass.
- The mod compiles java-cef's Java from `java/` here, so the Java side always matches the natives built from the same tree. Change both in one commit, rebuild, republish, and update the pins.
- SSC's changes to this tree are listed below, newest first.

## SSC changes

- `native/context.cpp`, Linux: `external_message_pump` is off. CEF's external pump does not read the X11 connection, so pasting froze the page. The mod pumps Chromium every frame itself.
- `native/CefBrowser_N.cpp`, Linux and Mac: typed text goes to the page as the character it is. It used to pass through the key tables, which dropped every letter outside US ASCII on a Mac and read `ą` as Delete. Home, End, Page Up, Page Down, Insert, the F keys, the number pad and the modifier keys now have native keys.
- `native/util_mac.mm`: `N_DoMessageLoopWork` works at once when called on the main thread, which Minecraft's render thread is, instead of queueing the work.
- `native/CMakeLists.txt`, Mac: CMake lays out `jcef_app.app` itself. Upstream runs `ant`, which also builds a sample app from the Java tests, jogamp and junit that are not in this tree.
- Upstream java-cef's c02c889 (CEF 158), 98c9981 (Mac signing, without sealing the outer app, which has no executable) and 1f33eb0 (Mac mouse monitor starts with the first windowed browser). Their docs and `tools/` changes are left out.
- `native/CefBrowser_N.h`: `N_CreateBrowser` declared with the 9 parameters its definition and the Java side use. CinemaMod's header still had the AWT `Component` parameter, so the definition became a C++ overload with a mangled name, the JNI symbol was never exported, and no browser could be created.
- `java/org/cef/CefApp.java`: on Windows, `d3dcompiler_47.dll`, `libGLESv2.dll` and `libEGL.dll` load only if the build has them. CEF 152 no longer ships the last two, and loading them by name stopped Chromium from starting.
- Upstream java-cef's (chromiumembedded) commits from CEF 127 to CEF 152, applied in order, Java tests left out: 8b4225a, 7e0ef9d, 1770317, ca49ada, 68943f2, 1c58cbd, 4902869, abb2bd0, 1695c32, d048c6a, 2caef5a, 7ac5c1f, 87438f9, 18381e5, cffac27, d3de827, 15a0250, 17e805a. Hunks that met CinemaMod's changes were merged by hand; the devtools pop-up from 7e0ef9d was left out, since this off-screen fork has no devtools window.
- `cmake/DownloadCEF.cmake` takes `.tar.xz` or `.tar.bz2`, whichever CEF's server has.
- `CMakeLists.txt`: a failed clang-format download is a warning, not an error. Its old gsutil fails on Python 3.12, and a build does not need clang-format.
- `tools/make_version_header.py`: outside a git checkout of its own, the version header uses the upstream commit `dc9a9d0`.
- `cmake/DownloadCEF.cmake`: CEF's minimal distribution (`.tar.xz`) comes from CEF's own build server (`cef-builds.spotifycdn.com`) with its published SHA-1 checked, and a failed download or extraction stops the build. CinemaMod's mirror held only the versions it used and nothing was checked.
