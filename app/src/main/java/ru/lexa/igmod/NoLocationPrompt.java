package ru.lexa.igmod;

import android.os.Handler;
import android.os.Looper;
import android.view.View;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Экран «Настройка на новом устройстве -- разрешите доступ к местоположению»
 * при каждом запуске, пока геолокация не дана.
 *
 * Instagram 453.0.0.55.79: это LocationServicesFragment (X.0cQ2), шаг онбординга.
 * В onCreateView он берёт ведущего потока (C0rNc, поле A00); после отказа в
 * системном диалоге сам зовёт A00.Ew4(1) -- «следующий шаг». Мы делаем то же
 * сразу, не показывая экран и не спрашивая разрешение.
 */
final class NoLocationPrompt {

    private NoLocationPrompt() {
    }

    static boolean install(ClassLoader loader) {
        try {
            XposedBridge.hookAllMethods(XposedHelpers.findClass(V.c("X.0cQ2"), loader), "onCreateView",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!ModSettings.on(ModSettings.NO_LOCATION_PROMPT) || param.getThrowable() != null) {
                                return;
                            }
                            final Object fragment = param.thisObject;
                            View v = (View) param.getResult();
                            if (v != null) {
                                v.setVisibility(View.INVISIBLE);
                            }
                            new Handler(Looper.getMainLooper()).post(() -> skip(fragment));
                        }
                    });
            installNdx(loader);
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("no-location-prompt: hook failed", t);
            return false;
        }
    }

    /**
     * Чаще экран приходит с сервера: Bloks-экран NDX («new device experience»,
     * appId com.bloks.www.bloks.ig.ndx.ls.entry.screen -- ls = location services),
     * его рисует IgBloksScreenFragment (X.0P90), appId -- в поле A0H (ставится в
     * onCreate). Такой экран не показываем и сразу закрываем.
     */
    private static final String NDX = "com.bloks.www.bloks.ig.ndx.";

    private static void installNdx(ClassLoader loader) {
        try {
            XposedBridge.hookAllMethods(XposedHelpers.findClass(V.c("X.0P90"), loader), "onCreateView",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!ModSettings.on(ModSettings.NO_LOCATION_PROMPT) || param.getThrowable() != null) {
                                return;
                            }
                            Object appId = XposedHelpers.getObjectField(param.thisObject, "A0H");
                            if (!(appId instanceof String) || !((String) appId).startsWith(NDX)) {
                                return;
                            }
                            View v = (View) param.getResult();
                            if (v != null) {
                                v.setVisibility(View.INVISIBLE);
                            }
                            final Object fragment = param.thisObject;
                            ModuleEntry.Log.i("no-location-prompt: ndx screen " + appId);
                            new Handler(Looper.getMainLooper()).post(() -> close(fragment));
                        }
                    });
        } catch (Throwable t) {
            ModuleEntry.Log.e("no-location-prompt: ndx hook failed", t);
        }
    }

    /** Убрать фрагмент: со стека, а если он один в своей активности -- закрыть её. */
    private static void close(Object fragment) {
        try {
            android.app.Activity a = (android.app.Activity) XposedHelpers.callMethod(fragment, "requireActivity");
            String cls = a.getClass().getName();
            if (!cls.contains("MainTabActivity") && !cls.contains("InstagramMainActivity")) {
                a.finish();
                ModuleEntry.Log.i("no-location-prompt: ndx closed (" + cls + ")");
                return;
            }
            a.onBackPressed();
            ModuleEntry.Log.i("no-location-prompt: ndx closed with back");
        } catch (Throwable t) {
            ModuleEntry.Log.e("no-location-prompt: ndx close failed", t);
        }
    }

    private static void skip(Object fragment) {
        try {
            Object flow = XposedHelpers.getObjectField(fragment, "A00");
            if (flow != null) {
                XposedHelpers.callMethod(flow, V.m("X.0rNc", "Ew4"), 1);
                ModuleEntry.Log.i("no-location-prompt: skipped");
                return;
            }
        } catch (Throwable t) {
            ModuleEntry.Log.e("no-location-prompt: Ew4 failed", t);
        }
        try {
            Object activity = XposedHelpers.callMethod(fragment, "requireActivity");
            XposedHelpers.callMethod(activity, "onBackPressed");
            ModuleEntry.Log.i("no-location-prompt: closed with back");
        } catch (Throwable t) {
            ModuleEntry.Log.e("no-location-prompt: back failed", t);
        }
    }
}
