package hostnamewhitelist;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Handles sending notifications to a Discord channel via Webhook.
 */
public class DiscordWebhook {

    private static final int COLOR_DENIED = 0xE74C3C; // Red
    private static final int COLOR_ALLOWED = 0x2ECC71; // Green
    private static final String DEFAULT_URL_PLACEHOLDER = "YOUR_WEBHOOK_URL_HERE";
    private static final String USER_AGENT = "HostnameWhitelist-Velocity";
    private static final String LOCATION_UNKNOWN = "Unknown";
    private static final String LOCATION_PRIVATE = "Local / Private Network";

    private final Logger logger;

    // Players notified within the configured cooldown, null while the cooldown is disabled
    private volatile Cache<String, Boolean> cooldownCache;

    // GeoIP location cache: ip -> resolved location string with 1-hour expiry
    private final Cache<String, String> locationCache = Caffeine.newBuilder()
            .expireAfterWrite(1, TimeUnit.HOURS)
            .maximumSize(2000)
            .build();

    // Created the first time a webhook is configured and reused across reloads
    private volatile HttpClient httpClient;

    // Null while disabled
    private volatile URI endpoint;

    // Epoch millis until which Discord asked us to stop sending
    private volatile long rateLimitedUntil;

    public DiscordWebhook(Logger logger) {
        this.logger = logger;
    }

    /**
     * Applies the configured webhook URL and cooldown, and resets notification cooldowns.
     *
     * @param webhookUrl the webhook URL, blank or the default placeholder to disable
     * @param cooldownMinutes minutes between notifications for the same player, 0 or less for no cooldown
     */
    public synchronized void configure(String webhookUrl, int cooldownMinutes) {
        URI uri = null;
        if (!webhookUrl.isBlank() && !webhookUrl.equalsIgnoreCase(DEFAULT_URL_PLACEHOLDER)) {
            uri = parseWebhookUrl(webhookUrl);
            if (uri == null) {
                // The URL holds the webhook token, so it must not be logged
                logger.warn("discord-webhook is not a valid http(s) URL, Discord logging is disabled");
            }
        }

        if (uri != null && httpClient == null) {
            httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();
        }
        cooldownCache = cooldownMinutes <= 0 ? null : Caffeine.newBuilder()
                .expireAfterWrite(cooldownMinutes, TimeUnit.MINUTES)
                .maximumSize(5000)
                .build();
        rateLimitedUntil = 0;
        endpoint = uri;
    }

