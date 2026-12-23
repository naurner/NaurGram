package ru.lexa.naurgram.installer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Edits a binary AndroidManifest.xml so that the app gets another package name
 * and can be installed next to Instagram. New strings go to the end of the string
 * pool and attributes are changed in place, so everything else stays as it was.
 *
 * Provider names must match what the module expects, see Branding.java.
 */
final class CopyManifest {
    private static final String OLD = Instagram.PACKAGE, NEW = Instagram.COPY_PACKAGE;
    private static final int STRING_POOL = 0x0001, START_ELEMENT = 0x0102;
    private static final int TYPE_REFERENCE = 1, TYPE_STRING = 3;

    private final byte[] data;
    private final ByteBuffer b;
    private final int poolSize, headerSize, stringsStart;
    private final List<String> strings = new ArrayList<>();
    private final int oldCount;
    private String element;
    private int attribute;

    private CopyManifest(byte[] xml) throws IOException {
        data = xml.clone();
        b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int flags = b.getInt(24);
        // UTF-16 without styles is what both aapt2 and Google Play produce.
        if (b.getShort(0) != 3 || b.getShort(8) != STRING_POOL || b.getInt(20) != 0 || (flags & 0x100) != 0) {
            throw new IOException("Unexpected manifest format");
        }
        headerSize = b.getShort(10);
        poolSize = b.getInt(12);
        oldCount = b.getInt(16);
        stringsStart = b.getInt(28);
        for (int i = 0; i < oldCount; i++) {
            int o = 8 + stringsStart + b.getInt(8 + headerSize + 4 * i);
            int n = b.getShort(o) & 0xFFFF;
            o += 2;
            if ((n & 0x8000) != 0) {
                n = (n & 0x7FFF) << 16 | b.getShort(o) & 0xFFFF;
                o += 2;
            }
            strings.add(new String(data, o, 2 * n, StandardCharsets.UTF_16LE));
        }
    }

    private interface Visitor {
        void attribute(String name);
    }

    private void visit(Visitor v) {
        for (int pos = 8 + poolSize; pos < data.length; pos += b.getInt(pos + 4)) {
            if (b.getShort(pos) != START_ELEMENT) continue;
            int ext = pos + b.getShort(pos + 2);
            element = strings.get(b.getInt(ext + 4));
            int first = ext + b.getShort(ext + 8), step = b.getShort(ext + 10), count = b.getShort(ext + 12);
            for (int i = 0; i < count; i++) {
                attribute = first + i * step;
                v.attribute(strings.get(b.getInt(attribute + 4)));
            }
        }
    }

    private String string() {
        return data[attribute + 15] == TYPE_STRING ? strings.get(b.getInt(attribute + 16)) : null;
    }

    private void set(String value) {
        int i = strings.subList(oldCount, strings.size()).indexOf(value);
        i = i < 0 ? strings.size() : oldCount + i;
        if (i == strings.size()) strings.add(value);
        b.putInt(attribute + 8, i);
        data[attribute + 15] = TYPE_STRING;
        b.putInt(attribute + 16, i);
    }

    private int reference() {
        return data[attribute + 15] == TYPE_REFERENCE ? b.getInt(attribute + 16) : 0;
    }

    /** Resource id of the icon of the application, or of the component with this name. */
    static int icon(byte[] xml, String component) throws IOException {
        CopyManifest m = new CopyManifest(xml);
        int[] found = {0, 0};
        m.visit(name -> {
            // Attributes are sorted by id: label, icon, name. So the icon comes before the name.
            if (name.equals("icon")) found[0] = m.reference();
            if (component == null && name.equals("icon") && m.element.equals("application")) found[1] = found[0];
            if (component != null && name.equals("name") && component.equals(m.string())) found[1] = found[0];
        });
        if (found[1] == 0) throw new IOException("No icon in the manifest");
        return found[1];
    }

    /**
     * @param oldIcon icon to replace, 0 if none; it is replaced only where the app itself or our alias uses it
     */
    static byte[] rename(byte[] xml, int oldIcon, int newIcon) throws IOException {
        CopyManifest m = new CopyManifest(xml);
        int[] label = {0};
        boolean[] renamed = {false};
        m.visit(name -> {
            String value = m.string();
            switch (name) {
                case "package":
                    if (m.element.equals("manifest") && OLD.equals(value)) {
                        m.set(NEW);
                        renamed[0] = true;
                    }
                    break;
                case "authorities":
                    if (value != null) m.set(authorities(value));
                    break;
                case "name":
                    if (!m.element.equals("permission") && !m.element.startsWith("uses-permission")) break;
                    // fall through
                case "permission":
                case "readPermission":
                case "writePermission":
                    if (value != null && value.startsWith(OLD + ".")) m.set(NEW + value.substring(OLD.length()));
                    break;
                case "taskAffinity":
                    // Otherwise screens of the two apps could end up in one task.
                    if (value != null && value.startsWith("com.instagram.")) m.set("naurgram." + value);
                    break;
                case "label":
                    if (m.element.equals("application")) label[0] = m.reference();
                    if (label[0] != 0 && m.reference() == label[0]) m.set("Naurgram");
                    break;
                case "icon":
                    if (oldIcon != 0 && m.reference() == oldIcon) m.b.putInt(m.attribute + 16, newIcon);
                    break;
                default:
            }
        });
        if (!renamed[0]) throw new IOException("No package name in the manifest");
        return m.build();
    }

    private static String authorities(String list) {
        StringBuilder s = new StringBuilder();
        for (String a : list.split(";")) {
            if (s.length() > 0) s.append(';');
            s.append(a.startsWith(OLD + ".") ? NEW + a.substring(OLD.length()) : "naurgram." + a);
        }
        return s.toString();
    }

    private byte[] build() {
        ByteArrayOutputStream blob = new ByteArrayOutputStream();
        blob.write(data, 8 + stringsStart, poolSize - stringsStart);
        int[] added = new int[strings.size() - oldCount];
        for (int i = 0; i < added.length; i++) {
            added[i] = blob.size();
            String s = strings.get(oldCount + i);
            byte[] chars = s.getBytes(StandardCharsets.UTF_16LE);
            blob.write(s.length() & 0xFF);
            blob.write(s.length() >> 8);
            blob.write(chars, 0, chars.length);
            blob.write(0);
            blob.write(0);
        }
        while (blob.size() % 4 != 0) blob.write(0);

        int start = headerSize + 4 * strings.size(), pool = start + blob.size();
        ByteBuffer out = ByteBuffer.allocate(data.length - poolSize + pool).order(ByteOrder.LITTLE_ENDIAN);
        out.put(data, 0, 8 + headerSize).put(data, 8 + headerSize, 4 * oldCount);
        for (int offset : added) out.putInt(offset);
        out.put(blob.toByteArray());
        out.put(data, 8 + poolSize, data.length - 8 - poolSize);
        out.putInt(4, out.capacity()).putInt(12, pool).putInt(16, strings.size()).putInt(28, start);
        return out.array();
    }
}
