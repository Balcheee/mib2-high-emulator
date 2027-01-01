package emu;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/**
 * Reads a disk image with the QNX6 file system (app.img in the update). It only reads. The layout is described in the
 * documentation of the Linux kernel, "The QNX6 Filesystem".
 *
 * The disk describes itself twice, near the beginning and at the end; the valid description with the higher number
 * counts. It leads to the table of all files (inodes). A file is a tree of blocks with 16 entries at the top.
 */
final class Qnx6 implements Tree {
    private static final int MAGIC = 0x68191122, FIRST = 0x2000, BLOCKS = 0x3000, NODE = 128, ENTRY = 32, NONE = -1;
    private final FileChannel disk;
    private int blockSize, blocks;
    private ByteBuffer nodes, names;

    private Qnx6(FileChannel disk) { this.disk = disk; }

    static Qnx6 open(Path file) throws IOException {
        FileChannel c = FileChannel.open(file); Qnx6 q = new Qnx6(c);
        try { q.begin(file); return q; } catch (IOException | RuntimeException e) { c.close(); throw e; }
    }

    private void begin(Path file) throws IOException {
        ByteBuffer one = description(FIRST), two = null;
        // without a valid first one its size is not known, but then the second one is 4096 bytes before the end
        long end = one == null ? disk.size() - 0x1000 : BLOCKS + (one.getInt(60) & 0xffffffffL) * one.getInt(48);
        if (end > FIRST) two = description(end);
        ByteBuffer d = one == null || two != null && Long.compareUnsigned(two.getLong(8), one.getLong(8)) > 0 ? two : one;
        if (d == null) throw new IOException(file.getFileName() + " is not a QNX6 disk.");
        blockSize = d.getInt(48); blocks = d.getInt(60);
        if (Integer.bitCount(blockSize) != 1 || blockSize < 512 || blockSize > 65536 || blocks <= 0) throw damaged();
        nodes = whole(d, 72); names = whole(d, 232);
    }

    /** null if there is none or its checksum is wrong */
    private ByteBuffer description(long at) throws IOException {
        if (at < 0 || at + 512 > disk.size()) return null;
        ByteBuffer b = raw(at, 512); if (b.getInt(0) != MAGIC) return null;
        int c = 0; for (int i = 8; i < 512; i++) { c ^= (b.get(i) & 255) << 24; for (int k = 0; k < 8; k++) c = c < 0 ? c << 1 ^ 0x04c11db7 : c << 1; }
        return c == b.getInt(4) ? b : null;
    }

    /** one of the disk's own tables */
    private ByteBuffer whole(ByteBuffer d, int at) throws IOException {
        long size = d.getLong(at); if (size < 0 || size > 1 << 28) throw damaged();
        return ByteBuffer.wrap(new Data(d, size, at + 8, d.get(at + 72)).readAllBytes()).order(ByteOrder.LITTLE_ENDIAN);
    }

    @Override public void each(Visitor v) throws IOException { folder(1, "", v, new HashSet<>()); }

    private void folder(int number, String path, Visitor v, Set<Integer> seen) throws IOException {
        if (!seen.add(number)) throw damaged();                         // a folder inside itself
        byte[] list = data(number).readAllBytes(); ByteBuffer b = ByteBuffer.wrap(list).order(ByteOrder.LITTLE_ENDIAN);
        for (int at = 0; at + ENTRY <= list.length; at += ENTRY) {
            int child = b.getInt(at), length = b.get(at + 4) & 255; if (child == 0 || length == 0) continue;
            String name = length <= ENTRY - 5 ? new String(list, at + 5, length, StandardCharsets.UTF_8) : longName(b.getInt(at + 8));
            if (name.equals(".") || name.equals("..")) continue;
            String full = path + name; int node = node(child);
            switch (nodes.getShort(node + 32) & 0170000) {
                case 0100000 -> v.entry(full, FILE, nodes.getLong(node), data(child));
                case 0120000 -> v.entry(full, LINK, nodes.getLong(node), data(child));
                case 0040000 -> { v.entry(full, FOLDER, 0, null); folder(child, full + "/", v, seen); }
                default -> { }                                          // devices and the like
            }
        }
    }

    private String longName(int block) throws IOException {
        long at = (block & 0xffffffffL) * blockSize; if (at + blockSize > names.capacity()) throw damaged();
        int length = names.getShort((int) at) & 0xffff; if (length > blockSize - 2) throw damaged();
        return new String(names.array(), (int) at + 2, length, StandardCharsets.UTF_8);
    }

    private int node(int number) throws IOException {
        long at = (number - 1L) * NODE; if (number < 1 || at + NODE > nodes.capacity()) throw damaged(); return (int) at;
    }

    private Data data(int number) throws IOException {
        int at = node(number); long size = nodes.getLong(at); if (size < 0) throw damaged();
        return new Data(nodes, size, at + 36, nodes.get(at + 100));
    }

    private ByteBuffer raw(long at, int n) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
        while (b.hasRemaining()) if (disk.read(b, at + b.position()) < 0) throw damaged();
        return b;
    }

    @Override public void close() throws IOException { disk.close(); }
    private static IOException damaged() { return new IOException("The disk image is damaged."); }

    /** The content of a file. Blocks that lie behind each other are read in one go. */
    private final class Data extends InputStream {
        private static final int ATONCE = 1 << 20;
        private final int[] top = new int[16];
        private final ByteBuffer[] table;                               // the block tables on the way to the present block
        private final long[] tableOf;
        private final int levels;
        private final long size;
        private long pos;
        private InputStream now = new ByteArrayInputStream(new byte[0]);

        Data(ByteBuffer b, long size, int pointers, int levels) throws IOException {
            if (levels < 0 || levels > 5) throw damaged();
            for (int i = 0; i < 16; i++) top[i] = b.getInt(pointers + 4 * i);
            this.size = size; this.levels = levels; table = new ByteBuffer[levels]; tableOf = new long[levels];
            if (size > room()) throw damaged();
        }

        private long room() { long n = 16L * blockSize; for (int i = 0; i < levels; i++) n *= blockSize / 4; return n; }

        /** where the block with this number in the file lies on the disk */
        private int place(long number) throws IOException {
            long share = 1; for (int i = 0; i < levels; i++) share *= blockSize / 4;
            int block = top[(int) (number / share)];
            for (int i = 0; i < levels && block != NONE; i++) {
                long which = number / share; share /= blockSize / 4;
                if (table[i] == null || tableOf[i] != which) { table[i] = raw(start(block), blockSize); tableOf[i] = which; }
                block = table[i].getInt((int) (number / share % (blockSize / 4)) * 4);
            }
            return block;
        }

        private long start(int block) throws IOException { if (block < 0 || block >= blocks) throw damaged(); return BLOCKS + (long) block * blockSize; }

        private boolean fill() throws IOException {
            if (pos >= size) return false;
            long number = pos / blockSize; int first = place(number), n = 1;
            while (n * blockSize < ATONCE && (number + n) * blockSize < size && first != NONE && place(number + n) == first + n) n++;
            if (first != NONE) start(first + n - 1);
            int bytes = (int) Math.min((long) n * blockSize, size - pos);
            now = new ByteArrayInputStream(first == NONE ? new byte[bytes] : raw(start(first), bytes).array()); pos += bytes; return true;      // a gap reads as zeros
        }

        @Override public int read() throws IOException { int c = now.read(); return c >= 0 || !fill() ? c : now.read(); }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0; int n = now.read(b, off, len); return n >= 0 || !fill() ? n : now.read(b, off, len);
        }
    }
}
