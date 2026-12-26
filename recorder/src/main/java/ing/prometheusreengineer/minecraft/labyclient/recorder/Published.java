package ing.prometheusreengineer.minecraft.labyclient.recorder;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import net.laby.labyconnect.protocol.io.pipeline.codec.PacketBinaryCodec;
import net.laby.labyconnect.protocol.io.pipeline.codec.PacketJsonCodec;
import net.laby.labyconnect.protocol.io.connection.AbstractConnection;
import net.laby.labyconnect.protocol.packet.Packet;
import net.laby.labyconnect.protocol.packet.server.connection.authentication.PacketServerAuthenticateResult;
import net.laby.labyconnect.protocol.packet.server.handshake.PacketServerHandshakeComplete;
import org.apache.logging.log4j.Level;

/**
 * The published recording: what a replay needs of the packets LabyConnect sent, and nothing that says whose session it
 * was. The packets are cut down in the game, before anything is written, so a raw recording never exists as a file.
 *
 * <p>It works from allowlists: a packet or a field LabyMod adds later is left out until it's added here. The account's
 * id becomes {@link #USER_ID}, the one Verity's offline player has, so a replayed game finds itself in it. If the id or
 * a token is still in the result, {@link #write} refuses.
 *
 * <p>The file is JSON lines: a header ({@code version}, {@code recordedAt}, {@code labymod}), then each packet's
 * {@code id}, its {@code data} for people to read, and its {@code frame}, the bytes LabyMod's own codec makes of it, in
 * Base64, for the replay to send. {@code handshake_complete} and {@code authenticate_result} are made here: they carry
 * nothing but the player's id.
 */
final class Published {
    static final int VERSION = 1;
    /** Verity's offline player. */
    static final String USER_NAME = "Verity";
    static final String USER_ID =
            UUID.nameUUIDFromBytes(("OfflinePlayer:" + USER_NAME).getBytes(StandardCharsets.UTF_8)).toString();

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();
    private static final Pattern UUIDS = Pattern.compile(
            "[0-9a-f]{8}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{12}", Pattern.CASE_INSENSITIVE);
    private static final Pattern TOKEN = Pattern.compile("eyJ[A-Za-z0-9_-]+\\.");

    private final Pattern userId;
    private final String labymod;
    private final PacketJsonCodec json = new PacketJsonCodec();
    private final Map<String, JsonObject> packets = new LinkedHashMap<>();
    /** The textures LabyMod's variants name. Any other id in an item's data is a player's, or an upload. */
    private final Set<String> variants = new HashSet<>();
    private JsonObject profile;

    Published(UUID account, String labymod) throws Exception {
        this.userId = Pattern.compile(account.toString().replace("-", "-?"), Pattern.CASE_INSENSITIVE);
        this.labymod = labymod;
        put(new PacketServerHandshakeComplete());
        put(new PacketServerAuthenticateResult(PacketServerAuthenticateResult.Type.OK, UUID.fromString(USER_ID)));
    }

    /** Takes what the account owns from {@code user_items}; false when LabyConnect sent an error instead. */
    synchronized boolean items(Packet packet) throws Exception {
        JsonObject data = data(packet);
        if (data.has("error")) { // the codec leaves nulls out
            return false;
        }
        JsonArray options = new JsonArray();
        for (JsonElement option : list(data, "cosmetic_options")) {
            options.add(only(option, "custom_key", "name", "data"));
            JsonElement value = option.getAsJsonObject().get("data");
            if (value != null && !value.isJsonNull()) {
                variants.add(value.getAsString());
            }
        }
        JsonObject out = new JsonObject();
        JsonArray cosmetics = new JsonArray();
        for (JsonElement cosmetic : list(data, "cosmetics")) {
            JsonObject kept = only(cosmetic, "item_id", "name", "options", "data", "enabled", "group_id", "category");
            kept.addProperty("id", cosmetics.size() + 1); // LabyConnect's numbers the item for this account alone
            kept.add("data", values(kept.get("data")));
            cosmetics.add(kept);
        }
        JsonArray emotes = new JsonArray();
        for (JsonElement emote : list(data, "emotes")) {
            JsonObject kept = only(emote, "item_id", "name", "order", "rare");
            kept.addProperty("id", emotes.size() + 1);
            emotes.add(kept);
        }
        out.add("cosmetics", cosmetics);
        out.add("emotes", emotes);
        out.add("cosmetic_options", options);
        put(line("laby:user_items", out));
        return true;
    }

