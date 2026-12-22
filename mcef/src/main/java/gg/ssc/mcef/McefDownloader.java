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
 * Modified by SSC (2026): rewritten. The archive's SHA-256 is pinned by the
 * caller and checked before anything is unpacked (upstream fetched the hash
 * from the same server as the file), no archive entry may land outside the
 * target folder, and an interrupted download resumes where it stopped.
 */
package gg.ssc.mcef;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Fetches and unpacks a pinned Chromium build. Blocking: never on the game thread. */
public final class McefDownloader {
    private McefDownloader() {}

    /** Where the archive for this platform is, and the SHA-256 it must have. */
    public record Pin(String url, String sha256) {}

    public interface Progress {
        void update(String task, float fraction);
    }

    private static final String MARKER = "installed.sha256";

    /** True when {@code dir} already holds the build with this pin. */
    public static boolean installed(Pin pin, Path dir) {
        try {
            Path marker = dir.resolve(MARKER);
            return Files.exists(marker) && Files.readString(marker).trim().equalsIgnoreCase(pin.sha256());
        } catch (IOException e) {
            return false;
        }
    }

    public static void ensure(Pin pin, Path dir, Progress progress) throws IOException {
        if (installed(pin, dir)) return;
        Files.createDirectories(dir);
        // Named by the pin, so a part of another build is never resumed.
        Path archive = dir.resolve("download-" + pin.sha256().substring(0, 12).toLowerCase() + ".tar.gz.part");
        // A part file left by an interrupted download stays, so the next try resumes it.
        String actual = download(pin.url(), archive, progress);
        if (!actual.equalsIgnoreCase(pin.sha256())) {
            Files.deleteIfExists(archive);
            throw new IOException("The Chromium download does not match its pinned SHA-256");
        }
        try {
            Files.deleteIfExists(dir.resolve(MARKER));
            clearOldBuild(dir, archive);
            unpack(archive, dir, progress);
            Files.writeString(dir.resolve(MARKER), pin.sha256().toLowerCase());
        } finally {
            Files.deleteIfExists(archive);
        }
    }

    private static String download(String url, Path to, Progress progress) throws IOException {
        MessageDigest sha = sha256();
        long have = Files.exists(to) ? Files.size(to) : 0;
        if (have > 0) {
            // Hash what is already here, then ask only for the rest.
            try (InputStream in = Files.newInputStream(to)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) sha.update(buf, 0, n);
            }
        }
        HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
        c.setConnectTimeout(15_000);
        c.setReadTimeout(60_000);
        if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        try {
            int status = c.getResponseCode();
            boolean resumed = have > 0 && status == 206;
            if (status != 200 && !resumed) throw new IOException("Chromium download answered " + status);
            if (!resumed && have > 0) {
                // The server sent the whole file: start the hash and the file again.
                sha = sha256();
                have = 0;
            }
            long size = have + c.getContentLengthLong();
            try (InputStream in = new BufferedInputStream(c.getInputStream());
                 OutputStream out = resumed
                         ? Files.newOutputStream(to, java.nio.file.StandardOpenOption.APPEND)
                         : Files.newOutputStream(to)) {
                byte[] buf = new byte[64 * 1024];
                long done = have;
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    sha.update(buf, 0, n);
                    done += n;
                    if (size > 0) progress.update("download", (float) done / size);
                }
            }
            return HexFormat.of().formatHex(sha.digest());
        } finally {
            c.disconnect();
        }
    }

    private static void unpack(Path archive, Path dir, Progress progress) throws IOException {
        Path root = dir.toAbsolutePath().normalize();
        long total = Files.size(archive);
        try (InputStream file = Files.newInputStream(archive);
             CountingInputStream counted = new CountingInputStream(file);
             TarArchiveInputStream tar = new TarArchiveInputStream(new GzipCompressorInputStream(new BufferedInputStream(counted)))) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) {
                Path out = root.resolve(entry.getName()).normalize();
                if (!out.startsWith(root)) throw new IOException("Archive entry outside the Chromium folder: " + entry.getName());
                if (entry.isDirectory()) {
                    Files.createDirectories(out);
                    continue;
                }
                if (!entry.isFile()) continue; // no links or devices
                Files.createDirectories(out.getParent());
                Files.copy(tar, out, StandardCopyOption.REPLACE_EXISTING);
                progress.update("unpack", (float) counted.count / total);
            }
        }
    }

    /** Removes an earlier build's files, so none of them mix with the new one. Keeps the download and the browser cache. */
    private static void clearOldBuild(Path dir, Path keep) throws IOException {
        try (var entries = Files.list(dir)) {
            for (Path p : (Iterable<Path>) entries::iterator) {
                if (p.equals(keep) || p.getFileName().toString().equals("cache")) continue;
                if (Files.isDirectory(p)) {
                    try (var walk = Files.walk(p)) {
                        for (Path q : (Iterable<Path>) walk.sorted(java.util.Comparator.reverseOrder())::iterator)
                            Files.deleteIfExists(q);
                    }
                } else {
                    Files.deleteIfExists(p);
                }
            }
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class CountingInputStream extends java.io.FilterInputStream {
        long count;

        CountingInputStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) count++;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) count += n;
            return n;
        }
    }
}
