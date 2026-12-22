package gg.ssc;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The mod works only on the servers SSC lists (ADR-0044), so the address match must be exact. */
class StoneworksTest {
    private static final List<String> HOSTS = List.of("play.stoneworks.gg");

    @Test
    void readsTheHostOutOfWhatPlayersType() {
        assertEquals("play.stoneworks.gg", Stoneworks.hostOf("Play.Stoneworks.GG"));
        assertEquals("play.stoneworks.gg", Stoneworks.hostOf("play.stoneworks.gg:25565"));
        assertEquals("play.stoneworks.gg", Stoneworks.hostOf(" play.stoneworks.gg. "));
        assertEquals("::1", Stoneworks.hostOf("[::1]:25565"));
        assertEquals("", Stoneworks.hostOf(null));
    }

    @Test
    void worksOnListedHostsAndTheirSubdomains() {
        assertTrue(Stoneworks.allowed("play.stoneworks.gg", HOSTS));
        assertTrue(Stoneworks.allowed("PLAY.stoneworks.gg:25565", HOSTS));
        assertTrue(Stoneworks.allowed("eu.play.stoneworks.gg", HOSTS));
    }

    @Test
    void doesNothingAnywhereElse() {
        assertFalse(Stoneworks.allowed("stoneworks.gg", HOSTS));
        assertFalse(Stoneworks.allowed("play.stoneworks.gg.evil.example", HOSTS));
        assertFalse(Stoneworks.allowed("notplay.stoneworks.gg", HOSTS));
        assertFalse(Stoneworks.allowed("hypixel.net", HOSTS));
        assertFalse(Stoneworks.allowed("", HOSTS));
        assertFalse(Stoneworks.allowed("play.stoneworks.gg", null));
    }
}
