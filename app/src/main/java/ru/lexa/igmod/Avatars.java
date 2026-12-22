package ru.lexa.igmod;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Аватарки контактов: память, затем кэш на диске (3 дня), затем сеть. */
final class Avatars {

    private Avatars() {
    }

    interface Done {
        void loaded(Bitmap b);
    }

    private static final Map<String, Bitmap> MEM = new HashMap<>();
    private static final Map<String, List<Done>> WAITING = new HashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static Bitmap cached(String id) {
        synchronized (MEM) {
            return id == null ? null : MEM.get(id);
        }
    }

    /** Забыть аватарку (и вторую, группы): поменялась картинка. */
    static void forget(String id) {
        if (id == null || id.isEmpty()) {
            return;
        }
        synchronized (MEM) {
            MEM.remove(id);
            MEM.remove(id + "#2");
        }
        try {
            Context app = (Context) Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication").invoke(null);
            File dir = new File(app.getCacheDir(), "igmod_avatars");
            for (String k : new String[]{id, id + "#2"}) {
                new File(dir, k.replaceAll("[^0-9A-Za-z_]", "_") + ".jpg").delete();
                new File(dir, k.replaceAll("[^0-9A-Za-z_]", "_") + ".png").delete();
            }
        } catch (Throwable ignored) {
        }
    }

    /** Своя картинка (снятая с экрана): в память и на диск PNG, без срока. */
    static void store(Context c, String id, Bitmap b) {
        if (id == null || b == null) {
            return;
        }
        synchronized (MEM) {
            MEM.put(id, b);
        }
        final File dir = new File(c.getCacheDir(), "igmod_avatars");
        new Thread(() -> {
            try {
                dir.mkdirs();
                try (FileOutputStream out = new FileOutputStream(
                        new File(dir, id.replaceAll("[^0-9A-Za-z_]", "_") + ".png"))) {
                    b.compress(Bitmap.CompressFormat.PNG, 100, out);
                }
            } catch (Throwable t) {
                ModuleEntry.Log.e("avatar: store failed", t);
            }
        }, "igmod-avatar-store").start();
    }

    static void load(Context c, final String id, final String url, Done done) {
        if (id == null || id.isEmpty()) {
            return;
        }
        synchronized (MEM) {
            Bitmap b = MEM.get(id);
            if (b != null) {
                done.loaded(b);
                return;
            }
            List<Done> w = WAITING.get(id);
            if (w != null) {
                w.add(done);
                return;
            }
            w = new ArrayList<>();
            w.add(done);
            WAITING.put(id, w);
        }
        final File dir = new File(c.getCacheDir(), "igmod_avatars");
        new Thread(() -> {
            Bitmap b = null;
            File f = new File(dir, id.replaceAll("[^0-9A-Za-z_]", "_") + ".jpg");
            try {
                File png = new File(dir, id.replaceAll("[^0-9A-Za-z_]", "_") + ".png");
                if (png.exists()) {
                    b = BitmapFactory.decodeFile(png.getPath());
                }
                if (b == null && f.exists() && System.currentTimeMillis() - f.lastModified() < 3 * 86400_000L) {
                    b = BitmapFactory.decodeFile(f.getPath());
                }
                if (b == null && url != null && url.startsWith("http")) {
                    HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
                    con.setConnectTimeout(8000);
                    con.setReadTimeout(8000);
                    try (InputStream in = con.getInputStream()) {
                        b = BitmapFactory.decodeStream(in);
                    }
                    if (b != null) {
                        dir.mkdirs();
                        try (FileOutputStream out = new FileOutputStream(f)) {
                            b.compress(Bitmap.CompressFormat.JPEG, 90, out);
                        }
                    }
                }
            } catch (Throwable t) {
                ModuleEntry.Log.e("avatar: load failed", t);
            }
            final Bitmap res = b;
            final List<Done> w;
            synchronized (MEM) {
                if (res != null) {
                    MEM.put(id, res);
                }
                w = WAITING.remove(id);
            }
            if (res != null && w != null) {
                MAIN.post(() -> {
                    for (Done d : w) {
                        d.loaded(res);
                    }
                });
            }
        }, "igmod-avatar").start();
    }
}
