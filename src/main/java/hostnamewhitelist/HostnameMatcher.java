package hostnamewhitelist;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Immutable set of whitelist entries, split by kind so the common cases avoid regular expressions.
 */
final class HostnameMatcher {

    static final HostnameMatcher EMPTY = new HostnameMatcher(List.of());

    private static final Pattern IP_WILDCARD = Pattern.compile("[0-9.*]*[0-9][0-9.*]*");

    private final Set<String> entries = new LinkedHashSet<>();
    private final Set<String> exact = new HashSet<>();
    // "*.example.com" is stored as ".example.com", "*" as ""
    private final List<String> suffixes = new ArrayList<>();
    private final List<Pattern> wildcards = new ArrayList<>();

    HostnameMatcher(Collection<String> rawEntries) {
        for (String raw : rawEntries) {
            String entry = normalize(raw);
            if (entry.isEmpty() || !entries.add(entry)) {
                continue;
            }

            if (entry.indexOf('*') == -1) {
                exact.add(entry);
            } else if (IP_WILDCARD.matcher(entry).matches()) {
                // Restricted to digits and dots, otherwise 192.168.1.* would also allow 192.168.1.evil.com
                wildcards.add(compile(entry, "[0-9.]*"));
            } else if (entry.lastIndexOf('*') == 0) {
                suffixes.add(entry.substring(1));
            } else {
                wildcards.add(compile(entry, ".*"));
            }
        }
    }

    private static Pattern compile(String entry, String wildcard) {
        StringBuilder regex = new StringBuilder();
        String[] tokens = entry.split("\\*", -1);
        for (int i = 0; i < tokens.length; i++) {
            if (i > 0) {
                regex.append(wildcard);
            }
            if (!tokens[i].isEmpty()) {
                regex.append(Pattern.quote(tokens[i]));
            }
        }
        return Pattern.compile(regex.toString());
    }

    /**
     * Lowercases a hostname and strips the port, IPv6 brackets and trailing DNS root dot.
     */
    private static String normalize(String raw) {
        String host = raw.trim().toLowerCase(Locale.ROOT);

        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            if (end != -1) {
                host = host.substring(1, end);
            }
        } else {
            // More than one colon means a bare IPv6 address, which has no port to strip
            int colon = host.indexOf(':');
            if (colon != -1 && colon == host.lastIndexOf(':')) {
                host = host.substring(0, colon).trim();
            }
        }

        return host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
    }

    boolean matches(String hostname) {
        if (hostname == null) {
            return false;
        }

        String host = normalize(hostname);
        if (host.isEmpty()) {
            return false;
        }
        if (exact.contains(host)) {
            return true;
        }
        for (String suffix : suffixes) {
            if (host.endsWith(suffix)) {
                return true;
            }
        }
        for (Pattern wildcard : wildcards) {
            if (wildcard.matcher(host).matches()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the normalized entries in file order, without duplicates.
     */
    Set<String> entries() {
        return entries;
    }
}
