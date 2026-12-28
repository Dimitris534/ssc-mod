package gg.ssc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** A link token signs its holder in to SSC: where it is kept, and who gets it. */
class TokensTest {
    private static final String SSC = "https://ssc.example";
    private static final UUID STEVE = UUID.fromString("8667ba71-b85a-4004-af54-457a9734eed7");
    private static final String KEY = Tokens.key(SSC, STEVE);

    @TempDir
    Path dir;

    private Tokens open() {
        return new Tokens(dir.resolve("SSC/tokens.json"), Tokens.Dpapi.available() ? new Tokens.Dpapi() : new Tokens.Plain());
    }

    @Test
    void keepsATokenBetweenGames() throws IOException {
        open().put(KEY, "secret-token");
        assertEquals("secret-token", open().token(KEY));
        open().put(KEY, null);
        assertNull(open().token(KEY));
    }

    @Test
    void anotherAddressNeverGetsTheToken() throws IOException {
        Tokens t = open();
        t.put(KEY, "secret-token");
        assertNull(t.token(Tokens.key("https://evil.example", STEVE)));
        assertNull(t.token(Tokens.key("https://ssc.example.evil.example", STEVE)));
        assertNull(t.token(Tokens.key("http://ssc.example", STEVE)), "not over plain http either");
        assertEquals("secret-token", t.token(Tokens.key("https://SSC.example/", STEVE)));
    }

    @Test
    void windowsKeepsItEncrypted() throws IOException {
        assumeTrue(Tokens.Dpapi.available());
        open().put(KEY, "secret-token");
        String file = Files.readString(dir.resolve("SSC/tokens.json"));
        assertFalse(file.contains("secret-token"));
        String data = file.replaceAll(".*\"data\":\"([^\"]+)\".*", "$1").replace("\\u003d", "=");
        assertFalse(new String(java.util.Base64.getDecoder().decode(data), java.nio.charset.StandardCharsets.ISO_8859_1).contains("secret-token"));
    }

    @Test
    void elsewhereOnlyTheOwnerReadsIt() throws IOException {
        assumeTrue(!Tokens.Dpapi.available());
        open().put(KEY, "secret-token");
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("SSC/tokens.json"))));
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("SSC"))));
    }

    @Test
    void aTokenFromTheGameFolderIsMarkedForReplacing() throws IOException {
        Tokens t = open();
        t.adopt(SSC, Map.of(Config.key(STEVE), "old-token"));
        assertEquals("old-token", open().token(KEY));
        assertTrue(open().replaceDue(KEY));
        t.put(KEY, "new-token");
        assertFalse(open().replaceDue(KEY));
        // A second game folder with an older copy does not bring it back.
        open().adopt(SSC, Map.of(Config.key(STEVE), "older-token"));
        assertEquals("new-token", open().token(KEY));
        assertFalse(open().replaceDue(KEY));
    }

    @Test
    void aRefusedTokenDoesNotTakeANewerOneWithIt() throws IOException {
        Tokens t = open();
        t.put(KEY, "old-token");
        open().put(KEY, "new-token");
        assertFalse(t.drop(KEY, "old-token"));
        assertEquals("new-token", t.token(KEY));
        assertTrue(t.drop(KEY, "new-token"));
        assertNull(open().token(KEY));
    }

    @Test
    void aFileFromAnotherComputerMeansLinkingAgain() throws IOException {
        Files.createDirectories(dir.resolve("SSC"));
        for (String bad : new String[]{"", "not json", "{}", "{\"seal\":\"windows\",\"data\":\"AAAA\"}", "{\"seal\":\"owner-only\",\"data\":\"%%\"}"}) {
            Files.writeString(dir.resolve("SSC/tokens.json"), bad);
            assertNull(open().token(KEY), bad);
        }
        open().put(KEY, "fresh");
        assertEquals("fresh", open().token(KEY));
    }
}
