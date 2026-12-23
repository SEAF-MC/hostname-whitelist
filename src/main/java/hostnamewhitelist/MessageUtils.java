package hostnamewhitelist;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.regex.Pattern;

/**
 * Utility class for parsing Minecraft chat components.
 * Supports both MiniMessage formatting and legacy color codes (& and §).
 */
public final class MessageUtils {

    private static final Pattern LEGACY_CODE_PATTERN = Pattern.compile("(?i)[&§][0-9a-fk-or#]");

    // Control/format characters plus anything with meaning in MiniMessage, legacy codes or Discord markdown
    private static final Pattern UNSAFE_CHARACTERS = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}<>&§`'\"\\\\]");

    private static final LegacyComponentSerializer LEGACY_SERIALIZER = LegacyComponentSerializer.builder()
            .character('&')
            .hexColors()
            .useUnusualXRepeatedCharacterHexFormat()
            .build();

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

    private MessageUtils() {
        // Utility class
    }

    /**
     * Parses a string message into an Adventure {@link Component}.
     * Automatically detects whether to use Legacy serialization or MiniMessage.
     *
     * @param message the formatted string message
     * @return the parsed Component
     */
    public static Component parse(String message) {
        if (message == null || message.isEmpty()) {
            return Component.empty();
        }

        try {
            if (LEGACY_CODE_PATTERN.matcher(message).find()) {
                return LEGACY_SERIALIZER.deserialize(message.replace('§', '&'));
            }
            return MINI_MESSAGE.deserialize(message);
        } catch (RuntimeException e) {
            // Never let a malformed message abort the login handler, that would let the player in
            return Component.text(message);
        }
    }

    /**
     * Makes client-supplied text safe to embed in messages, logs and Discord embeds.
     * Valid hostnames and usernames are returned unchanged.
     */
    static String sanitize(String untrusted) {
        return UNSAFE_CHARACTERS.matcher(untrusted).replaceAll("?");
    }
}
