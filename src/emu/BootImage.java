package emu;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * The system image of the update (mifs-stage2.img): an image file system of QNX, compressed in pieces.
 *
 * Outside: "LZOZ", the size of an unpacked piece, then the packed size of each piece up to a 0. The pieces begin at
 * 2048, each one at a multiple of 512. Inside: the header "imagefs", a list of all files and folders, the contents.
 */
final class BootImage implements Tree {
    private static final int HEADER = 2048, STEP = 512, MAX = 1 << 30;
    private final byte[] image;
    private final ByteBuffer b;

    private BootImage(byte[] image) { this.image = image; b = ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN); }

    static BootImage open(Path file) throws IOException {
        byte[] packed = Files.readAllBytes(file);
        if (!starts(packed, "LZOZ") || packed.length < HEADER) throw unknown(file);
        BootImage r = new BootImage(unpack(packed));
        if (!starts(r.image, "imagefs") || r.image.length < 92) throw unknown(file);
        return r;
    }

    private static byte[] unpack(byte[] packed) throws IOException {
        ByteBuffer head = ByteBuffer.wrap(packed, 0, HEADER).order(ByteOrder.LITTLE_ENDIAN);
        int piece = head.getInt(4), pieces = 0; while (8 + 4 * pieces < HEADER && head.getInt(8 + 4 * pieces) != 0) pieces++;
        if (piece <= 0 || (long) piece * pieces > MAX) throw damaged();
        byte[] out = new byte[piece * pieces]; int from = HEADER, to = 0;
        for (int i = 0; i < pieces; i++) {
            int size = head.getInt(8 + 4 * i), n = Lzo.unpack(packed, from, size, out, to);
            if (n > piece || n < piece && i < pieces - 1) throw damaged();
            to += n; from = (from + size + STEP - 1) / STEP * STEP;
        }
        return Arrays.copyOf(out, to);
    }

    @Override public void each(Visitor v) throws IOException {
        int at = b.getInt(16), end = b.getInt(12);
        if (at < 0 || end > image.length) throw damaged();
        while (at >= 0 && at <= end - 24) {
            int size = b.getShort(at) & 0xffff, type = b.getInt(at + 8) & 0170000;
            if (size == 0) return;
            if (size < 24 || size > end - at) throw damaged();
            if (type == 0100000) {
                int from = b.getInt(at + 24), length = b.getInt(at + 28); String path = text(at + 32, at + size);
                if (from < 0 || length < 0 || from > image.length - length) throw damaged();
                v.entry(path, FILE, length, new ByteArrayInputStream(image, from, length));
            } else if (type == 0120000) {
                int from = at + 28 + (b.getShort(at + 24) & 0xffff), length = b.getShort(at + 26) & 0xffff;
                if (length > at + size - from) throw damaged();
                v.entry(text(at + 28, at + size), LINK, length, new ByteArrayInputStream(image, from, length));
            } else if (type == 0040000) {
                String path = text(at + 24, at + size); if (!path.isEmpty()) v.entry(path, FOLDER, 0, null);      // the empty one is the image itself
            }
            at += size;
        }
    }

    private String text(int from, int end) throws IOException {
        for (int i = from; i < end; i++) if (image[i] == 0) return new String(image, from, i - from, StandardCharsets.UTF_8);
        throw damaged();
    }

    @Override public void close() { }

    private static boolean starts(byte[] b, String s) { return b.length >= s.length() && new String(b, 0, s.length(), StandardCharsets.ISO_8859_1).equals(s); }
    private static IOException unknown(Path f) { return new IOException(f.getFileName() + " is not a system image of a kind that is known here."); }
    private static IOException damaged() { return new IOException("The system image is damaged."); }
}
