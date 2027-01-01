package ing.prometheusreengineer.minecraft.labyclient.replay;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * LabyConnect as it was recorded. The game says hello, is told it's signed in, and gets the recorded answer to what it
 * asks. Only the sign-in is made up: LabyMod takes the server's word for it, so the game sends no token, and has none
 * it could send anywhere else.
 *
 * <p>What would change the account is not answered, and noted: the patch answers those itself. So is what the recording
 * has no answer for, unless LabyMod doesn't wait for one.
 */
final class ReplayServer implements Closeable {
    /** What the game sends, and what LabyConnect answers. */
    private static final Map<String, List<String>> ANSWERS = Map.of(
            "laby:handshake", List.of("laby:handshake_complete"),
            "laby:client_options", List.of("laby:authenticate_result", "laby:user_data_snapshot"),
            "laby:user_items_request", List.of("laby:user_items"));
    private static final Set<String> CHANGES = Set.of("laby:cosmetic_toggle", "laby:cosmetic_data_update",
            "laby:emote_order_update", "laby:action_play_emote", "laby:action_stop_emote");
    /** Reports and settings: LabyMod expects nothing back. */
    private static final Set<String> SILENT = Set.of("laby:subscribe", "laby:unsubscribe", "laby:viewport_register",
            "laby:viewport_players", "laby:viewport_profile_keys", "laby:viewport_servers", "laby:viewport_textures", "laby:server_presence_update",
            "laby:set_status", "laby:sign_out", "laby:performance_statistics", "laby:anonymous_statistics",
            "laby:player_custom_payload_send");

    private final ServerSocket server;
    private final Recording recording;
    private final Consumer<String> unanswered;
    private final Consumer<String> changes;
    private final Set<String> noted = ConcurrentHashMap.newKeySet();

    /** {@code unanswered} gets each packet there's no answer for once, {@code changes} every one. */
    ReplayServer(int port, Recording recording, Consumer<String> unanswered, Consumer<String> changes) throws IOException {
        this.recording = recording;
        this.unanswered = unanswered;
        this.changes = changes;
        server = new ServerSocket(port, 50, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().start(this::accept);
    }

    int port() {
        return server.getLocalPort();
    }

    private void accept() {
        while (!server.isClosed()) {
            try {
                Socket game = server.accept();
                Thread.ofVirtual().start(() -> serve(game));
            } catch (IOException e) {
                if (!server.isClosed()) {
                    System.err.println("accepting failed: " + e);
                }
            }
        }
    }

    private void serve(Socket game) {
        int port = game.getPort(); // tells the games' connections apart
        log(port, "connected");
        try (game) {
            DataInputStream in = new DataInputStream(new BufferedInputStream(game.getInputStream()));
            OutputStream out = game.getOutputStream();
            boolean signedIn = false;
            for (byte[] frame = Frames.read(in); frame != null; frame = Frames.read(in)) {
                String id = Frames.id(frame);
                if (id.equals("laby:keepalive_request")) {
                    Frames.write(out, Frames.echo("laby:keepalive_response", frame));
                } else if (CHANGES.contains(id)) {
                    log(port, "change: " + id);
                    changes.accept(id);
                } else if (ANSWERS.containsKey(id)) {
                    boolean options = id.equals("laby:client_options"); // sent again when the player's status changes
                    if (!(options && signedIn)) {
                        log(port, id);
                        answer(id, out);
                    }
                    signedIn |= options;
                } else if (!SILENT.contains(id)) {
                    note(id);
                }
            }
            log(port, "the game hung up");
        } catch (IOException | RuntimeException e) {
            log(port, "connection lost: " + e); // the game was stopped, or sent what the replay can't read
        }
    }

    private static void log(int port, String what) {
        System.out.println(Instant.now() + " [" + port + "] " + what);
    }

    private void answer(String id, OutputStream out) throws IOException {
        for (String answer : ANSWERS.get(id)) {
            byte[] frame = recording.frame(answer);
            if (frame != null) {
                Frames.write(out, frame);
            } else if (!answer.equals("laby:user_data_snapshot")) { // only recorded when LabyConnect sent one
                note(id);
            }
        }
    }

    private void note(String id) {
        if (noted.add(id)) {
            System.out.println("unanswered: " + id);
            unanswered.accept(id);
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
    }
}
