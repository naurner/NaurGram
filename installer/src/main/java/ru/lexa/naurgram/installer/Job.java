package ru.lexa.naurgram.installer;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.format.Formatter;
import android.util.Log;

import com.android.apksig.ApkVerifier;

import org.lsposed.patch.ApkPatcher;
import org.lsposed.patch.KeystoreSpec;
import org.lsposed.patch.PatchSpec;
import org.lsposed.patch.util.Logger;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/** Patches Instagram and installs the result. Lives as long as the process, one task at a time. */
final class Job {
    private static final String TAG = "NaurgramInstaller";
    private static final long DIALOG_DELAY = 20_000;

    enum Step { COPY, VERIFY, PATCH, INSTALL }

    interface Listener {
        void onJobChanged();
    }

    /** An error with a message meant for the user. */
    private static final class UserError extends Exception {
        UserError(String message) {
            super(message);
        }
    }

    private static Job instance;

    static synchronized Job get(Context c) {
        if (instance == null) instance = new Job(c.getApplicationContext());
        return instance;
    }

    private final Context c;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final File input, work;

    Listener listener;
    /** Running step, or null when idle. */
    Step step;
    /** 0..100, or -1 when unknown. */
    int percent = -1;
    String error;
    private volatile int sessionId = -1;
    private volatile long committedAt;
    private volatile boolean installingCopy;

    private Job(Context c) {
        this.c = c;
        input = new File(c.getFilesDir(), "input");
        work = new File(c.getFilesDir(), "work");
        // Whatever an interrupted run or an older version of this app left behind.
        // The current "ready" folders are complete by definition: they appear by a rename.
        File[] old = c.getFilesDir().listFiles();
        if (old != null) for (File f : old) {
            if (!f.equals(ready(false)) && !f.equals(ready(true))) delete(f);
        }
    }

    boolean running() {
        return step != null;
    }

    private File ready(boolean copy) {
        return new File(c.getFilesDir(), (copy ? "ready-copy-" : "ready-") + BuildConfig.VERSION_CODE);
    }

    boolean isReady(boolean copy) {
        return ready(copy).isDirectory();
    }

    void reset() {
        error = null;
        delete(ready(false));
        delete(ready(true));
    }

    /**
     * Patches the installed app, or the file the user picked.
     *
     * @param copy make a separate app that is installed next to Instagram
     */
    void patch(Instagram installed, Uri picked, boolean copy) {
        if (running()) return;
        start(Step.COPY, () -> {
            try {
                reset();
                List<File> apks = picked != null ? fromFile(picked)
                        : installed.kind == Instagram.Kind.NAURGRAM ? fromNaurgram(installed.apks)
                        : fromInstalled(installed.apks);
                List<File> all = new ArrayList<>(apks);
                all.add(iconSplit(apks.get(0)));
                runPatcher(copy ? renamed(all) : all, ready(copy));
            } finally {
                delete(input);
                delete(work);
            }
        });
    }

    void install(boolean copy) {
        if (running()) return;
        installingCopy = copy;
        start(Step.INSTALL, () -> commit(copy));
    }

    /** The system dialog can be dismissed without any answer; this asks again. */
    void askAgain() {
        if (!waitingForUser()) return;
        step = null;
        install(installingCopy);
    }

    /** The system may need several seconds to check the APK before it shows its dialog. */
    boolean waitingForUser() {
        return step == Step.INSTALL && committedAt > 0
                && SystemClock.elapsedRealtime() - committedAt >= DIALOG_DELAY;
    }

    void installFinished(int session, int status, String message) {
        if (session != sessionId) return;
        Log.i(TAG, "install status " + status + ": " + message);
        ui.post(() -> {
            step = null;
            if (status == PackageInstaller.STATUS_SUCCESS) {
                reset();
            } else {
                error = describe(status, message);
            }
            changed();
        });
    }

