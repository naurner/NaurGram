package ru.lexa.igmod;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;

import java.io.File;
import java.util.Locale;

/**
 * Память. Две вещи в Instagram 453 растут без конца:
 *
 *   files/mobileconfig/*.data -- Instagram каждые ~20 минут пишет новую копию
 *   своих настроек (N.mctable + N.meta, ~0,9 МБ) и запоминает номер в latest.idx,
 *   а старые в клоне не удаляет: за 12 дней набралось ~1080 копий, 1,5 ГБ.
 *   Читает он только latest.idx, поэтому оставляем последнюю и предпоследнюю.
 *
 *   app_analytics/fflogger/FFLogger.sql -- очередь аналитики. Пока мод рвал
 *   отправку, Instagram считал её неудачной и копил события (710 МБ). Теперь
 *   AnalyticsSink отвечает «принято», а старую очередь удаляем при запуске,
 *   пока Instagram её не открыл.
 */
final class Storage {

    private Storage() {
    }

    private static final long ANALYTICS_LIMIT = 30L << 20;
    private static final long PERIOD_MS = 3 * 60 * 60 * 1000L;
    private static final String PURGE_NEXT = "purge_next_start";

    private static Handler worker;

    /** Application.attach, главный процесс: Instagram ещё ничего не открыл. */
    static void onStart(final Context ctx) {
        try {
            File data = dataDir(ctx);
            boolean forced = prefs(ctx).getBoolean(PURGE_NEXT, false);
            long freed = cleanMobileConfig(data);
            File ff = new File(data, "app_analytics/fflogger/FFLogger.sql");
            if (forced || ff.length() > ANALYTICS_LIMIT) {
                freed += purgeAnalytics(data);
            }
            if (forced) {
                freed += deleteTree(new File(data, "cache"), "lspatch");
                prefs(ctx).edit().putBoolean(PURGE_NEXT, false).apply();
            }
            ModuleEntry.Log.i("storage: freed " + human(freed) + " at start");
        } catch (Throwable t) {
            ModuleEntry.Log.e("storage: start cleanup failed", t);
        }
        // Процесс живёт неделями -- чистим копии настроек и по ходу дела.
        HandlerThread th = new HandlerThread("naur-storage");
        th.start();
        worker = new Handler(th.getLooper());
        final File data = dataDir(ctx);
        worker.postDelayed(new Runnable() {
            @Override
            public void run() {
                long f = cleanMobileConfig(data);
                if (f > 0) {
                    ModuleEntry.Log.i("storage: freed " + human(f) + " of old configs");
                }
                worker.postDelayed(this, PERIOD_MS);
            }
        }, PERIOD_MS);
    }

    /** Удалить N.mctable / N.meta, кроме последней копии и предыдущей. */
    static long cleanMobileConfig(File data) {
        long freed = 0;
        File[] dirs = new File(data, "files/mobileconfig").listFiles();
        if (dirs == null) {
            return 0;
        }
        for (File dir : dirs) {
            if (!dir.isDirectory() || !dir.getName().endsWith(".data")) {
                continue;
            }
            long latest = latestIndex(dir);
            if (latest < 0) {
                continue; // не поняли, что текущее -- ничего не трогаем
            }
            File[] files = dir.listFiles();
            if (files == null) {
                continue;
            }
            for (File f : files) {
                long n = tableIndex(f.getName());
                if (n >= 0 && n < latest - 1) {
                    long len = f.length();
                    if (f.delete()) {
                        freed += len;
                    }
                }
            }
        }
        return freed;
    }

    /** Сколько занимают лишние копии настроек. */
    static long oldConfigSize(File data) {
        long size = 0;
        File[] dirs = new File(data, "files/mobileconfig").listFiles();
        if (dirs == null) {
            return 0;
        }
        for (File dir : dirs) {
            long latest = dir.isDirectory() ? latestIndex(dir) : -1;
            File[] files = latest < 0 ? null : dir.listFiles();
            if (files == null) {
                continue;
            }
            for (File f : files) {
                long n = tableIndex(f.getName());
                if (n >= 0 && n < latest - 1) {
                    size += f.length();
                }
            }
        }
        return size;
    }

    private static long latestIndex(File dir) {
        try {
            byte[] b = java.nio.file.Files.readAllBytes(new File(dir, "latest.idx").toPath());
            return Long.parseLong(new String(b, "US-ASCII").trim());
        } catch (Throwable t) {
            return -1;
        }
    }

