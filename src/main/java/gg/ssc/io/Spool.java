package gg.ssc.io;

import net.fabricmc.loader.api.FabricLoader;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Events waiting for SSC, one JSON line each in config/ssc/spool.jsonl, so a crash,
 * a drop or a restart loses nothing. Used only on the ssc-io thread, so no locks.
 *
 * The line count is kept in memory and the file is counted once, on first use;
 * an upload reads only the lines it sends (ADR-0023).
 */
public final class Spool {
    private Spool() {}

    /** Past this, the oldest shop_info lines go first. History lines are never dropped. */
    private static final int CAP = 20_000;
    private static final int DROP_ON_CAP = 1_000;
    private static final String SHOP_INFO = "\"kind\":\"shop_info\"";

    private static int lines = -1;

    public static int size() throws IOException {
        if (lines < 0) {
            lines = 0;
            if (Files.exists(path())) {
                try (BufferedReader r = Files.newBufferedReader(path(), StandardCharsets.UTF_8)) {
                    while (r.readLine() != null) lines++;
                }
            }
        }
        return lines;
    }

    public static void append(String json) throws IOException {
        size();
        Files.createDirectories(path().getParent());
        Files.writeString(path(), json + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        lines++;
        if (lines > CAP) dropOldestScans();
    }

    /** The first n lines, oldest first. */
    public static List<String> head(int n) throws IOException {
        List<String> out = new ArrayList<>(Math.min(n, size()));
        if (size() == 0) return out;
        try (BufferedReader r = Files.newBufferedReader(path(), StandardCharsets.UTF_8)) {
            String line;
            while (out.size() < n && (line = r.readLine()) != null) {
                if (!line.isBlank()) out.add(line);
            }
        }
        return out;
    }

    /** Drops the first n lines once SSC has them. */
    public static void dropHead(int n) throws IOException {
        if (n >= size()) {
            Files.deleteIfExists(path());
            lines = 0;
            return;
        }
        int[] seen = {0};
        rewrite(line -> seen[0]++ >= n);
        lines -= n;
    }

    private static void dropOldestScans() throws IOException {
        int[] dropped = {0};
        rewrite(line -> {
            if (dropped[0] < DROP_ON_CAP && line.contains(SHOP_INFO)) {
                dropped[0]++;
                return false;
            }
            return true;
        });
        lines -= dropped[0];
    }

    private interface Keep {
        boolean test(String line);
    }

    /** Streams the file through the filter into a temp file, then moves it over. */
    private static void rewrite(Keep keep) throws IOException {
        Path tmp = path().resolveSibling("spool.jsonl.tmp");
        try (BufferedReader r = Files.newBufferedReader(path(), StandardCharsets.UTF_8);
             BufferedWriter w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                if (keep.test(line)) {
                    w.write(line);
                    w.write('\n');
                }
            }
        }
        Files.move(tmp, path(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("ssc").resolve("spool.jsonl");
    }
}
