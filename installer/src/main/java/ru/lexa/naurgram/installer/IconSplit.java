package ru.lexa.naurgram.installer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Naurgram's launcher icons: a small split APK that comes inside the module.
 * Android wants the same version code in every split, so it is written in place
 * of a marker. The APK is stored uncompressed and gets its signature later.
 */
final class IconSplit {
    static final String FILE = "split_naurgram.apk";
    /** The alias whose icon is swapped with the standard one in the copy. */
    static final String FIRST = "ru.lexa.naurgram.icon.naurgram";
    private static final String ASSET = "assets/icons.apk";
    /** versionCode in icons/AndroidManifest.xml. */
    private static final int MARKER = 1312904530;

    private IconSplit() {
    }

    static void write(InputStream module, int versionCode, File out) throws IOException {
        byte[] apk = null;
        try (ZipInputStream z = new ZipInputStream(module)) {
            for (ZipEntry e; apk == null && (e = z.getNextEntry()) != null; ) {
                if (e.getName().equals(ASSET)) apk = read(z);
            }
        }
        if (apk == null) throw new IOException("No icons in the module");
        setVersion(apk, versionCode);
        try (OutputStream o = new FileOutputStream(out)) {
            o.write(apk);
        }
    }

    static void setVersion(byte[] apk, int versionCode) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(apk).order(ByteOrder.LITTLE_ENDIAN);
        // Local file header of the manifest: sizes and name length are at fixed offsets.
        int header = -1;
        for (int i = 0; b.getInt(i) == 0x04034b50; ) {
            int size = b.getInt(i + 18), name = b.getShort(i + 26), extra = b.getShort(i + 28);
            if (new String(apk, i + 30, name, java.nio.charset.StandardCharsets.UTF_8).equals("AndroidManifest.xml")) {
                header = i;
                break;
            }
            i += 30 + name + extra + size;
        }
        if (header < 0) throw new IOException("No manifest in the icons");
        int start = header + 30 + b.getShort(header + 26) + b.getShort(header + 28);
        int size = b.getInt(header + 18);
        int oldCrc = b.getInt(header + 14);
        if (replace(b, start, start + size, MARKER, versionCode) != 1) throw new IOException("Bad icons manifest");
        CRC32 crc = new CRC32();
        crc.update(apk, start, size);
        // Once in the local header, once in the central directory.
        if (replace(b, 0, apk.length, oldCrc, (int) crc.getValue()) != 2) throw new IOException("Bad icons archive");
    }

    private static int replace(ByteBuffer b, int from, int to, int old, int value) {
        int n = 0;
        for (int i = from; i + 4 <= to; i++) {
            if (b.getInt(i) == old) {
                b.putInt(i, value);
                n++;
            }
        }
        return n;
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 14];
        for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
        return o.toByteArray();
    }
}
