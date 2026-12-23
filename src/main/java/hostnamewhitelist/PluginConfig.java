package hostnamewhitelist;

import net.kyori.adventure.text.Component;
import org.slf4j.Logger;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Handles configuration loading for config.yml and hostnames.txt.
 *
 * <p>Each file is parsed completely before it replaces the active state, so connections handled during
 * a reload never see partial data and a broken file leaves the previous state in place.</p>
 */
public class PluginConfig {

    public static final String DEFAULT_KICK_MESSAGE = "<red>Unknown Server: {hostname}\n\n<gray>Please make sure you are using the correct IP";
    public static final String DEFAULT_INVALID_MOTD = "<red>Invalid Hostname. Please use the correct IP address.";

    public static final int DEFAULT_WEBHOOK_COOLDOWN_MINUTES = 10;

    private static final String DEFAULT_CONFIG_FILE = """
            # Hostname Whitelist Configuration

            # Message shown when player connects with invalid hostname
            # Supports MiniMessage (<red>, <bold>) and legacy color codes (&c, &l)
            # Placeholders: {hostname}
            kick-message: "<red>Unknown Server: {hostname}\\n\\n<gray>Please make sure you are using the correct IP"

            # MOTD shown for invalid hostname pings
            invalid-motd: "<red>Invalid Hostname. Please use the correct IP address."

            # Discord Webhook URL for logging connections
            # Leave empty or set to "YOUR_WEBHOOK_URL_HERE" to disable
            discord-webhook: "YOUR_WEBHOOK_URL_HERE"

            # Minutes before the same player can trigger another Discord notification
            # Shared by allowed and denied connections, set to 0 to disable
            webhook-cooldown-minutes: 10

            # Whether to log allowed connections (true/false)
            log-allowed-connections: false

            # Whether to log denied connections (true/false)
            log-denied-connections: false
            """;

    private static final String DEFAULT_HOSTNAMES_FILE = """
            # Hostname & IP Whitelist
            # Add one hostname or IP per line
            # Use * as wildcard for subdomains or IP ranges
            #
            # Examples:
            # *.example.com    - Allows all subdomains of example.com
            # example.com      - Allows exact hostname match
            # 192.168.1.1      - Allows exact IP address
            # 192.168.1.*      - Allows IP range 192.168.1.0-255
            # 10.*.*.*         - Allows all 10.x.x.x addresses
            #
            # Lines starting with # or inline # are comments
            #
            # Every connection is denied until at least one entry is added below

            """;

    private record Settings(
            String kickMessage,
            Component invalidMotd,
            String discordWebhookUrl,
            int webhookCooldownMinutes,
            boolean logAllowedConnections,
            boolean logDeniedConnections
    ) {
    }

    private final Path dataDirectory;
    private final Logger logger;

    private volatile HostnameMatcher hostnames = HostnameMatcher.EMPTY;
    private volatile Settings settings = new Settings(
            DEFAULT_KICK_MESSAGE, MessageUtils.parse(DEFAULT_INVALID_MOTD), "",
            DEFAULT_WEBHOOK_COOLDOWN_MINUTES, false, false);

    public PluginConfig(Path dataDirectory, Logger logger) {
        this.dataDirectory = dataDirectory;
        this.logger = logger;
    }

    /**
     * Loads or reloads both configuration files.
     *
     * @return true if both files were loaded, false if the previous state of either was kept
     */
    public boolean load() {
        try {
            Files.createDirectories(dataDirectory);
        } catch (IOException e) {
            logger.error("Failed to create the plugin data directory", e);
            return false;
        }
        // Non-short-circuit: a problem in one file must not stop the other from loading
        return loadMainConfig() & loadHostnames();
    }

    private boolean loadMainConfig() {
        try {
            Path file = dataDirectory.resolve("config.yml");
            if (Files.notExists(file)) {
                Files.writeString(file, DEFAULT_CONFIG_FILE);
            }

            CommentedConfigurationNode root = YamlConfigurationLoader.builder().path(file).build().load();
            this.settings = new Settings(
                    root.node("kick-message").getString(DEFAULT_KICK_MESSAGE).replace("\\n", "\n"),
                    MessageUtils.parse(root.node("invalid-motd").getString(DEFAULT_INVALID_MOTD)),
                    root.node("discord-webhook").getString("").trim(),
                    root.node("webhook-cooldown-minutes").getInt(DEFAULT_WEBHOOK_COOLDOWN_MINUTES),
                    root.node("log-allowed-connections").getBoolean(false),
                    root.node("log-denied-connections").getBoolean(false)
            );
            return true;
        } catch (Exception e) {
            logger.error("Failed to load config.yml, retaining current configuration", e);
            return false;
        }
    }

    private boolean loadHostnames() {
        try {
            HostnameMatcher loaded = new HostnameMatcher(
                    ListFile.read(dataDirectory.resolve("hostnames.txt"), DEFAULT_HOSTNAMES_FILE));
            loaded.entries().forEach(entry -> logger.info("Loaded hostname pattern: {}", entry));
            if (loaded.entries().isEmpty()) {
                logger.warn("hostnames.txt has no entries, every connection will be denied");
            }
            this.hostnames = loaded;
            return true;
        } catch (IOException e) {
            logger.error("Failed to load hostnames.txt, retaining current hostnames", e);
            return false;
        }
    }

    /**
     * Checks if the given hostname is permitted by the whitelist.
     *
     * @param hostname the hostname from the incoming connection
     * @return true if allowed, false otherwise
     */
    public boolean isHostnameAllowed(String hostname) {
        return hostnames.matches(hostname);
    }

    public int getHostnameCount() {
        return hostnames.entries().size();
    }

    public String getKickMessage() {
        return settings.kickMessage();
    }

    public Component getInvalidMotd() {
        return settings.invalidMotd();
    }

    public String getDiscordWebhookUrl() {
        return settings.discordWebhookUrl();
    }

    public int getWebhookCooldownMinutes() {
        return settings.webhookCooldownMinutes();
    }

    public boolean isLogAllowedConnections() {
        return settings.logAllowedConnections();
    }

    public boolean isLogDeniedConnections() {
        return settings.logDeniedConnections();
    }
}
