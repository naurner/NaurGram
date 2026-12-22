package ru.lexa.naurgram.installer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import pxb.android.axml.AxmlReader;
import pxb.android.axml.AxmlVisitor;
import pxb.android.axml.NodeVisitor;

/**
 * A bundle's main APK lists the kinds of splits it cannot work without, for example
 * "base__density". Google Play Protect rejects an install that lacks one of them.
 */
final class SplitTypes {
    private SplitTypes() {
    }

    static boolean complete(List<File> apks) throws IOException {
        Set<String> required = new HashSet<>(), present = new HashSet<>();
        for (File f : apks) read(f, required, present);
        return present.containsAll(required);
    }

    private static void read(File apk, Set<String> required, Set<String> present) throws IOException {
        ByteArrayOutputStream manifest = new ByteArrayOutputStream();
        try (ZipFile z = new ZipFile(apk)) {
            ZipEntry e = z.getEntry("AndroidManifest.xml");
            if (e == null) throw new IOException("No manifest in " + apk.getName());
            byte[] buf = new byte[1 << 16];
            try (InputStream in = z.getInputStream(e)) {
                for (int n; (n = in.read(buf)) > 0; ) manifest.write(buf, 0, n);
            }
        }
        new AxmlReader(manifest.toByteArray()).accept(new AxmlVisitor() {
            @Override
            public NodeVisitor child(String ns, String name) {
                return new NodeVisitor() {
                    @Override
                    public void attr(String ns, String name, int id, int type, Object value) {
                        if ("requiredSplitTypes".equals(name)) add(required, value);
                        else if ("splitTypes".equals(name)) add(present, value);
                    }
                };
            }
        });
    }

    private static void add(Set<String> to, Object value) {
        for (String s : String.valueOf(value).split(",")) {
            if (!s.trim().isEmpty()) to.add(s.trim());
        }
    }
}
