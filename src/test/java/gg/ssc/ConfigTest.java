package gg.ssc;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigTest {
    private static Config read(String json) {
        return new Gson().fromJson(json, Config.class);
    }

    @Test
    void theConfigFileHoldsNoToken() {
        assertFalse(new Gson().toJson(new Config()).contains("token"));
    }

    @Test
    void theDesktopIsOnUnlessThePlayerTurnsItOff() {
        assertFalse(new Config().desktopOff);
        assertFalse(read("{}").desktopOff);
        // What every config saved before 0.3.5 holds, chosen or not.
        assertFalse(read("{\"desktop\": false}").desktopOff);
        assertTrue(read("{\"desktopOff\": true}").desktopOff);
    }
}
