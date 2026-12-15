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

    public static Reply call(String method, String path, JsonObject body, String token, String etag) throws IOException {
        URI uri = URI.create(Config.get().apiUrl.replaceAll("/+$", "") + "/mod" + path);
        HttpURLConnection c = (HttpURLConnection) uri.toURL().openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestProperty("User-Agent", AGENT);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("Accept-Encoding", "gzip");
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
            if (etag != null) c.setRequestProperty("If-None-Match", etag);
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(bytes.length);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(bytes);
                }
            }
            int status = c.getResponseCode();
            return new Reply(status, read(c, status), c.getHeaderField("ETag"));
        } finally {
            c.disconnect();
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
