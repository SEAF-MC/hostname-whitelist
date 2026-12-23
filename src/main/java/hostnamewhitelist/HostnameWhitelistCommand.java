package hostnamewhitelist;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;

import java.util.List;
import java.util.Locale;

/**
 * Command handler for /hostnamewhitelist.
 */
public class HostnameWhitelistCommand implements SimpleCommand {

    public static final String PERMISSION_ADMIN = "hostnamewhitelist.admin";
    private final HostnameWhitelistPlugin plugin;

    public HostnameWhitelistCommand(HostnameWhitelistPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSource source = invocation.source();
        String[] args = invocation.arguments();

        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (plugin.reload()) {
                source.sendMessage(MessageUtils.parse("<green>Hostname Whitelist reloaded successfully! Loaded <gold>"
                        + plugin.getConfig().getHostnameCount() + "</gold> hostname patterns.</green>"));
            } else {
                source.sendMessage(MessageUtils.parse(
                        "<red>Some files could not be loaded, their previous values are still active. Check the console for details.</red>"));
            }
            return;
        }

        source.sendMessage(MessageUtils.parse("<gold><bold>Hostname Whitelist</bold> <gray>v" + BuildConstants.VERSION + "</gray></gold>"));
        source.sendMessage(MessageUtils.parse("<yellow>Usage: <white>/hostnamewhitelist reload</white> - Reload configuration and hostnames</yellow>"));
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        String[] args = invocation.arguments();
        if (args.length == 0 || (args.length == 1 && "reload".startsWith(args[0].toLowerCase(Locale.ROOT)))) {
            return List.of("reload");
        }
        return List.of();
    }

    /**
     * Checked by Velocity before both {@link #execute} and {@link #suggest}.
     */
    @Override
    public boolean hasPermission(Invocation invocation) {
        return invocation.source().hasPermission(PERMISSION_ADMIN);
    }
}
