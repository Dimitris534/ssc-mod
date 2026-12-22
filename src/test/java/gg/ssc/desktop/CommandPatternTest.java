package gg.ssc.desktop;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The same vectors the API's command-patterns test runs, so the mod and SSC agree. */
class CommandPatternTest {
    private static JsonObject vectors() throws IOException {
        return JsonParser.parseString(Files.readString(Path.of("../../packages/shared/command-patterns.json"))).getAsJsonObject();
    }

    @Test
    void patternsAreValidOrNot() throws IOException {
        for (JsonElement e : vectors().getAsJsonArray("patterns")) {
            JsonObject v = e.getAsJsonObject();
            String pattern = v.get("pattern").getAsString();
            assertEquals(v.get("valid").getAsBoolean(), CommandPattern.parse(pattern) != null, pattern);
        }
    }

    @Test
    void commandsFitOrNot() throws IOException {
        for (JsonElement e : vectors().getAsJsonArray("commands")) {
            JsonObject v = e.getAsJsonObject();
            BigDecimal got = CommandPattern.match(v.get("pattern").getAsString(), v.get("command").getAsString());
            String want = v.get("money").isJsonNull() ? null : v.get("money").getAsBigDecimal().stripTrailingZeros().toPlainString();
            assertEquals(want, got == null ? null : got.stripTrailingZeros().toPlainString(), v.get("command").getAsString());
        }
    }
}
