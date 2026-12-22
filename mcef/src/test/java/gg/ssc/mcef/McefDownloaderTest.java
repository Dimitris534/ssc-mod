package gg.ssc.mcef;

import com.sun.net.httpserver.HttpServer;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The downloader runs code fetched from the internet: it must refuse anything that is not the pinned build. */
class McefDownloaderTest {
    @TempDir
    Path dir;

    private HttpServer server;
    private final AtomicReference<byte[]> body = new AtomicReference<>();
    private final AtomicReference<String> lastRange = new AtomicReference<>();
    private final AtomicInteger requests = new AtomicInteger();

    @BeforeEach
    void serve() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/build.tar.gz", ex -> {
            requests.incrementAndGet();
            byte[] all = body.get();
            String range = ex.getRequestHeaders().getFirst("Range");
            lastRange.set(range);
            int from = 0;
            int status = 200;
            if (range != null && range.startsWith("bytes=")) {
                from = Integer.parseInt(range.substring(6, range.length() - 1));
                status = 206;
            }
            ex.sendResponseHeaders(status, all.length - from);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(all, from, all.length - from);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/build.tar.gz";
    }

    private static byte[] tarGz(String name, String content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new GzipCompressorOutputStream(bytes))) {
            byte[] data = content.getBytes(StandardCharsets.UTF_8);
            TarArchiveEntry e = new TarArchiveEntry(name);
            e.setSize(data.length);
            tar.putArchiveEntry(e);
            tar.write(data);
            tar.closeArchiveEntry();
        }
        return bytes.toByteArray();
    }

    private static String sha(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static final McefDownloader.Progress QUIET = (task, fraction) -> {};

    @Test
    void installsThePinnedBuildOnce() throws Exception {
        byte[] archive = tarGz("windows_amd64/libcef.dll", "chromium");
        body.set(archive);
        McefDownloader.Pin pin = new McefDownloader.Pin(url(), sha(archive));

        McefDownloader.ensure(pin, dir, QUIET);
        assertEquals("chromium", Files.readString(dir.resolve("windows_amd64/libcef.dll")));
        assertTrue(McefDownloader.installed(pin, dir));

        McefDownloader.ensure(pin, dir, QUIET);
        assertEquals(1, requests.get(), "an installed build is not fetched again");
    }

    @Test
    void aNewBuildReplacesTheOldOneWhole() throws Exception {
        Files.createDirectories(dir.resolve("windows_amd64/locales"));
        Files.writeString(dir.resolve("windows_amd64/locales/de.pak"), "old build");
        Files.createDirectories(dir.resolve("cache"));
        Files.writeString(dir.resolve("cache/cookies"), "keep");
        byte[] archive = tarGz("windows_amd64/libcef.dll", "new build");
        body.set(archive);

        McefDownloader.ensure(new McefDownloader.Pin(url(), sha(archive)), dir, QUIET);
        assertFalse(Files.exists(dir.resolve("windows_amd64/locales/de.pak")), "old files are gone");
        assertEquals("new build", Files.readString(dir.resolve("windows_amd64/libcef.dll")));
        assertEquals("keep", Files.readString(dir.resolve("cache/cookies")));
    }

    @Test
    void refusesAnArchiveThatIsNotThePinnedOne() throws Exception {
        byte[] archive = tarGz("windows_amd64/libcef.dll", "chromium");
        body.set(tarGz("windows_amd64/libcef.dll", "something else"));
        McefDownloader.Pin pin = new McefDownloader.Pin(url(), sha(archive));

        assertThrows(IOException.class, () -> McefDownloader.ensure(pin, dir, QUIET));
        assertFalse(Files.exists(dir.resolve("windows_amd64/libcef.dll")), "nothing is unpacked");
        assertFalse(McefDownloader.installed(pin, dir));
        try (var files = Files.list(dir)) {
            assertEquals(0, files.count(), "the bad download is deleted");
        }
    }

    @Test
    void refusesEntriesOutsideItsFolder() throws Exception {
        byte[] archive = tarGz("../escaped.txt", "nope");
        body.set(archive);
        McefDownloader.Pin pin = new McefDownloader.Pin(url(), sha(archive));

        assertThrows(IOException.class, () -> McefDownloader.ensure(pin, dir, QUIET));
        assertFalse(Files.exists(dir.getParent().resolve("escaped.txt")));
        assertFalse(McefDownloader.installed(pin, dir));
    }

    @Test
    void resumesAnInterruptedDownload() throws Exception {
        byte[] archive = tarGz("windows_amd64/libcef.dll", "chromium ".repeat(5000));
        body.set(archive);
        String hash = sha(archive);
        McefDownloader.Pin pin = new McefDownloader.Pin(url(), hash);
        // What an interrupted run left: the first half, under the pin's part name.
        int half = archive.length / 2;
        Path part = dir.resolve("download-" + hash.substring(0, 12) + ".tar.gz.part");
        Files.write(part, java.util.Arrays.copyOf(archive, half));

        McefDownloader.ensure(pin, dir, QUIET);
        assertEquals("bytes=" + half + "-", lastRange.get());
        assertTrue(McefDownloader.installed(pin, dir));
        assertFalse(Files.exists(part));
    }
}