    /** Takes the account's own profile from {@code user_data_snapshot} or {@code _update}; false when it isn't there. */
    synchronized boolean profile(Packet packet) throws Exception {
        JsonObject data = data(packet);
        JsonArray sent = list(data, "users");
        if (data.has("user")) {
            sent.add(data.get("user"));
        }
        for (JsonElement user : sent) {
            JsonElement uuid = user.getAsJsonObject().get("uuid");
            if (uuid == null || !userId.matcher(uuid.getAsString()).matches()) {
                continue;
            }
            profile = user.getAsJsonObject();
            return true;
        }
        return false;
    }

    /** The profile's line. Only once everything is in: the profile comes first, the items say what's a variant. */
    private JsonObject profile() {
        JsonObject kept = only(profile, "role_ids", "emotes", "spray_packs", "using_laby_mod", "daily_emote_flat");
        kept.addProperty("uuid", USER_ID);
        kept.addProperty("name", USER_NAME);
        JsonArray cosmetics = new JsonArray();
        for (JsonElement cosmetic : list(profile, "cosmetics")) {
            JsonObject worn = only(cosmetic, "cosmetic_id", "options");
            worn.add("options", values(worn.get("options")));
            cosmetics.add(worn);
        }
        kept.add("cosmetics", cosmetics);
        JsonArray users = new JsonArray();
        users.add(kept);
        JsonObject out = new JsonObject();
        out.add("users", users);
        return line("laby:user_data_snapshot", out);
    }

    synchronized void write(Path file) throws Exception {
        if (profile != null) {
            put(profile());
        }
        for (JsonObject packet : packets.values()) {
            String text = GSON.toJson(packet.get("data"));
            // An offline game that records the replay has the replay's own id.
            if (!userId.matcher(USER_ID).matches() && userId.matcher(text).find() || TOKEN.matcher(text).find()) {
                throw new IllegalStateException("the account's id or a token is still in " + packet.get("id")
                        + ": extend Published");
            }
        }
        JsonObject header = new JsonObject();
        header.addProperty("type", "recording");
        header.addProperty("version", VERSION);
        header.addProperty("recordedAt", Instant.now().toString());
        header.addProperty("labymod", labymod);
        StringBuilder out = new StringBuilder(GSON.toJson(header)).append('\n');
        for (JsonObject packet : packets.values()) {
            // from the data, so the bytes can't hold anything the data doesn't
            packet.addProperty("frame", Base64.getEncoder().encodeToString(frame(json.decode(GSON.toJson(packet)))));
            out.append(GSON.toJson(packet)).append('\n');
        }
        Path part = file.resolveSibling(file.getFileName() + ".part");
        Files.write(part, out.toString().getBytes(StandardCharsets.UTF_8));
        Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
    }

    private void put(Packet packet) throws Exception {
        put(JsonParser.parseString(json.encode(packet)).getAsJsonObject());
    }

    private void put(JsonObject line) {
        packets.put(line.get("id").getAsString(), line);
    }

    private JsonObject data(Packet packet) throws Exception {
        return JsonParser.parseString(json.encode(packet)).getAsJsonObject().getAsJsonObject("data");
    }

    private static JsonObject line(String id, JsonObject data) {
        JsonObject line = new JsonObject();
        line.addProperty("id", id);
        line.add("data", data);
        return line;
    }

    /** An item's option values, with every id that isn't one of LabyMod's variants made the offline player's. */
    private JsonElement values(JsonElement values) {
        if (values == null || !values.isJsonArray()) {
            return JsonNull.INSTANCE;
        }
        JsonArray out = new JsonArray();
        for (JsonElement value : values.getAsJsonArray()) {
            boolean personal = !value.isJsonNull() && !variants.contains(value.getAsString())
                    && UUIDS.matcher(value.getAsString()).find();
            out.add(personal ? new JsonPrimitive(USER_ID) : value);
        }
        return out;
    }

    private static JsonObject only(JsonElement object, String... fields) {
        JsonObject out = new JsonObject();
        for (String field : fields) {
            if (object.getAsJsonObject().has(field)) {
                out.add(field, object.getAsJsonObject().get(field));
            }
        }
        return out;
    }

    private static JsonArray list(JsonObject object, String field) {
        JsonElement list = object.get(field);
        return list == null || list.isJsonNull() ? new JsonArray() : list.getAsJsonArray();
    }

    /** The packet as it goes over the wire, without the length in front. */
    private static byte[] frame(Packet packet) {
        EmbeddedChannel channel = new EmbeddedChannel(new PacketBinaryCodec(new Plain(null)));
        channel.writeOutbound(packet);
        ByteBuf bytes = channel.readOutbound();
        byte[] frame = ByteBufUtil.getBytes(bytes);
        bytes.release();
        channel.finishAndReleaseAll();
        return frame;
    }

    /** What the codec asks for the protocol's version. */
    private static final class Plain extends AbstractConnection {
        Plain(Channel channel) {
            super(channel);
        }

        @Override
        public void log(Level level, String message) {}
    }
}
