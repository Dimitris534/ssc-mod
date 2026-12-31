package gg.ssc;

import com.google.gson.Gson;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The link tokens, one per SSC address and Minecraft account (ADR-0072). A token
 * signs its holder in to SSC, so it stays out of the game folder, which players
 * zip up and share: the file sits in the computer account's own data folder.
 * On Windows it is encrypted for that account; elsewhere only that account may
 * read it. Each token is kept under the SSC address that issued it and is never
 * handed out for another one. Loads no net.minecraft class.
 */
public final class Tokens {
    /** Turns the file's text into something only this computer account reads. */
    interface Seal {
        String name();
        byte[] close(byte[] plain) throws Exception;
        byte[] open(byte[] sealed) throws Exception;
    }

    /** What the file holds: how it is sealed, and the sealed JSON of {@link Data}. */
    private static final class Sealed {
        String seal;
        String data;
    }

    private static final class Data {
        Map<String, String> tokens = new HashMap<>();
        /** Tokens that once sat in config/ssc.json: SSC replaces each on the next join. */
        Set<String> replace = new HashSet<>();
    }

    private static final Gson GSON = new Gson();
    private static Tokens shared;

    private final Path file;
    private final Seal seal;
    private Data data;

    Tokens(Path file, Seal seal) {
        this.file = file;
        this.seal = seal;
    }

    static synchronized Tokens get() {
        if (shared == null) shared = new Tokens(folder().resolve("tokens.json"), Dpapi.available() ? new Dpapi() : new Plain());
        return shared;
    }

    static String key(String apiUrl, UUID uuid) {
        return origin(apiUrl) + " " + Config.key(uuid);
    }

    /** scheme://host[:port] of the API; the text itself when it is not a web address. */
    private static String origin(String apiUrl) {
        try {
            URI u = URI.create(apiUrl.trim());
            if (u.getScheme() != null && u.getHost() != null)
                return (u.getScheme() + "://" + u.getHost()).toLowerCase(Locale.ROOT) + (u.getPort() == -1 ? "" : ":" + u.getPort());
        } catch (IllegalArgumentException ignored) {
            // Falls through to the text as it is.
        }
        return apiUrl;
    }

    synchronized String token(String key) {
        return data().tokens.get(key);
    }

    /** Whether the token once sat in the game folder and SSC has not replaced it yet. */
    synchronized boolean replaceDue(String key) {
        return data().replace.contains(key);
    }

    /** Keeps a token, or forgets it when {@code token} is null. */
    synchronized void put(String key, String token) throws IOException {
        data = null; // Another game open on this computer may have written since.
        if (token == null) data().tokens.remove(key);
        else data().tokens.put(key, token);
        data().replace.remove(key);
        save();
    }

    /** Forgets {@code refused} if it is still the token in use; false when a newer one took its place. */
    synchronized boolean drop(String key, String refused) {
        data = null;
        if (refused == null || !refused.equals(data().tokens.get(key))) return false;
        data().tokens.remove(key);
        data().replace.remove(key);
        try {
            save();
        } catch (IOException e) {
            LoggerFactory.getLogger("ssc").warn("[SSC] {}", e.getMessage());
        }
        return true;
    }

    /** Takes the tokens an older mod kept in config/ssc.json. A token already here is newer and stays. */
    synchronized void adopt(String apiUrl, Map<String, String> old) throws IOException {
        data = null;
        for (Map.Entry<String, String> e : old.entrySet()) {
            String key = origin(apiUrl) + " " + e.getKey();
            if (e.getValue() == null || data().tokens.putIfAbsent(key, e.getValue()) != null) continue;
            data().replace.add(key);
        }
        save();
    }

    private Data data() {
        if (data != null) return data;
        data = new Data();
        if (!Files.exists(file)) return data;
        try {
            Sealed s = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Sealed.class);
            if (s == null || s.data == null || !seal.name().equals(s.seal)) return data;
            byte[] plain = seal.open(Base64.getDecoder().decode(s.data));
            Data read = GSON.fromJson(new String(plain, StandardCharsets.UTF_8), Data.class);
            if (read != null && read.tokens != null) {
                data = read;
                if (data.replace == null) data.replace = new HashSet<>();
            }
        } catch (Exception | LinkageError e) {
            // Copied from another computer or account, or damaged: the player links again.
            // Only the kind of failure is logged, never the file's text.
            LoggerFactory.getLogger("ssc").warn("[SSC] saved links unreadable ({}), link again", e.getClass().getSimpleName());
        }
        return data;
    }

    private void save() throws IOException {
        Sealed s = new Sealed();
        s.seal = seal.name();
        try {
            s.data = Base64.getEncoder().encodeToString(seal.close(GSON.toJson(data).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception | LinkageError e) {
            throw new IOException("could not protect the saved links: " + e.getClass().getSimpleName());
        }
        Path dir = file.getParent();
        make(dir);
        // A temp file is made readable by its owner alone, and the move keeps that.
        Path tmp = Files.createTempFile(dir, "tokens", ".tmp");
        try {
            Files.writeString(tmp, GSON.toJson(s), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** Makes a folder that only this computer account can open. */
    public static void make(Path dir) throws IOException {
        if (dir.getFileSystem().supportedFileAttributeViews().contains("posix"))
            Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        else Files.createDirectories(dir);
    }

    /** The computer account's own data folder, never the game's. */
    public static Path folder() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        Path home = Path.of(System.getProperty("user.home", "."));
        if (os.contains("win")) {
            String local = System.getenv("LOCALAPPDATA");
            return (local == null || local.isBlank() ? home.resolve("AppData/Local") : Path.of(local)).resolve("SSC");
        }
        if (os.contains("mac")) return home.resolve("Library/Application Support/SSC");
        String state = System.getenv("XDG_STATE_HOME");
        return (state == null || state.isBlank() ? home.resolve(".local/state") : Path.of(state)).resolve("ssc");
    }

    /** Windows' own encryption for the signed-in account, through the JNA that Minecraft ships. */
    static final class Dpapi implements Seal {
        private static final int NO_PROMPT = 0x1; // CRYPTPROTECT_UI_FORBIDDEN

        static boolean available() {
            return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        }

        @Override
        public String name() { return "windows"; }

        @Override
        public byte[] close(byte[] plain) {
            return com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(plain, NO_PROMPT);
        }

        @Override
        public byte[] open(byte[] sealed) {
            return com.sun.jna.platform.win32.Crypt32Util.cryptUnprotectData(sealed, NO_PROMPT);
        }
    }

    /** Mac and Linux: not encrypted; the file's permissions keep other accounts out. */
    static final class Plain implements Seal {
        @Override
        public String name() { return "owner-only"; }
        @Override
        public byte[] close(byte[] plain) { return plain; }
        @Override
        public byte[] open(byte[] sealed) { return sealed; }
    }
}
