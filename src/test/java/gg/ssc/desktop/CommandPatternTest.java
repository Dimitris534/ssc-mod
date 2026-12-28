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
        // In SSC-OS the file lives in packages/shared; the public ssc-mod repository gets
        // a copy at its root from scripts/publish-mod-source.ps1.
        Path monorepo = Path.of("../../packages/shared/command-patterns.json");
        Path file = Files.exists(monorepo) ? monorepo : Path.of("command-patterns.json");
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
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
    void chatCommandsNeverFit() throws IOException {
        for (JsonElement e : vectors().getAsJsonArray("chat")) {
            assertEquals(null, CommandPattern.parse(e.getAsString()), e.getAsString());
            assertEquals(null, CommandPattern.parse("minecraft:" + e.getAsString() + " <to:player>"), e.getAsString());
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