    private String describe(int status, String message) {
        // Reported as "aborted", but it was the package verifier, not the user.
        if (message != null && message.contains("VERIFICATION_FAILURE")) return c.getString(R.string.e_verifier);
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                return c.getString(R.string.e_cancelled);
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                return c.getString(R.string.e_blocked);
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                return c.getString(R.string.e_conflict);
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                return c.getString(R.string.e_space, Formatter.formatFileSize(c, size(ready(installingCopy))));
            default:
                return c.getString(R.string.e_generic, message);
        }
    }

    // ---- getting the original APKs

    private List<File> fromInstalled(List<File> apks) throws Exception {
        requireSpace(size(apks));
        // The system has already checked the signature of an installed app.
        return apks;
    }

    /** A patched APK carries the untouched original inside. */
    private List<File> fromNaurgram(List<File> apks) throws Exception {
        requireSpace(size(apks));
        input.mkdirs();
        List<File> out = new ArrayList<>();
        long total = size(apks), done = 0;
        for (File apk : apks) {
            // Our own icons are added again from this app.
            if (apk.getName().equals(IconSplit.FILE)) continue;
            try (ZipFile z = new ZipFile(apk)) {
                ZipEntry e = z.getEntry(Instagram.ORIGIN);
                if (e == null) throw new IOException("No original inside " + apk.getName());
                File f = new File(input, apk.getName());
                try (InputStream in = z.getInputStream(e)) {
                    done = copy(in, f, done, total);
                }
                out.add(f);
            }
        }
        for (File f : out) {
            // The copy keeps what is needed to get Meta's file back.
            File original = new File(input, "original.tmp");
            if (CopyApk.restore(f, original) && !original.renameTo(f)) throw new IOException("Cannot rename the file");
        }
        verify(out);
        return out;
    }

    private List<File> fromFile(Uri uri) throws Exception {
        input.mkdirs();
        File bundle = new File(input, "picked.bin");
        long size;
        try (android.content.res.AssetFileDescriptor fd = c.getContentResolver().openAssetFileDescriptor(uri, "r")) {
            size = fd == null ? -1 : fd.getLength();
        }
        if (size > 0) requireSpace(size);
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Cannot open the file");
            copy(in, bundle, 0, size);
        }
        List<File> apks;
        try (ZipFile z = new ZipFile(bundle)) {
            if (z.getEntry("AndroidManifest.xml") != null) {
                apks = new ArrayList<>();
                File base = new File(input, "base.apk");
                if (!bundle.renameTo(base)) throw new IOException("Cannot rename the file");
                apks.add(base);
            } else {
                apks = unpack(z);
            }
        } catch (ZipException e) {
            throw new UserError(c.getString(R.string.e_zip));
        }
        bundle.delete();

        PackageInfo info = c.getPackageManager().getPackageArchiveInfo(apks.get(0).getPath(), 0);
        if (info == null) throw new UserError(c.getString(R.string.e_zip));
        if (!Instagram.PACKAGE.equals(info.packageName)) throw new UserError(c.getString(R.string.e_package));
        if (!Instagram.VERSIONS.contains(info.versionName)) {
            throw new UserError(c.getString(R.string.e_version, info.versionName, Instagram.VERSIONS.get(0)));
        }
        if (!hasArm64(apks)) throw new UserError(c.getString(R.string.e_abi));
        if (!SplitTypes.complete(apks)) throw new UserError(c.getString(R.string.e_splits));
        verify(apks);
        return apks;
    }

    /** Unpacks a bundle; the main APK comes first. */
    private List<File> unpack(ZipFile z) throws Exception {
        List<ZipEntry> entries = new ArrayList<>();
        ZipEntry base = null;
        long total = 0;
        for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
            ZipEntry e = en.nextElement();
            String name = BundleFiles.fileName(e.getName());
            if (!name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk") || BundleFiles.isOtherAbi(name)) continue;
            entries.add(e);
            total += e.getSize();
            if (BundleFiles.isBase(name)) base = e;
        }
        if (entries.isEmpty()) throw new UserError(c.getString(R.string.e_zip));
        if (base == null) {
            base = entries.get(0);
            for (ZipEntry e : entries) if (e.getSize() > base.getSize()) base = e;
        }
        requireSpace(total);
        List<File> out = new ArrayList<>();
        long done = 0;
        for (ZipEntry e : entries) {
            // Only the file name is used, so paths in the zip cannot escape the folder.
            File f = new File(input, e == base ? "base.apk" : BundleFiles.splitName(BundleFiles.fileName(e.getName())));
            try (InputStream in = z.getInputStream(e)) {
                done = copy(in, f, done, total);
            }
            out.add(e == base ? 0 : out.size(), f);
        }
        return out;
    }

    private static boolean hasArm64(List<File> apks) throws IOException {
        for (File f : apks) {
            try (ZipFile z = new ZipFile(f)) {
                for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                    if (en.nextElement().getName().startsWith("lib/arm64-v8a/")) return true;
                }
            }
        }
        return false;
    }

    /** Every file must be intact and signed by Meta, so a tampered download is never installed. */
    private void verify(List<File> apks) throws Exception {
        progress(Step.VERIFY, -1);
        for (File f : apks) {
            ApkVerifier.Result r;
            try {
                r = new ApkVerifier.Builder(f).setMinCheckedPlatformVersion(28).build().verify();
            } catch (com.android.apksig.apk.ApkFormatException e) {
                throw new UserError(c.getString(R.string.e_zip));
            }
            boolean ok = r.isVerified() && !r.getSignerCertificates().isEmpty();
            for (X509Certificate cert : r.getSignerCertificates()) ok &= Instagram.isMeta(cert.getEncoded());
            if (!ok) {
                Log.w(TAG, "bad signature: " + f.getName() + " " + r.getErrors());
                throw new UserError(c.getString(R.string.e_signature));
            }
        }
    }

    // ---- patching and installing

    private File iconSplit(File base) throws IOException {
        PackageInfo info = c.getPackageManager().getPackageArchiveInfo(base.getPath(), 0);
        if (info == null) throw new IOException("Cannot read " + base.getName());
        input.mkdirs();
        File out = new File(input, IconSplit.FILE);
        try (InputStream module = c.getAssets().open(Instagram.MODULE)) {
            IconSplit.write(module, info.versionCode, out);
        }
        return out;
    }

    /** The same files under the package name of the copy. */
    private List<File> renamed(List<File> apks) throws IOException {
        progress(Step.PATCH, -1);
        File base = apks.get(0), icons = apks.get(apks.size() - 1);
        int standard = CopyManifest.icon(CopyApk.manifest(base), null);
        int ours = CopyManifest.icon(CopyApk.manifest(icons), IconSplit.FIRST);
        File dir = new File(input, "copy");
        dir.mkdirs();
        List<File> out = new ArrayList<>();
        for (File f : apks) {
            // The copy looks like Naurgram from the start, and Instagram's icon takes the free place.
            int from = f == base ? standard : f == icons ? ours : 0;
            byte[] manifest = CopyManifest.rename(CopyApk.manifest(f), from, f == base ? ours : standard);
            File to = new File(dir, f.getName());
            CopyApk.write(f, manifest, to);
            // Files of installed apps stay, our own temporary ones are not needed any more.
            if (input.equals(f.getParentFile())) f.delete();
            out.add(to);
        }
        return out;
    }

    private void runPatcher(List<File> apks, File ready) throws Exception {
        progress(Step.PATCH, -1);
        delete(work);
        File out = new File(work, "out");
        out.mkdirs();
        File module = asset(Instagram.MODULE);
        // The same public key LSPatch uses by default, in a format Android can read.
        File key = asset("signing.bks");
        PatchSpec spec = PatchSpec.builder()
                .apks(apks)
                .outputDir(out)
                .module(module)
                .sigBypassLevel(2)
                .forceOverwrite(true)
                .keystore(KeystoreSpec.of(key, "123456", "key0", "123456"))
                .build();
        new ApkPatcher(new Logger() {
            @Override
            public void d(String s) {
            }

            @Override
            public void i(String s) {
                Log.i(TAG, s);
            }

            @Override
            public void e(String s) {
                Log.e(TAG, s);
            }
        }, spec).patch();
        File[] done = out.listFiles();
        if (done == null || done.length != apks.size()) throw new IOException("LSPatch did not write all files");
        // Never ask to remove the old app unless Android can read the new one.
        for (File f : done) {
            if (f.getName().startsWith("split_")) continue;
            if (c.getPackageManager().getPackageArchiveInfo(f.getPath(), 0) == null) {
                throw new IOException("Android cannot read the patched APK");
            }
        }
        if (!out.renameTo(ready)) throw new IOException("Cannot save the result");
    }

    private File asset(String name) throws IOException {
        File f = new File(work, name);
        try (InputStream in = c.getAssets().open(name)) {
            copy(in, f, 0, -1);
        }
        return f;
    }

    private void commit(boolean copy) throws Exception {
        File ready = ready(copy);
        committedAt = 0;
        sessionId = -1;
        File[] apks = ready.listFiles();
        if (apks == null) throw new IOException("Nothing to install");
        PackageInstaller installer = c.getPackageManager().getPackageInstaller();
        for (PackageInstaller.SessionInfo old : installer.getMySessions()) {
            try {
                installer.abandonSession(old.getSessionId());
            } catch (RuntimeException ignored) {
            }
        }
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(copy ? Instagram.COPY_PACKAGE : Instagram.PACKAGE);
        long total = size(ready);
        params.setSize(total);
        int id = installer.createSession(params);
        sessionId = id;
        try (PackageInstaller.Session session = installer.openSession(id)) {
            long done = 0;
            for (File f : apks) {
                try (InputStream in = new FileInputStream(f);
                     OutputStream out = session.openWrite(f.getName(), 0, f.length())) {
                    done = pump(in, out, done, total);
                    session.fsync(out);
                }
            }
            committedAt = SystemClock.elapsedRealtime();
            progress(Step.INSTALL, -1);
            ui.postDelayed(this::changed, DIALOG_DELAY + 100);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            session.commit(PendingIntent.getBroadcast(c, id,
                    new Intent(c, InstallReceiver.class), flags).getIntentSender());
        } catch (Exception e) {
            installer.abandonSession(id);
            throw e;
        }
    }

    // ---- helpers

    private interface Task {
        void run() throws Exception;
    }

    private void start(Step first, Task task) {
        step = first;
        percent = -1;
        error = null;
        changed();
        new Thread(() -> {
            String failure = null;
            try {
                task.run();
            } catch (UserError e) {
                failure = e.getMessage();
            } catch (Throwable e) {
                Log.e(TAG, "failed", e);
                failure = c.getString(R.string.e_generic, e.toString());
            }
            String result = failure;
            ui.post(() -> {
                // A committed install stays "running" until InstallReceiver reports the result.
                if (first == Step.INSTALL && result == null) return;
                step = null;
                error = result;
                changed();
            });
        }, "job").start();
    }

    private void progress(Step s, int p) {
        ui.post(() -> {
            if (step == null || step == s && percent == p) return;
            step = s;
            percent = p;
            changed();
        });
    }

    private void changed() {
        if (listener != null) listener.onJobChanged();
    }

    /** At the peak there are two copies on disk besides the installed app. */
    private void requireSpace(long size) throws UserError {
        long missing = size * 21 / 10 + (200L << 20) - c.getFilesDir().getUsableSpace();
        if (missing > 0) throw new UserError(c.getString(R.string.e_space, Formatter.formatFileSize(c, missing)));
    }

    private long copy(InputStream in, File to, long done, long total) throws IOException {
        try (OutputStream out = new FileOutputStream(to)) {
            return pump(in, out, done, total);
        }
    }

    private long pump(InputStream in, OutputStream out, long done, long total) throws IOException {
        Step s = step;
        byte[] buf = new byte[1 << 18];
        for (int n; (n = in.read(buf)) > 0; ) {
            out.write(buf, 0, n);
            done += n;
            if (total > 0) progress(s, (int) Math.min(100, done * 100 / total));
        }
        return done;
    }

    private static long size(List<File> files) {
        long s = 0;
        for (File f : files) s += f.length();
        return s;
    }

    private static long size(File dir) {
        long s = 0;
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) s += f.length();
        return s;
    }

    private static void delete(File f) {
        File[] files = f.listFiles();
        if (files != null) for (File x : files) delete(x);
        f.delete();
    }
}
