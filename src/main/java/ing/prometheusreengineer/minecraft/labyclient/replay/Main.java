package ing.prometheusreengineer.minecraft.labyclient.replay;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

/**
 * {@code java -jar labyclient-replay.jar serve [--name value]...}: plays a recording back ({@link ReplayServer}) on
 * LabyConnect's port. {@code --recording} (published.jsonl), {@code --port} (30336, which LabyMod's code fixes), and the
 * files to list packets in: {@code --unanswered} (no answer recorded) and {@code --changes} (would change the account).
 *
 * <p>The game finds it with this same jar on its class path ({@link HostRedirect}).
 */
public final class Main {
    private Main() {}

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || !args[0].equals("serve")) {
            System.err.println("usage: labyclient-replay serve [--name value]...");
            System.exit(2);
        }
        Map<String, String> options = new HashMap<>();
        for (int i = 1; i < args.length; i += 2) {
            if (!args[i].startsWith("--") || i + 1 == args.length) {
                throw new IllegalArgumentException("expected --name value, got " + args[i]);
            }
            options.put(args[i].substring(2), args[i + 1]);
        }
        Recording recording = Recording.read(Path.of(options.getOrDefault("recording", "published.jsonl")));
        ReplayServer server = new ReplayServer(Integer.parseInt(options.getOrDefault("port", "30336")), recording,
                list(options.get("unanswered")), list(options.get("changes")));
        System.out.println("Replaying on 127.0.0.1:" + server.port());
        new CountDownLatch(1).await();
    }

    /** Appends each line to {@code file}, starting it empty; nothing without a file. */
    private static Consumer<String> list(String file) throws IOException {
        if (file == null) {
            return line -> {};
        }
        Path path = Path.of(file);
        Files.writeString(path, "");
        return line -> {
            try {
                Files.writeString(path, line + "\n", StandardOpenOption.APPEND);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }
}
