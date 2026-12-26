package ing.prometheusreengineer.minecraft.labyclient.recorder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.laby.labyconnect.protocol.packet.PacketRegistry;
import net.laby.labyconnect.protocol.packet.model.useritem.UserItemCosmetic;
import net.laby.labyconnect.protocol.packet.model.useritem.UserItemCosmeticOption;
import net.laby.labyconnect.protocol.packet.model.useritem.UserItemEmote;
import net.laby.labyconnect.protocol.packet.server.userdata.PacketServerUserDataSnapshot;
import net.laby.labyconnect.protocol.packet.server.userdata.model.UserData;
import net.laby.labyconnect.protocol.packet.server.userdata.model.UserDataCosmetic;
import net.laby.labyconnect.protocol.packet.server.userdata.model.UserDataLevel;
import net.laby.labyconnect.protocol.packet.server.useritem.PacketServerUserItems;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What is published of a made-up session that holds everything a real one can leak. */
public class PublishedTest {
    public static final UUID ME = UUID.fromString("1b2c3d4e-0000-4000-8000-000000000001");
    private static final UUID FRIEND = UUID.fromString("1b2c3d4e-0000-4000-8000-000000000002");
    private static final String VARIANT = "16976f35-611c-42a3-8769-e6d1fbd7297e";
    private static final String UPLOAD = "1b2c3d4e-0000-4000-8000-000000000003";

    @TempDir
    Path folder;

    @BeforeAll
    static void packets() {
        PacketRegistry.initialize();
    }

    /** The published file of a made-up session. */
    public static Path session(Path folder) throws Exception {
        PacketRegistry.initialize();
        Published published = new Published(ME, "4.0");
        assertTrue(published.profile(new PacketServerUserDataSnapshot(new UserData[] {user(FRIEND), user(ME)})));
        assertTrue(published.items(items(ME.toString())));
        Path file = folder.resolve("published.jsonl");
        published.write(file);
        return file;
    }

    private static PacketServerUserItems items(String shown) {
        return new PacketServerUserItems(
                new UserItemCosmetic[] {new UserItemCosmetic(7654321, 1, "Tail", new String[] {"texture", "mojang_uuid", "upload"},
                        new String[] {VARIANT, shown, UPLOAD}, true, 3, "BACK", "2021-02-03 04:05")},
                new UserItemEmote[] {new UserItemEmote(7654322, 2, "Backflip", 0, false)},
                new UserItemCosmeticOption[] {new UserItemCosmeticOption("1_texture", "Red", VARIANT)});
    }

    private static UserData user(UUID uuid) {
        return new UserData(uuid, "SecretName", new int[] {0}, new int[] {2}, new int[0],
                new UserDataCosmetic[] {new UserDataCosmetic(1, new String[] {VARIANT, uuid.toString()})}, true, false,
                new UserDataLevel[] {new UserDataLevel("secret", 5)});
    }

    @Test
    void onlyTheItemsAndTheOfflinePlayerAreLeft() throws Exception {
        String text = Files.readString(session(folder));
        for (String secret : new String[] {ME.toString(), FRIEND.toString(), UPLOAD, "SecretName", "secret", "7654321",
                "7654322", "2021-02-03"}) {
            assertFalse(text.contains(secret), secret);
        }
        String worn = "\"cosmetics\":[{\"cosmetic_id\":1,\"options\":[\"" + VARIANT + "\",\"" + Published.USER_ID + "\"]}]";
        assertTrue(text.contains(worn), text);
        assertTrue(text.contains("\"custom_key\":\"1_texture\""));
        assertTrue(text.contains(Published.USER_ID));
        assertEquals(5, text.lines().count(), text);
    }

    @Test
    void anErrorOrAnotherPlayersProfileIsNotTheSession() throws Exception {
        Published published = new Published(ME, "4.0");
        assertFalse(published.items(PacketServerUserItems.failed("busy")));
        assertFalse(published.profile(new PacketServerUserDataSnapshot(new UserData[] {user(FRIEND)})));
    }

    @Test
    void aTokenIsNeverWritten() throws Exception {
        Published published = new Published(ME, "4.0");
        published.items(items("eyJhbGciOiJIUzI1NiJ9.e30.x"));
        assertThrows(IllegalStateException.class, () -> published.write(folder.resolve("published.jsonl")));
        assertEquals(0, folder.toFile().list().length);
    }
}
