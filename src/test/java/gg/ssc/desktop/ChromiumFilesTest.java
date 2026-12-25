package gg.ssc.desktop;

import gg.ssc.mcef.McefPlatform;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChromiumFilesTest {
    @Test
    void everySupportedSystemHasItsOwnPin() {
        assertEquals(Set.of(McefPlatform.WINDOWS_AMD64, McefPlatform.LINUX_AMD64,
                McefPlatform.MACOS_ARM64, McefPlatform.MACOS_AMD64), ChromiumFiles.PINS.keySet());
        ChromiumFiles.PINS.forEach((platform, pin) -> {
            assertTrue(pin.url().endsWith("/" + platform.getNormalizedName() + ".tar.gz"), pin.url());
            assertTrue(pin.sha256().matches("[0-9a-f]{64}"), pin.sha256());
        });
        assertEquals(4, ChromiumFiles.PINS.values().stream().map(p -> p.sha256()).distinct().count());
    }
}
