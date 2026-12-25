package dev.hollowpath.text;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TextFormatterTest {

    @Test
    void normalizesLegacyHexAndAmpersandCodes() {
        assertEquals("<#ff5500><bold>Hello", TextFormatter.normalize("&#ff5500&lHello"));
        assertEquals("<green>Ready", TextFormatter.normalize("&aReady"));
    }

    @Test
    void bedrockLegacyDownsamplesGradientsWithoutHexEscape() {
        String bedrock = TextFormatter.toBedrockLegacy("<gradient:#38ef7d:#11998e><bold>HOLLOWPATH</bold></gradient>");
        assertEquals("HOLLOWPATH", bedrock.replaceAll("§.", ""));
        assertFalse(bedrock.contains("§x"), "Bedrock forms must not receive §x RGB hex sequences");
    }

    @Test
    void formatsDurationsCleanly() {
        assertEquals("00:00.0", TextFormatter.formatDuration(0L));
        assertEquals("01:05.3", TextFormatter.formatDuration(65_340L));
        assertEquals("1h 02m 03s", TextFormatter.formatDuration((3600 + 123) * 1000L));
    }
}
