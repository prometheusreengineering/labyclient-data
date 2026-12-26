package ing.prometheusreengineer.minecraft.labyclient.replay;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * As much of LabyConnect's wire format as the replay needs: a frame is its length (a varint) and that many bytes, which
 * start with {@code 0x50}, the packet's namespace and its name. The rest is the packet's fields, which the replay sends
 * back as recorded and never reads.
 */
final class Frames {
    private static final byte PLAINTEXT = 0x50;
    /** LabyMod's own limit: a length of three varint bytes. */
    private static final int MAX = 1 << 21;

    private Frames() {}

    /** The next frame, or null once the game has hung up. */
    static byte[] read(DataInputStream in) throws IOException {
        int length = 0;
        for (int shift = 0; ; shift += 7) {
            int next = in.read();
            if (next < 0) {
                if (shift == 0) {
                    return null;
                }
                throw new EOFException();
            }
            length |= (next & 0x7F) << shift;
            if (length >= MAX || shift > 14) {
                throw new IOException("a frame of " + length + " bytes");
            }
            if ((next & 0x80) == 0) {
                byte[] frame = new byte[length];
                in.readFully(frame);
                return frame;
            }
        }
    }

    static void write(OutputStream out, byte[] frame) throws IOException {
        ByteBuffer all = ByteBuffer.allocate(5 + frame.length);
        varint(all, frame.length);
        all.put(frame);
        out.write(all.array(), 0, all.position());
        out.flush();
    }

    /** Which packet it is: {@code laby:user_items_request}. */
    static String id(byte[] frame) throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(frame);
        if (!buffer.hasRemaining() || buffer.get() != PLAINTEXT) {
            throw new IOException("not a LabyConnect packet");
        }
        return string(buffer) + ":" + string(buffer);
    }

    /** {@code id} with {@code request}'s fields: LabyConnect answers a keep-alive with the time it was sent. */
    static byte[] echo(String id, byte[] request) throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(request, 1, request.length - 1);
        string(buffer);
        string(buffer);
        byte[] namespace = id.substring(0, id.indexOf(':')).getBytes(StandardCharsets.UTF_8);
        byte[] name = id.substring(id.indexOf(':') + 1).getBytes(StandardCharsets.UTF_8);
        ByteBuffer out = ByteBuffer.allocate(11 + namespace.length + name.length + buffer.remaining());
        out.put(PLAINTEXT);
        varint(out, namespace.length);
        out.put(namespace);
        varint(out, name.length);
        out.put(name);
        out.put(buffer);
        return Arrays.copyOf(out.array(), out.position());
    }

    private static String string(ByteBuffer buffer) throws IOException {
        int length = 0;
        int shift = 0;
        byte next;
        do {
            if (!buffer.hasRemaining() || shift > 28) {
                throw new IOException("not a LabyConnect packet");
            }
            next = buffer.get();
            length |= (next & 0x7F) << shift;
            shift += 7;
        } while ((next & 0x80) != 0);
        if (length < 0 || length > buffer.remaining()) {
            throw new IOException("not a LabyConnect packet");
        }
        byte[] text = new byte[length];
        buffer.get(text);
        return new String(text, StandardCharsets.UTF_8);
    }

    private static void varint(ByteBuffer out, int value) {
        while ((value & ~0x7F) != 0) {
            out.put((byte) (value & 0x7F | 0x80));
            value >>>= 7;
        }
        out.put((byte) value);
    }
}
