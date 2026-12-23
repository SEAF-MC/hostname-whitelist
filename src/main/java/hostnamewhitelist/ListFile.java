package hostnamewhitelist;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads text files holding one entry per line, with {@code #} comments.
 */
final class ListFile {

    private ListFile() {
        // Utility class
    }

    /**
     * Returns the trimmed, non-empty entries of a UTF-8 file, creating it with default content if missing.
     */
    static List<String> read(Path file, String defaultContent) throws IOException {
        if (Files.notExists(file)) {
            Files.writeString(file, defaultContent);
        }

        String content = Files.readString(file);
        if (content.startsWith("\uFEFF")) {
            // Byte order mark added by some Windows editors
            content = content.substring(1);
        }

        List<String> entries = new ArrayList<>();
        content.lines().forEach(line -> {
            int comment = line.indexOf('#');
            String entry = (comment == -1 ? line : line.substring(0, comment)).trim();
            if (!entry.isEmpty()) {
                entries.add(entry);
            }
        });
        return entries;
    }
}
