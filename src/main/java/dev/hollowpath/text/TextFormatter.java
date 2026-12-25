package dev.hollowpath.text;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/**
 * Modern Adventure MiniMessage formatter with automatic fallback support for
 * legacy hex ({@code &#RRGGBB}) and ampersand codes ({@code &a}, {@code &l}, etc.).
 */
public final class TextFormatter {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer BEDROCK_LEGACY = LegacyComponentSerializer.builder()
            .character('§')
            .build();
    private static final Pattern LEGACY_HEX = Pattern.compile("&#([0-9a-fA-F]{6})");
    private static final Pattern LEGACY_CODE = Pattern.compile("&([0-9a-fk-orA-FK-OR])");

    private static final Map<Character, String> LEGACY_MAP = Map.ofEntries(
            Map.entry('0', "<black>"),
            Map.entry('1', "<dark_blue>"),
            Map.entry('2', "<dark_green>"),
            Map.entry('3', "<dark_aqua>"),
            Map.entry('4', "<dark_red>"),
            Map.entry('5', "<dark_purple>"),
            Map.entry('6', "<gold>"),
            Map.entry('7', "<gray>"),
            Map.entry('8', "<dark_gray>"),
            Map.entry('9', "<blue>"),
            Map.entry('a', "<green>"),
            Map.entry('b', "<aqua>"),
            Map.entry('c', "<red>"),
            Map.entry('d', "<light_purple>"),
            Map.entry('e', "<yellow>"),
            Map.entry('f', "<white>"),
            Map.entry('k', "<obfuscated>"),
            Map.entry('l', "<bold>"),
            Map.entry('m', "<strikethrough>"),
            Map.entry('n', "<underlined>"),
            Map.entry('o', "<italic>"),
            Map.entry('r', "<reset>")
    );

    private TextFormatter() {}

    public static String normalize(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String result = LEGACY_HEX.matcher(input).replaceAll("<#$1>");
        if (result.indexOf('&') != -1) {
            Matcher m = LEGACY_CODE.matcher(result);
            StringBuilder sb = new StringBuilder(result.length() + 16);
            while (m.find()) {
                char code = Character.toLowerCase(m.group(1).charAt(0));
                String replacement = LEGACY_MAP.getOrDefault(code, m.group(0));
                m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
            }
            m.appendTail(sb);
            result = sb.toString();
        }
        return result;
    }

    public static Component parse(String raw, TagResolver... resolvers) {
        String normalized = normalize(raw);
        if (resolvers == null || resolvers.length == 0) {
            return MM.deserialize(normalized);
        }
        return MM.deserialize(normalized, TagResolver.resolver(resolvers));
    }

    public static Component parseNoItalic(String raw, TagResolver... resolvers) {
        return parse(raw, resolvers).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /**
     * Converts MiniMessage / hex text into Bedrock-safe section legacy codes (§0-§f),
     * downsampling RGB gradients without emitting unsupported §x hex sequences.
     */
    public static String toBedrockLegacy(String raw, TagResolver... resolvers) {
        return BEDROCK_LEGACY.serialize(parse(raw, resolvers));
    }

    public static TagResolver parsed(String key, String miniMessageValue) {
        return Placeholder.component(key, parse(miniMessageValue));
    }

    public static TagResolver unparsed(String key, Object value) {
        return Placeholder.unparsed(key, value == null ? "" : String.valueOf(value));
    }

    public static String formatDuration(long millis) {
        if (millis <= 0L) {
            return "00:00.0";
        }
        long totalSeconds = millis / 1000L;
        long tenths = (millis % 1000L) / 100L;
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) {
            return String.format("%dh %02dm %02ds", hours, minutes, seconds);
        }
        return String.format("%02d:%02d.%d", minutes, seconds, tenths);
    }
}
