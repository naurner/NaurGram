package ru.lexa.naurgram.installer;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** File name rules for APK bundles (.apks, .xapk, .apkm). */
final class BundleFiles {
    private static final List<String> OTHER_ABIS = Arrays.asList("armeabi_v7a", "armeabi", "x86", "x86_64", "mips");

    private BundleFiles() {
    }

    static String fileName(String entry) {
        String n = entry.replace('\\', '/');
        return n.substring(n.lastIndexOf('/') + 1);
    }

    static boolean isBase(String fileName) {
        String n = fileName.toLowerCase(Locale.ROOT);
        return n.equals("base.apk") || n.equals("com.instagram.android.apk");
    }

    /** Native code for another processor: useless here, only takes up space. */
    static boolean isOtherAbi(String fileName) {
        String n = fileName.toLowerCase(Locale.ROOT).replace('-', '_');
        if (!n.endsWith(".apk")) return false;
        n = n.substring(0, n.length() - 4);
        for (String abi : OTHER_ABIS) {
            if (n.endsWith("config." + abi)) return true;
        }
        return false;
    }

    /** LSPatch tells splits from the main APK by the "split_" prefix, which .xapk files lack. */
    static String splitName(String fileName) {
        return fileName.startsWith("split_") ? fileName : "split_" + fileName;
    }
}
