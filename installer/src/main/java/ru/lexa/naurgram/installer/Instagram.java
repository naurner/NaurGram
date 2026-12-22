package ru.lexa.naurgram.installer;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** What is known about the Instagram installed on this phone. */
final class Instagram {
    static final String PACKAGE = "com.instagram.android";
    /** Versions the module has a name table for (V.java); the first one is recommended. */
    static final List<String> VERSIONS = Arrays.asList("460.0.0.45.74", "453.0.0.55.79");
    static final String ORIGIN = "assets/lspatch/origin.apk";
    static final String MODULE = "ru.lexa.igmod.apk";

    /** Instagram's original certificate and the one it was rotated to (Android 13+). */
    private static final List<String> META = Arrays.asList(
            "5f3e50f435583c9ae626302a71f7340044087a7e2c60adacfc254205a993e305",
            "3a10c50c18ba937506c2875e9047be74f8fd8b86fae2ff9feaa50a81fcb4c014");
    /** LSPatch's public default key, also used by make-apks.py. */
    private static final String OURS =
            "c081890cf2a1adf13e56d7b50a4f3d8edb35b7c46d6ccc732dd997b7e433be1d";

    enum Kind { NONE, ORIGINAL, NAURGRAM, FOREIGN }

    final Kind kind;
    final String version;
    /** Part of the firmware: can be updated by Meta only, never replaced. */
    final boolean system;
    /** Installed Naurgram already has the module bundled with this app. */
    final boolean current;
    final List<File> apks;

    private Instagram(Kind kind, String version, boolean system, boolean current, List<File> apks) {
        this.kind = kind;
        this.version = version;
        this.system = system;
        this.current = current;
        this.apks = apks;
    }

    boolean supported() {
        return VERSIONS.contains(version);
    }

    static Instagram installed(Context c) {
        PackageInfo p;
        try {
            p = c.getPackageManager().getPackageInfo(PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES);
        } catch (PackageManager.NameNotFoundException e) {
            return new Instagram(Kind.NONE, "", false, false, Collections.emptyList());
        }
        List<File> apks = new ArrayList<>();
        apks.add(new File(p.applicationInfo.sourceDir));
        if (p.applicationInfo.splitSourceDirs != null) {
            for (String s : p.applicationInfo.splitSourceDirs) apks.add(new File(s));
        }
        Kind kind = Kind.FOREIGN;
        boolean current = false;
        if (signedBy(p.signingInfo, META)) {
            kind = Kind.ORIGINAL;
        } else if (signedBy(p.signingInfo, Collections.singletonList(OURS))) {
            // The key is shared by everything patched with LSPatch, so look for our module too.
            try (ZipFile z = new ZipFile(apks.get(0))) {
                ZipEntry module = z.getEntry("assets/lspatch/modules/" + MODULE);
                if (module != null && z.getEntry(ORIGIN) != null) {
                    kind = Kind.NAURGRAM;
                    current = module.getCrc() == bundledCrc(c);
                }
            } catch (IOException ignored) {
            }
        }
        boolean system = (p.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        return new Instagram(kind, p.versionName, system, current, apks);
    }

    static boolean isMeta(byte[] certificate) {
        return META.contains(sha256(certificate));
    }

    private static boolean signedBy(SigningInfo info, List<String> hashes) {
        if (info == null) return false;
        Signature[] certs = info.hasMultipleSigners()
                ? info.getApkContentsSigners() : info.getSigningCertificateHistory();
        if (certs == null) return false;
        for (Signature s : certs) {
            if (hashes.contains(sha256(s.toByteArray()))) return true;
        }
        return false;
    }

    private static long bundledCrc = -1;

    private static synchronized long bundledCrc(Context c) throws IOException {
        if (bundledCrc < 0) {
            CRC32 crc = new CRC32();
            byte[] buf = new byte[1 << 16];
            try (InputStream in = c.getAssets().open(MODULE)) {
                for (int n; (n = in.read(buf)) > 0; ) crc.update(buf, 0, n);
            }
            bundledCrc = crc.getValue();
        }
        return bundledCrc;
    }

    private static String sha256(byte[] data) {
        try {
            StringBuilder s = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) s.append(String.format("%02x", b));
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
