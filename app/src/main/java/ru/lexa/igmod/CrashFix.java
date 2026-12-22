package ru.lexa.igmod;

import android.os.Looper;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Падения самого Instagram, которые мы обходим.
 *
 * Выход из аккаунта: InstagramMainActivity при запуске видит, что сессии нет, и
 * открывает экран входа. Главная активность при этом уходит на паузу, а её
 * onPause (A20 -> A2b) зовёт A2Z(), который требует контроллер вкладок A08 --
 * его без сессии ещё нет, и приложение падает «Required value was null».
 * Если A08 нет, ставить на паузу нечего -- пропускаем A2b.
 *
 * Зависание на заставке (460). Главный поток создаёт логгер QPL (ленивое поле
 * X.03kv.A00) и под его замком ждёт QPLInitializer, а тот по цепочке
 * зависимостей ждёт FeedRequestInitializer. FeedRequestInitializer в фоне
 * пишет в X.03kv отметку «запрос ленты» и встаёт на тот же замок -- приложение
 * не открывается вовсе. Пока логгер не создан (X.01yf.A0B == null), отметки из
 * фоновых потоков пропускаем: это только статистика запуска.
 */
final class CrashFix {

    private CrashFix() {
    }

    static boolean install(ClassLoader loader) {
        boolean ok = installSignedOut(loader);
        if (V.is460()) {
            ok &= installStartupDeadlock(loader);
        }
        return ok;
    }

    private static boolean installStartupDeadlock(ClassLoader loader) {
        try {
            final Class<?> logger = XposedHelpers.findClass("X.01yf", loader);
            XC_MethodHook skip = new XC_MethodHook() {
                private volatile boolean ready;

                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ready || Looper.myLooper() == Looper.getMainLooper()) {
                        return;
                    }
                    if (XposedHelpers.getStaticObjectField(logger, "A0B") != null) {
                        ready = true;
                    } else {
                        param.setResult(null);
                    }
                }
            };
            Class<?> marks = XposedHelpers.findClass("X.03kv", loader);
            for (String m : new String[]{"A00", "A01", "A02", "A03"}) {
                XposedBridge.hookAllMethods(marks, m, skip);
            }
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("crash-fix: startup deadlock hook failed", t);
            return false;
        }
    }

    private static boolean installSignedOut(ClassLoader loader) {
        try {
            XposedHelpers.findAndHookMethod("com.instagram.mainactivity.InstagramMainActivity", loader,
                    V.m("InstagramMainActivity", "A2b"),
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (XposedHelpers.getObjectField(param.thisObject,
                                    V.f("InstagramMainActivity", "A08")) == null) {
                                param.setResult(null);
                                ModuleEntry.Log.i("crash-fix: paused without tabs (signed out)");
                            }
                        }
                    });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("crash-fix: hook failed", t);
            return false;
        }
    }
}
