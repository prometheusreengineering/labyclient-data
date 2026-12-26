package ing.prometheusreengineer.minecraft.labyclient.recorder;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.fabricmc.api.ClientModInitializer;
import net.laby.labyconnect.protocol.packet.Packet;
import net.laby.labyconnect.protocol.packet.PacketRegistry;
import net.laby.labyconnect.protocol.packet.server.connection.authentication.PacketServerAuthenticateResult;
import net.laby.labyconnect.protocol.packet.server.handshake.PacketServerHandshakeComplete;
import net.laby.labyconnect.protocol.packet.server.userdata.PacketServerUserDataSnapshot;
import net.laby.labyconnect.protocol.packet.server.userdata.PacketServerUserDataUpdate;
import net.laby.labyconnect.protocol.packet.server.useritem.PacketServerUserItems;
import net.laby.lib.labyconnect.DisconnectReason;
import net.laby.lib.labyconnect.LabyConnectService;
import net.labymod.api.BuildData;
import net.labymod.api.Laby;
import net.labymod.api.labyconnect.LabyConnect;
import net.labymod.core.labyconnect.DefaultLabyConnect;

/**
 * Records what LabyConnect sends LabyMod about the signed-in player, into the file {@value #PROPERTY} names. LabyMod
 * signs in and asks for everything itself; this only listens, through the handlers LabyMod's own parts use.
 */
public final class Recorder implements ClientModInitializer {
    static final String PROPERTY = "labyclient.record";
    private static final long TIMEOUT_SECONDS = 300;
    private static final long PROFILE_SECONDS = 30;

    private final CountDownLatch items = new CountDownLatch(1);
    private final CountDownLatch profile = new CountDownLatch(1);

    @Override
    public void onInitializeClient() {
        String file = System.getProperty(PROPERTY);
        if (file == null) {
            return;
        }
        Thread thread = new Thread(() -> {
            try {
                record(Paths.get(file));
            } catch (Exception | LinkageError e) {
                log("failed: " + e);
                e.printStackTrace();
            }
        }, "LabyConnect recorder");
        thread.setDaemon(true);
        thread.start();
    }

    private void record(Path file) throws Exception {
        LabyConnect labyConnect = Laby.labyAPI().labyConnect();
        // Mods start before LabyMod has made it, and LabyMod registers its packets just after.
        for (int second = 0; labyConnect == null || !packetsRegistered(); second++) {
            if (second == TIMEOUT_SECONDS) {
                throw new IllegalStateException("LabyMod never started LabyConnect");
            }
            Thread.sleep(1000);
            labyConnect = Laby.labyAPI().labyConnect();
        }
        LabyConnectService service = ((DefaultLabyConnect) labyConnect).service();
        UUID account = Laby.labyAPI().getUniqueId();
        Published published = new Published(account, String.valueOf(BuildData.version()));
        service.addPacketHandlers(handlers -> {
            handlers.on(PacketServerUserItems.class, packet -> take(items, published::items, packet));
            handlers.on(PacketServerUserDataSnapshot.class, packet -> take(profile, published::profile, packet));
            handlers.on(PacketServerUserDataUpdate.class, packet -> take(profile, published::profile, packet));
        });
        // Handlers are only given to new connections, and LabyMod may have opened one already.
        service.disconnect(DisconnectReason.Initiator.CLIENT, "recording");
        service.connect();
        if (!items.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            throw new IllegalStateException("LabyConnect never sent the player's items (state " + service.state() + ")");
        }
        // LabyConnect sends profiles as it sees fit, and LabyMod does without one.
        boolean hasProfile = profile.await(PROFILE_SECONDS, TimeUnit.SECONDS);
        published.write(file);
        log("recorded " + file.getFileName() + (hasProfile ? "" : ", without a profile"));
    }

    /** The two {@link Published} starts with. */
    private static boolean packetsRegistered() {
        try {
            PacketRegistry.getIdentifierByPacket(PacketServerHandshakeComplete.class);
            PacketRegistry.getIdentifierByPacket(PacketServerAuthenticateResult.class);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private interface Step {
        boolean take(Packet packet) throws Exception;
    }

    private static void take(CountDownLatch done, Step step, Packet packet) {
        try {
            if (step.take(packet)) {
                done.countDown();
            }
        } catch (Exception | LinkageError e) {
            log("a packet couldn't be recorded: " + e);
        }
    }

    private static void log(String message) {
        System.out.println("[labyclient-recorder] " + message);
    }
}
