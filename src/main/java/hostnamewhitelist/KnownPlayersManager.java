package hostnamewhitelist;

import org.slf4j.Logger;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Manages tracking of players who have successfully connected using a valid hostname.
 * Prevents accidental IP/location exposure in Discord webhook alerts for known players.
 */
public class KnownPlayersManager {

    private static final String DEFAULT_FILE = """
            # Known Players List
            # Players who have successfully connected with a valid whitelisted hostname.
            # If a player on this list is denied later, their IP and location are withheld
            # from Discord notifications to protect their privacy.
            # One username per line (case-insensitive).
            """;

    private final Path knownPlayersFile;
    private final Logger logger;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "HostnameWhitelist-KnownPlayersIO");
        thread.setDaemon(true);
        return thread;
    });

    // Lowercase usernames. Replaced as a whole on reload so lookups never see a partially loaded set.
    private volatile Set<String> knownPlayers = ConcurrentHashMap.newKeySet();

    public KnownPlayersManager(Path dataDirectory, Logger logger) {
        this.knownPlayersFile = dataDirectory.resolve("known-players.txt");
        this.logger = logger;
    }

    /**
     * Loads known players from known-players.txt, keeping the current list if that fails.
     *
     * @return true if the file was loaded
     */
    public synchronized boolean load() {
        try {
            // Runs behind queued writes, so players added just before a reload are read back
            this.knownPlayers = ioExecutor.submit(() -> {
                Set<String> loaded = ConcurrentHashMap.newKeySet();
                for (String username : ListFile.read(knownPlayersFile, DEFAULT_FILE)) {
                    loaded.add(username.toLowerCase(Locale.ROOT));
                }
                return loaded;
            }).get();
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            logger.error("Failed to load known-players.txt, retaining current list", e);
            return false;
        }
    }

    /**
     * Checks if a player has successfully connected with a valid hostname before.
     *
     * @param username the player's username
     * @return true if player is known, false otherwise
     */
    public boolean isKnown(String username) {
        return knownPlayers.contains(username.toLowerCase(Locale.ROOT));
    }

    /**
     * Records a player as known if not already registered, persisting to file.
     *
     * @param username the player's username
     */
    public void addPlayer(String username) {
        if (username.isBlank() || isKnown(username)) {
            return;
        }

        synchronized (this) {
            if (knownPlayers.add(username.toLowerCase(Locale.ROOT)) && isStorable(username) && !ioExecutor.isShutdown()) {
                ioExecutor.execute(() -> append(username));
            }
        }
    }

    /**
     * Offline-mode names are not validated, so skip any that would corrupt the file.
     */
    private static boolean isStorable(String username) {
        return username.indexOf('#') == -1 && username.chars().noneMatch(Character::isISOControl);
    }

    private void append(String username) {
        try (FileChannel channel = FileChannel.open(knownPlayersFile,
                StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            long size = channel.size();
            String line = username + System.lineSeparator();

            // A manual edit may have left the last line without a line break
            if (size > 0) {
                ByteBuffer last = ByteBuffer.allocate(1);
                channel.read(last, size - 1);
                if (last.get(0) != '\n') {
                    line = System.lineSeparator() + line;
                }
            }

            ByteBuffer data = ByteBuffer.wrap(line.getBytes(StandardCharsets.UTF_8));
            channel.position(size);
            while (data.hasRemaining()) {
                channel.write(data);
            }
        } catch (IOException e) {
            logger.error("Failed to append {} to known-players.txt", username, e);
        }
    }

    /**
     * Returns the count of known players.
     */
    public int getKnownPlayerCount() {
        return knownPlayers.size();
    }

    /**
     * Stops accepting writes and waits for queued ones to reach the file.
     */
    public void shutdown() {
        synchronized (this) {
            ioExecutor.shutdown();
        }
        try {
            if (!ioExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                logger.warn("Timed out while saving known-players.txt");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
