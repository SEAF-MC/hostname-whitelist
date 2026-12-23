package hostnamewhitelist;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.proxy.InboundConnection;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.ServerPing;

import java.net.InetSocketAddress;

/**
 * Listens for incoming connections and ping events to enforce the hostname whitelist.
 */
public class ConnectionListener {

    private static final ServerPing.Version INVALID_VERSION = new ServerPing.Version(0, "");

    private final HostnameWhitelistPlugin plugin;

    public ConnectionListener(HostnameWhitelistPlugin plugin) {
        this.plugin = plugin;
    }

    @Subscribe(priority = Short.MAX_VALUE)
    public void onLogin(LoginEvent event) {
        Player player = event.getPlayer();
        PluginConfig config = plugin.getConfig();
        String hostname = resolveHostname(player);
        String username = player.getUsername();
        String playerIp = resolveIpAddress(player.getRemoteAddress());

        if (config.isHostnameAllowed(hostname)) {
            // Track known player so they aren't doxxed if denied in the future
            plugin.getKnownPlayersManager().addPlayer(username);

            if (config.isLogAllowedConnections()) {
                plugin.getDiscordWebhook().sendAllowedConnection(username, hostname, playerIp);
            }
            return;
        }

        String safeHostname = MessageUtils.sanitize(hostname);
        event.setResult(LoginEvent.ComponentResult.denied(MessageUtils.parse(
                config.getKickMessage().replace("{hostname}", safeHostname.isEmpty() ? "none" : safeHostname))));

        plugin.getLogger().info("Denied connection from {} ({}) using hostname: '{}'",
                MessageUtils.sanitize(username), playerIp, safeHostname.isEmpty() ? "<none>" : safeHostname);

        if (config.isLogDeniedConnections()) {
            boolean isKnown = plugin.getKnownPlayersManager().isKnown(username);
            plugin.getDiscordWebhook().sendDeniedConnection(username, hostname, playerIp, isKnown);
        }
    }

    // Never blocks, so it does not need to be moved off the network thread
    @Subscribe(priority = Short.MIN_VALUE, async = false)
    public void onProxyPing(ProxyPingEvent event) {
        PluginConfig config = plugin.getConfig();
        if (config.isHostnameAllowed(resolveHostname(event.getConnection()))) {
            return;
        }

        event.setPing(event.getPing().asBuilder()
                .description(config.getInvalidMotd())
                .clearSamplePlayers()
                .onlinePlayers(0)
                .maximumPlayers(0)
                .version(INVALID_VERSION)
                .build());
    }

    private static String resolveHostname(InboundConnection connection) {
        return connection.getVirtualHost().map(InetSocketAddress::getHostString).orElse("");
    }

    private static String resolveIpAddress(InetSocketAddress address) {
        if (address == null) {
            return "unknown";
        }
        if (address.getAddress() != null) {
            return address.getAddress().getHostAddress();
        }
        return address.getHostString();
    }
}
