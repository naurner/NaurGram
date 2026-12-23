package ru.lexa.naurgram.installer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Replaces the manifest of an APK in a way that can be undone.
 *
 * The new manifest is added after the existing entries, together with the old
 * zip directory. Nothing else moves, so {@link #restore} gives back the original
 * file bit for bit, and Meta's signature can be checked again on every update.
 * The signature block is kept for LSPatch, which reads the certificate from it.
 */
final class CopyApk {
    private static final String MANIFEST = "AndroidManifest.xml";
    private static final long MAGIC = 0x31304443_5255414EL; // "NAURCD01"
    private static final int DIRECTORY_ENTRY = 0x02014b50;

    private CopyApk() {
    }

    static byte[] manifest(File apk) throws IOException {
        try (ZipFile z = new ZipFile(apk)) {
            ZipEntry e = z.getEntry(MANIFEST);
            if (e == null) throw new IOException("No manifest in " + apk.getName());
            try (InputStream in = z.getInputStream(e)) {
                return read(in);
            }
        }
    }

    static void write(File from, byte[] manifest, File to) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(from, "r"); RandomAccessFile out = new RandomAccessFile(to, "rw")) {
            Layout zip = new Layout(in);
            ByteArrayOutputStream packed = new ByteArrayOutputStream();
            try (DeflaterOutputStream d = new DeflaterOutputStream(packed)) {
                d.write(zip.tail);
            }
            CRC32 crc = new CRC32();
            crc.update(manifest);

            out.setLength(0);
            copy(in, 0, zip.block, out);
            // Uncompressed data has to start at a multiple of 4.
            int header = 30 + MANIFEST.length();
            int extra = (int) (-(zip.block + header) & 3);
            ByteBuffer b = buffer(header + extra + manifest.length + 20 + packed.size());
            b.putInt(0x04034b50).putShort((short) 10).putShort((short) 0).putShort((short) 0)
                    .putShort((short) 0).putShort((short) 0x21).putInt((int) crc.getValue())
                    .putInt(manifest.length).putInt(manifest.length)
                    .putShort((short) MANIFEST.length()).putShort((short) extra)
                    .put(MANIFEST.getBytes(StandardCharsets.UTF_8)).position(header + extra);
            b.put(manifest).putLong(MAGIC).putInt((int) zip.block).putInt(packed.size()).putInt(zip.tail.length)
                    .put(packed.toByteArray());
            out.write(b.array());
            copy(in, zip.block, zip.directory - zip.block, out);

            byte[] tail = zip.tail.clone();
            ByteBuffer t = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN);
            int e = zip.manifestEntry();
            t.putShort(e + 8, (short) 0).putShort(e + 10, (short) 0).putInt(e + 16, (int) crc.getValue())
                    .putInt(e + 20, manifest.length).putInt(e + 24, manifest.length).putInt(e + 42, (int) zip.block);
            t.putInt(zip.end + 16, (int) out.getFilePointer());
            out.write(tail);
        }
    }

    /** Turns a file made by {@link #write} back into the original; false if it is not one. */
    static boolean restore(File from, File to) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(from, "r")) {
            Layout zip = new Layout(in);
            ByteBuffer t = ByteBuffer.wrap(zip.tail).order(ByteOrder.LITTLE_ENDIAN);
            long entry = t.getInt(zip.manifestEntry() + 42) & 0xFFFFFFFFL;
            ByteBuffer h = readAt(in, entry, 30);
            long note = entry + 30 + h.getShort(26) + h.getShort(28) + h.getInt(18);
            if (note + 20 > in.length()) return false;
            ByteBuffer n = readAt(in, note, 20);
            if (n.getLong(0) != MAGIC) return false;
            byte[] packed = readAt(in, note + 20, n.getInt(12)).array();
            byte[] tail;
            try (InputStream i = new InflaterInputStream(new ByteArrayInputStream(packed))) {
                tail = read(i);
            }
            if (tail.length != n.getInt(16)) throw new IOException("Damaged copy");
            try (RandomAccessFile out = new RandomAccessFile(to, "rw")) {
                out.setLength(0);
                copy(in, 0, n.getInt(8) & 0xFFFFFFFFL, out);
                copy(in, zip.block, zip.directory - zip.block, out);
                out.write(tail);
            }
            return true;
        }
    }

    /** Entries, signature block, directory, end record. */
    private static final class Layout {
        /** Where the signature block starts; same as directory if there is none. */
        final long block;
        final long directory;
        /** Directory and end record. */
        final byte[] tail;
        /** Position of the end record in the tail. */
        final int end;

        Layout(RandomAccessFile f) throws IOException {
            int n = (int) Math.min(f.length(), 22 + 0xFFFF);
            ByteBuffer b = readAt(f, f.length() - n, n);
            int e = n - 22;
            while (e >= 0 && (b.getInt(e) != 0x06054b50 || (b.getShort(e + 20) & 0xFFFF) != n - e - 22)) e--;
            if (e < 0) throw new IOException("Not a zip file");
            directory = b.getInt(e + 16) & 0xFFFFFFFFL;
            long endAt = f.length() - n + e;
            if (directory > endAt || endAt - directory > 64 << 20) throw new IOException("Bad zip directory");
            end = (int) (endAt - directory);
            tail = readAt(f, directory, (int) (f.length() - directory)).array();
            long start = directory;
            if (directory >= 32) {
                ByteBuffer s = readAt(f, directory - 24, 24);
                if (Arrays.equals(Arrays.copyOfRange(s.array(), 8, 24),
                        "APK Sig Block 42".getBytes(StandardCharsets.US_ASCII))) {
                    start = directory - s.getLong(0) - 8;
                    if (start < 0) throw new IOException("Bad signature block");
                }
            }
            block = start;
        }

        int manifestEntry() throws IOException {
            ByteBuffer t = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i + 46 <= end && t.getInt(i) == DIRECTORY_ENTRY; ) {
                int name = t.getShort(i + 28) & 0xFFFF;
                if (new String(tail, i + 46, name, StandardCharsets.UTF_8).equals(MANIFEST)) return i;
                i += 46 + name + (t.getShort(i + 30) & 0xFFFF) + (t.getShort(i + 32) & 0xFFFF);
            }
            throw new IOException("No manifest in the zip");
        }
    }

    private static ByteBuffer buffer(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static ByteBuffer readAt(RandomAccessFile f, long pos, int size) throws IOException {
        ByteBuffer b = buffer(size);
        f.seek(pos);
        f.readFully(b.array());
        return b;
    }

    private static void copy(RandomAccessFile in, long pos, long size, RandomAccessFile out) throws IOException {
        FileChannel source = in.getChannel();
        for (long done = 0; done < size; ) {
            long n = source.transferTo(pos + done, Math.min(size - done, 1 << 24), out.getChannel());
            if (n <= 0) throw new IOException("Unexpected end of file");
            done += n;
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
        return o.toByteArray();
    }
}
