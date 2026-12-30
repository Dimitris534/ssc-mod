package gg.ssc.io;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.ssc.Config;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;

/**
 * Calls to the SSC API's /mod routes, on the ssc-io thread. Blocking
 * HttpURLConnection, because java.net.http.HttpClient starts threads of its own
 * (ADR-0023).
 */
public final class Api {
    private Api() {}

    private static final int TIMEOUT_MS = 15_000;
    private static final String AGENT = "SSC-mod/" + FabricLoader.getInstance()
            .getModContainer("ssc").map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("dev");

    /** The status, the JSON body (empty when there is none) and the ETag, if one was sent. */
    public record Reply(int status, JsonObject body, String etag) {
        public boolean ok() { return status >= 200 && status < 300; }

        /** The API's sentence for the player, or the fallback. */
        public String reason(String fallback) {
            return body.has("reason") ? body.get("reason").getAsString() : fallback;
        }
    }

    /** SSC's own machine, for block screens: they call every few seconds, so not through the website in front of it (ADR-0075). */
    private static final String LIVE = "https://home-pc.tailbac3d7.ts.net";

    /** Where block screens call. A changed apiUrl counts for them too. */
    public static String live() {
        String set = Config.get().apiUrl;
        return set.equals(new Config().apiUrl) ? LIVE : set;
    }

    public static Reply call(String method, String path, JsonObject body, String token, String etag) throws IOException {
        return call(Config.get().apiUrl, method, path, body, token, etag);
    }

    public static Reply call(String host, String method, String path, JsonObject body, String token, String etag) throws IOException {
        HttpURLConnection c = open(host, method, path, token);
        try {
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("Accept-Encoding", "gzip");
            if (etag != null) c.setRequestProperty("If-None-Match", etag);
            if (body != null) send(c, "application/json", body.toString().getBytes(StandardCharsets.UTF_8));
            int status = c.getResponseCode();
            return new Reply(status, read(c, status), c.getHeaderField("ETag"));
        } finally {
            c.disconnect();
        }
    }

    /** The status and the raw answer, empty unless the status is 200. */
    public record Bytes(int status, byte[] body) {}

    /** A call that sends or gets raw bytes: the pictures of block screens. Reads {@code most} bytes at most. */
    public static Bytes bytes(String host, String method, String path, byte[] body, String token, int most) throws IOException {
        HttpURLConnection c = open(host, method, path, token);
        try {
            if (body != null) send(c, "application/octet-stream", body);
            int status = c.getResponseCode();
            if (status != 200) return new Bytes(status, new byte[0]);
            try (InputStream in = c.getInputStream()) {
                return new Bytes(status, in.readNBytes(most));
            }
        } finally {
            c.disconnect();
        }
    }

    private static HttpURLConnection open(String host, String method, String path, String token) throws IOException {
        URI uri = URI.create(host.replaceAll("/+$", "") + "/mod" + path);
        HttpURLConnection c = (HttpURLConnection) uri.toURL().openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setRequestProperty("User-Agent", AGENT);
        if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
        return c;
    }

    private static void send(HttpURLConnection c, String type, byte[] bytes) throws IOException {
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(bytes.length);
        c.setRequestProperty("Content-Type", type);
        try (OutputStream out = c.getOutputStream()) {
            out.write(bytes);
        }
    }

    private static JsonObject read(HttpURLConnection c, int status) throws IOException {
        InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null || status == 304 || status == 204) return new JsonObject();
        if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
        try (InputStreamReader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            JsonElement e = JsonParser.parseReader(r);
            return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
        } catch (RuntimeException e) {
            return new JsonObject();
        }
    }
}