    private static URI parseWebhookUrl(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            boolean http = "https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme);
            return http && uri.getHost() != null ? uri : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Checks whether a notification may be sent now, starting the player's cooldown if so.
     */
    private boolean tryAcquire(String username) {
        if (endpoint == null || System.currentTimeMillis() < rateLimitedUntil) {
            return false;
        }
        Cache<String, Boolean> cooldowns = cooldownCache;
        return cooldowns == null
                || cooldowns.asMap().putIfAbsent(username.toLowerCase(Locale.ROOT), Boolean.TRUE) == null;
    }

    /**
     * Sends a denied connection notification.
     * If the player has connected before, IP and Location are omitted to prevent accidental doxxing.
     *
     * @param username the connecting player username
     * @param hostname the virtual host used
     * @param ip the remote IP address
     * @param isKnownPlayer whether the player has previously connected with a valid hostname
     */
    public void sendDeniedConnection(String username, String hostname, String ip, boolean isKnownPlayer) {
        if (!tryAcquire(username)) {
            return;
        }

        if (isKnownPlayer) {
            send("🚫 Connection Denied", COLOR_DENIED, username, "", hostname);
        } else {
            sendWithLocation("🚫 Connection Denied", COLOR_DENIED, username, ip, hostname);
        }
    }

    /**
     * Sends an allowed connection notification with player, IP, location, and hostname.
     *
     * @param username the connecting player username
     * @param hostname the virtual host used
     * @param ip the remote IP address
     */
    public void sendAllowedConnection(String username, String hostname, String ip) {
        if (tryAcquire(username)) {
            sendWithLocation("✅ Connection Allowed", COLOR_ALLOWED, username, ip, hostname);
        }
    }

    private void sendWithLocation(String title, int color, String username, String ip, String hostname) {
        resolveLocationAsync(ip).thenAccept(location -> send(title, color, username,
                "**IP:** `" + ip + "`\n**Location:** `" + location + "`\n", hostname));
    }

    private void send(String title, int color, String username, String addressLines, String hostname) {
        String description = "**Player:** `" + MessageUtils.sanitize(username) + "`\n"
                + addressLines
                + "**Hostname:** `" + (hostname.isEmpty() ? "none" : MessageUtils.sanitize(hostname)) + "`";
        post(buildPayload(title, description, color));
    }

    /**
     * Resolves the geographical location for an IP address asynchronously using db-ip.com free API.
     */
    private CompletableFuture<String> resolveLocationAsync(String ip) {
        if (ip.isBlank() || ip.equals("unknown")) {
            return CompletableFuture.completedFuture(LOCATION_UNKNOWN);
        }

        String cached = locationCache.getIfPresent(ip);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }

        if (isPrivateOrLocal(ip)) {
            return CompletableFuture.completedFuture(LOCATION_PRIVATE);
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://api.db-ip.com/v2/free/" + URLEncoder.encode(ip, StandardCharsets.UTF_8)))
                .header("User-Agent", USER_AGENT)
                .timeout(Duration.ofSeconds(3))
                .build();

        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    if (response.statusCode() != 200) {
                        return LOCATION_UNKNOWN;
                    }
                    String location = parseLocation(response.body());
                    locationCache.put(ip, location);
                    return location;
                })
                .exceptionally(throwable -> LOCATION_UNKNOWN);
    }

    private static String parseLocation(String jsonBody) {
        try {
            JsonObject json = JsonParser.parseString(jsonBody).getAsJsonObject();
            String countryName = getText(json, "countryName");
            String countryCode = getText(json, "countryCode");

            if (countryCode.equalsIgnoreCase("ZZ")) {
                return LOCATION_PRIVATE;
            }

            // For the USA: format as "State, United States"
            if (countryCode.equalsIgnoreCase("US") || countryName.equalsIgnoreCase("United States")) {
                String state = getText(json, "stateProv");
                return state.isBlank() ? "United States" : state + ", United States";
            }

            // For other countries: format as just the country
            if (!countryName.isBlank()) {
                return countryName;
            }
            return countryCode.isBlank() ? LOCATION_UNKNOWN : countryCode;
        } catch (RuntimeException e) {
            return LOCATION_UNKNOWN;
        }
    }

    private static String getText(JsonObject json, String key) {
        JsonElement value = json.get(key);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }

    private static boolean isPrivateOrLocal(String ip) {
        try {
            InetAddress address = InetAddress.getByName(ip);
            return address.isLoopbackAddress() || address.isSiteLocalAddress()
                    || address.isLinkLocalAddress() || address.isAnyLocalAddress()
                    // IPv6 unique local addresses (fc00::/7)
                    || (address instanceof Inet6Address && (address.getAddress()[0] & 0xFE) == 0xFC);
        } catch (Exception e) {
            return false;
        }
    }

    private static String buildPayload(String title, String description, int color) {
        JsonObject footer = new JsonObject();
        footer.addProperty("text", "Hostname Whitelist");

        JsonObject embed = new JsonObject();
        embed.addProperty("title", title);
        embed.addProperty("description", description);
        embed.addProperty("color", color);
        embed.addProperty("timestamp", Instant.now().toString());
        embed.add("footer", footer);

        JsonArray embeds = new JsonArray();
        embeds.add(embed);

        JsonObject root = new JsonObject();
        root.add("embeds", embeds);
        return root.toString();
    }

    private void post(String jsonPayload) {
        URI target = endpoint;
        if (target == null) {
            // Disabled by a reload while the location was being resolved
            return;
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(target)
                .header("Content-Type", "application/json; charset=utf-8")
                .header("User-Agent", USER_AGENT)
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString(jsonPayload))
                .build();

        httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenAccept(this::handleResponse)
                .exceptionally(throwable -> {
                    logger.warn("Failed to send Discord webhook: {}", throwable.getMessage());
                    return null;
                });
    }

    private void handleResponse(HttpResponse<String> response) {
        int status = response.statusCode();
        if (status == 429) {
            double seconds = response.headers().firstValue("Retry-After").map(DiscordWebhook::parseSeconds).orElse(1.0);
            rateLimitedUntil = System.currentTimeMillis() + (long) (seconds * 1000);
            logger.warn("Discord rate limit reached, skipping notifications for {} second(s)", seconds);
        } else if (status != 200 && status != 204) {
            logger.warn("Discord webhook returned status {}: {}", status, response.body());
        }
    }

    private static double parseSeconds(String value) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return 1.0;
        }
    }

    /**
     * Stops the HTTP client, giving requests already in flight a few seconds to finish.
     */
    public synchronized void shutdown() {
        endpoint = null;
        if (httpClient == null) {
            return;
        }

        httpClient.shutdown();
        try {
            if (!httpClient.awaitTermination(Duration.ofSeconds(5))) {
                httpClient.shutdownNow();
            }
        } catch (InterruptedException e) {
            httpClient.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    public boolean isEnabled() {
        return endpoint != null;
    }
}
