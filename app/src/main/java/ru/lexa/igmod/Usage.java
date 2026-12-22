package ru.lexa.igmod;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Счётчик времени в приложении: сколько минут экран Instagram был на переднем
 * плане сегодня и за последние 7 дней. Считается только на телефоне
 * (SharedPreferences "igmod_usage", ключ -- дата yyyyMMdd, значение -- секунды).
 * Время идёт между onResume и onPause любой активности приложения.
 */
final class Usage {

    private Usage() {
    }

    private static long resumedAt;
    private static int resumed;

    static boolean install() {
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (resumed++ == 0) {
                        resumedAt = SystemClock.elapsedRealtime();
                    }
                }
            });
            XposedHelpers.findAndHookMethod(Activity.class, "onPause", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (resumed > 0 && --resumed == 0) {
                        add((Activity) param.thisObject, (SystemClock.elapsedRealtime() - resumedAt) / 1000);
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("usage: hook failed", t);
            return false;
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences("igmod_usage", Context.MODE_PRIVATE);
    }

    private static String key(Date d) {
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(d);
    }

    private static void add(Context ctx, long seconds) {
        if (seconds <= 0 || seconds > 24 * 3600) {
            return;
        }
        SharedPreferences p = prefs(ctx);
        String k = key(new Date());
        p.edit().putLong(k, p.getLong(k, 0) + seconds).apply();
    }

    /** Секунды за сегодня с учётом идущей сейчас сессии. */
    static long today(Context ctx) {
        long s = prefs(ctx).getLong(key(new Date()), 0);
        if (resumed > 0) {
            s += (SystemClock.elapsedRealtime() - resumedAt) / 1000;
        }
        return s;
    }

    /** Строки «пн 6 нояб. -- 1 ч 12 мин» за последние 7 дней, сегодня первым. */
    static String week(Context ctx) {
        StringBuilder sb = new StringBuilder();
        Calendar c = Calendar.getInstance();
        long total = 0;
        SimpleDateFormat day = new SimpleDateFormat("EE, d MMM", Locale.getDefault());
        for (int i = 0; i < 7; i++) {
            long s = i == 0 ? today(ctx) : prefs(ctx).getLong(key(c.getTime()), 0);
            total += s;
            sb.append(i == 0 ? L.t("Сегодня") : day.format(c.getTime())).append(" — ").append(human(s)).append('\n');
            c.add(Calendar.DAY_OF_MONTH, -1);
        }
        sb.append(L.t("\nВ среднем за день — ")).append(human(total / 7));
        return sb.toString();
    }

    static String human(long seconds) {
        long m = seconds / 60;
        return m >= 60 ? (m / 60) + L.t(" ч ") + (m % 60) + L.t(" мин") : m + L.t(" мин");
    }
}
