package ru.lexa.igmod;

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
 */
final class CrashFix {

    private CrashFix() {
    }

    static boolean install(ClassLoader loader) {
        try {
            XposedHelpers.findAndHookMethod("com.instagram.mainactivity.InstagramMainActivity", loader, "A2b",
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (XposedHelpers.getObjectField(param.thisObject, "A08") == null) {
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
