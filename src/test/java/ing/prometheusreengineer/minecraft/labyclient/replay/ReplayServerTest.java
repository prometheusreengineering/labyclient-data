package ing.prometheusreengineer.minecraft.labyclient.replay;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import ing.prometheusreengineer.minecraft.labyclient.recorder.PublishedTest;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.DataInputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import net.laby.labyconnect.protocol.io.connection.AbstractConnection;
import net.laby.labyconnect.protocol.io.pipeline.codec.PacketBinaryCodec;
import net.laby.labyconnect.protocol.packet.Packet;
import net.laby.labyconnect.protocol.packet.client.connection.PacketClientOptions;
import net.laby.labyconnect.protocol.packet.client.handshake.PacketClientHandshake;
import net.laby.labyconnect.protocol.packet.client.handshake.PacketClientKeepAliveRequest;
import net.laby.labyconnect.protocol.packet.client.party.PacketClientPartyLeave;
import net.laby.labyconnect.protocol.packet.client.useritem.PacketClientCosmeticToggle;
import net.laby.labyconnect.protocol.packet.client.useritem.PacketClientUserItemsRequest;
import net.laby.labyconnect.protocol.packet.server.connection.authentication.PacketServerAuthenticateResult;
import net.laby.labyconnect.protocol.packet.server.handshake.PacketServerHandshakeComplete;
import net.laby.labyconnect.protocol.packet.server.handshake.PacketServerKeepAliveResponse;
import net.laby.labyconnect.protocol.packet.server.userdata.PacketServerUserDataSnapshot;
import net.laby.labyconnect.protocol.packet.server.useritem.PacketServerUserItems;
import net.laby.labyconnect.protocol.user.UserStatus;
import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A session played back to LabyMod's own codec, over a real connection. */
class ReplayServerTest {
    private static final UUID PLAYER =
            UUID.nameUUIDFromBytes("OfflinePlayer:Verity".getBytes(StandardCharsets.UTF_8));

    @TempDir
    Path folder;

    /** LabyMod's end: packets through LabyMod's codec, frames through the replay's. */
    private static final class Game implements AutoCloseable {
        private final EmbeddedChannel codec = new EmbeddedChannel(new PacketBinaryCodec(new AbstractConnection(null) {
            @Override
            public void log(Level level, String message) {}
        }));
        private final Socket socket;
        private final DataInputStream in;

        Game(ReplayServer server) throws Exception {
            socket = new Socket(InetAddress.getLoopbackAddress(), server.port());
            socket.setSoTimeout(10_000);
            in = new DataInputStream(socket.getInputStream());
        }

        void send(Packet packet) throws Exception {
            codec.writeOutbound(packet);
            ByteBuf bytes = codec.readOutbound();
            Frames.write(socket.getOutputStream(), ByteBufUtil.getBytes(bytes));
            bytes.release();
        }

        Packet receive() throws Exception {
            codec.writeInbound(Unpooled.wrappedBuffer(Frames.read(in)));
            return codec.readInbound();
        }

        @Override
        public void close() throws Exception {
            socket.close();
            codec.finishAndReleaseAll();
        }
    }

    @Test
    void theGameIsSignedInAndGetsTheRecordedItems() throws Exception {
        Recording recording = Recording.read(PublishedTest.session(folder));
        List<String> unanswered = new CopyOnWriteArrayList<>();
        List<String> changes = new CopyOnWriteArrayList<>();
        try (ReplayServer server = new ReplayServer(0, recording, unanswered::add, changes::add);
                Game game = new Game(server)) {
            game.send(new PacketClientHandshake(9));
            assertInstanceOf(PacketServerHandshakeComplete.class, game.receive());

            PacketClientOptions options = new PacketClientOptions(true, UserStatus.ONLINE, "UTC");
            game.send(options);
            PacketServerAuthenticateResult result = assertInstanceOf(PacketServerAuthenticateResult.class, game.receive());
            assertEquals(PacketServerAuthenticateResult.Type.OK, result.getType());
            assertEquals(PLAYER, result.getUniqueId());

            PacketServerUserDataSnapshot users = assertInstanceOf(PacketServerUserDataSnapshot.class, game.receive());
            assertEquals(1, users.getUsers().length);
            assertEquals(PLAYER, users.getUsers()[0].getUuid());

            game.send(options); // a status change isn't another sign-in
            game.send(new PacketClientKeepAliveRequest(1234567890123L));
            assertEquals(1234567890123L, assertInstanceOf(PacketServerKeepAliveResponse.class, game.receive()).timestamp());

            game.send(new PacketClientCosmeticToggle(1, 1, true));
            game.send(new PacketClientPartyLeave());
            game.send(new PacketClientUserItemsRequest());
            PacketServerUserItems items = assertInstanceOf(PacketServerUserItems.class, game.receive());
            assertEquals(1, items.getCosmetics()[0].getItemId());
            assertEquals(2, items.getEmotes()[0].getItemId());
            assertEquals("1_texture", items.getCosmeticOptions()[0].getCustomKey());
        }
        assertEquals(List.of("laby:cosmetic_toggle"), changes);
        assertEquals(List.of("laby:party_leave"), unanswered);
    }

    @Test
    void onlyLabyConnectIsRedirected() throws Exception {
        // This jar's resolver is the running Java's too: it's on the class path here.
        assertArrayEquals(new byte[] {127, 0, 0, 1}, InetAddress.getByName(HostRedirect.HOST).getAddress());
        assertEquals("127.0.0.1", InetAddress.getByName("127.0.0.1").getHostAddress());
        assertEquals(true, InetAddress.getByName("localhost").isLoopbackAddress());
    }
}
