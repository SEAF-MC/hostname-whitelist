package hostnamewhitelist;

import com.google.inject.Inject;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyReloadEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import org.slf4j.Logger;

import java.nio.file.Path;

@Plugin(
        id = "hostname-whitelist",
        name = "Hostname Whitelist",
        version = BuildConstants.VERSION,
        authors = {"uwu.org.ua"},
        description = "Whitelist hostnames for connecting to the server"
)
public class HostnameWhitelistPlugin {

    private final ProxyServer server;
    private final Logger logger;
    private final PluginConfig config;
    private final KnownPlayersManager knownPlayersManager;
    private final DiscordWebhook discordWebhook;

    @Inject
    public HostnameWhitelistPlugin(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        this.config = new PluginConfig(dataDirectory, logger);
        this.knownPlayersManager = new KnownPlayersManager(dataDirectory, logger);
        this.discordWebhook = new DiscordWebhook(logger);
    }

    @Subscribe
    public void onProxyInitialize(ProxyInitializeEvent event) {
        load();

        // Register connection listener
        server.getEventManager().register(this, new ConnectionListener(this));

        // Register /hostnamewhitelist command
        CommandManager commandManager = server.getCommandManager();
        CommandMeta commandMeta = commandManager.metaBuilder("hostnamewhitelist")
                .plugin(this)
                .build();
        commandManager.register(commandMeta, new HostnameWhitelistCommand(this));

        logger.info("Hostname Whitelist v{} enabled! Loaded {} pattern(s) and {} known player(s)",
                BuildConstants.VERSION, config.getHostnameCount(), knownPlayersManager.getKnownPlayerCount());
        if (discordWebhook.isEnabled()) {
            logger.info("Discord webhook logging is active");
        }
    }

    @Subscribe
    public void onProxyReload(ProxyReloadEvent event) {
        reload();
    }

    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        knownPlayersManager.shutdown();
        discordWebhook.shutdown();
    }

    /**
     * Reloads configuration, known players, and webhook settings.
     *
     * @return true if every file was loaded, false if any kept its previous state
     */
    public boolean reload() {
        boolean success = load();
        logger.info("Hostname Whitelist reloaded{} Using {} pattern(s) and {} known player(s)",
                success ? "!" : " with errors.", config.getHostnameCount(), knownPlayersManager.getKnownPlayerCount());
        return success;
    }

    private synchronized boolean load() {
        // Non-short-circuit: one broken file must not stop the others from loading
        boolean success = config.load() & knownPlayersManager.load();
        discordWebhook.configure(config.getDiscordWebhookUrl(), config.getWebhookCooldownMinutes());
        return success;
    }

    public PluginConfig getConfig() {
        return config;
    }

    public KnownPlayersManager getKnownPlayersManager() {
        return knownPlayersManager;
    }

    public Logger getLogger() {
        return logger;
    }

    public DiscordWebhook getDiscordWebhook() {
        return discordWebhook;
    }
}