    /** "123.mctable" / "123.meta" -> 123, остальное -> -1. */
    private static long tableIndex(String name) {
        int dot = name.indexOf('.');
        if (dot <= 0) {
            return -1;
        }
        String ext = name.substring(dot);
        if (!ext.equals(".mctable") && !ext.equals(".meta")) {
            return -1;
        }
        try {
            return Long.parseLong(name.substring(0, dot));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static long purgeAnalytics(File data) {
        long freed = 0;
        for (String s : new String[]{"", "-wal", "-shm", "-journal"}) {
            File f = new File(data, "app_analytics/fflogger/FFLogger.sql" + s);
            long len = f.length();
            if (f.exists() && f.delete()) {
                freed += len;
            }
        }
        if (freed > 0) {
            ModuleEntry.Log.i("storage: dropped analytics queue " + human(freed));
        }
        return freed;
    }

    /** Удалить содержимое папки, кроме вложенной папки keep. */
    private static long deleteTree(File dir, String keep) {
        long freed = 0;
        File[] files = dir.listFiles();
        if (files == null) {
            return 0;
        }
        for (File f : files) {
            if (f.getName().equals(keep)) {
                continue;
            }
            if (f.isDirectory()) {
                freed += deleteTree(f, null);
            }
            long len = f.isFile() ? f.length() : 0;
            if (f.delete()) {
                freed += len;
            }
        }
        return freed;
    }

    static long size(File f) {
        if (f.isFile()) {
            return f.length();
        }
        long s = 0;
        File[] files = f.listFiles();
        if (files != null) {
            for (File c : files) {
                s += size(c);
            }
        }
        return s;
    }

    static File dataDir(Context ctx) {
        return new File(ctx.getApplicationInfo().dataDir);
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("igmod_settings", Context.MODE_PRIVATE);
    }

    static String human(long bytes) {
        if (bytes < (1 << 20)) {
            return Math.max(0, bytes >> 10) + L.t(" КБ");
        }
        if (bytes < (1L << 30)) {
            return (bytes >> 20) + L.t(" МБ");
        }
        String gb = String.format(Locale.US, "%.1f", bytes / (double) (1L << 30));
        return (L.ru() ? gb.replace('.', ',') : gb) + L.t(" ГБ");
    }

    // ---------- пункт «Память» в настройках ----------

    static String summary(Context ctx) {
        return L.t("Naurgram занимает ") + human(size(dataDir(ctx)));
    }

    static void show(final Context ctx) {
        final File data = dataDir(ctx);
        final long total = size(data);
        final long configs = oldConfigSize(data);
        final long analytics = size(new File(data, "app_analytics"));
        final long cache = size(new File(data, "cache")) - size(new File(data, "cache/lspatch"));
        StringBuilder sb = new StringBuilder();
        sb.append(L.t("Всего: ")).append(human(total)).append('\n');
        sb.append(L.t("Старые копии настроек Instagram: ")).append(human(configs)).append('\n');
        sb.append(L.t("Очередь аналитики: ")).append(human(analytics)).append('\n');
        sb.append(L.t("Кеш (картинки, видео): ")).append(human(cache));
        Ui.Sheet sh = new Ui.Sheet(ctx).title(L.t("Память"), L.t("Что занимает место"));
        sh.view(Ui.text(ctx, sb, Ui.primary(ctx), 15, false));
        sh.item("instagram_delete_pano_outline_24", L.t("Удалить старые копии настроек"),
                L.t("Сейчас, без перезапуска"), false, () -> {
                    long f = cleanMobileConfig(data);
                    Ui.message(ctx, L.t("Память"), L.t("Освобождено ") + human(f));
                });
        sh.item("instagram_refresh_pano_outline_24", L.t("Очистить всё и перезапустить"),
                L.t("Ещё аналитика и кеш -- освободится ~") + human(configs + analytics + cache), true, () -> {
                    cleanMobileConfig(data);
                    prefs(ctx).edit().putBoolean(PURGE_NEXT, true).commit();
                    restart(ctx);
                });
        sh.show();
    }

    static void restart(Context ctx) {
        try {
            android.content.Intent i = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
            if (i != null) {
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
                android.app.PendingIntent pi = android.app.PendingIntent.getActivity(ctx, 7301, i,
                        android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_CANCEL_CURRENT);
                android.app.AlarmManager am = (android.app.AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
                am.set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 600, pi);
            }
        } catch (Throwable t) {
            ModuleEntry.Log.e("storage: restart intent failed", t);
        }
        android.os.Process.killProcess(android.os.Process.myPid());
    }
}
