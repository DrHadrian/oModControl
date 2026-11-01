package de.drhadrian.oModControl.log;

import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The shared log line format: fields, quoting, escaping and actors. */
class LogLineTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final UUID STEVE = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID ALEX = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");

    @Test
    void aPlayerActionWithATarget() {
        assertEquals("2026-10-31T23:10:04+01:00 oModControl EXEMPT_ADDED actor=Steve uuid=" + STEVE + " player=Alex player-uuid=" + ALEX
                + " minutes=60 reason=\"lost his mods folder\"",
            LogLine.format(1_793_484_604_321L, BERLIN, "EXEMPT_ADDED", new Actor("Steve", STEVE), new Actor("Alex", ALEX),
                LogLine.details("minutes", "60", "reason", "lost his mods folder")));
    }

    @Test
    void thePluginHasNoUuidAndEmptyDetailsAreLeftOut() {
        assertEquals("2026-10-31T23:10:04+01:00 oModControl RULE_REMOVED actor=#oModControl subject=mod:x",
            LogLine.format(1_793_484_604_000L, BERLIN, "RULE_REMOVED", Actor.PLUGIN, null, LogLine.details("subject", "mod:x", "note", null)));
    }

    @Test
    void valuesAreQuotedAndEscapedWhenNeeded() {
        assertEquals("plain", LogLine.value("plain"));
        assertEquals("\"two words\"", LogLine.value("two words"));
        assertEquals("\"a=b\"", LogLine.value("a=b"));
        assertEquals("\"say \\\"hi\\\"\"", LogLine.value("say \"hi\""));
        assertEquals("\"back\\\\slash\"", LogLine.value("back\\slash"));
        assertEquals("\"two lines\"", LogLine.value("two\nlines"));
        assertEquals("\"\"", LogLine.value(""));
        assertEquals("<b>not</b>", LogLine.value("<b>not</b>"), "never MiniMessage, written as is");
    }

    @Test
    void playerTextIsCut() {
        assertEquals(100, LogLine.playerText("x".repeat(500)).length());
        assertEquals("short", LogLine.playerText("short"));
    }

    @Test
    void namesFollowTheScheme() {
        assertThrows(IllegalArgumentException.class, () -> LogLine.format(0, BERLIN, "rule-set", Actor.PLUGIN, null, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> LogLine.details("Bad_Key", "x"));
        assertThrows(IllegalArgumentException.class, () -> LogLine.details("odd"));
    }
}
