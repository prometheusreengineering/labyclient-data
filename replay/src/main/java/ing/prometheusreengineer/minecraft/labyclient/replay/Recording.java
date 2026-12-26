package ing.prometheusreengineer.minecraft.labyclient.replay;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * A published recording: LabyConnect's packets by id, as the bytes LabyMod's own codec made of them. The recorder's
 * {@code Published} writes the file and documents it.
 */
final class Recording {
    static final int VERSION = 1;

    private final Map<String, byte[]> frames = new HashMap<>();

    static Recording read(Path file) throws IOException {
        Recording recording = new Recording();
        boolean header = true;
        for (String text : Files.readAllLines(file)) {
            JsonObject line = JsonParser.parseString(text).getAsJsonObject();
            if (header) {
                if (!line.has("version") || line.get("version").getAsInt() != VERSION) {
                    throw new IOException(file + " isn't a version " + VERSION + " recording");
                }
                header = false;
                continue;
            }
            recording.frames.put(line.get("id").getAsString(), Base64.getDecoder().decode(line.get("frame").getAsString()));
        }
        return recording;
    }

    /** The packet's bytes, or null when it wasn't recorded. */
    byte[] frame(String id) {
        return frames.get(id);
    }
}
