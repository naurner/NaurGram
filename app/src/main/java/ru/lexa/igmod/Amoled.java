package ru.lexa.igmod;

import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.util.TypedValue;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Чёрная тема AMOLED: в тёмной теме фон Instagram чисто чёрный вместо
 * тёмно-синего #0C1014 (igds_prism_black), поднятые листы -- почти чёрные.
 *
 * Меняем значения цветов, а не ресурсы: Instagram берёт фон то через
 * Resources.getColor, то через атрибуты темы (TypedArray.getColor), то из XML
 * (ResourcesImpl.loadDrawable по TypedValue). Подменяем во всех трёх местах и в
 * цветах строки состояния. Только в ночном режиме.
 */
final class Amoled {

    private Amoled() {
    }

    private static int map(int c) {
        switch (c) {
            case 0xFF0C1014: // igds_prism_black -- основной фон
                return 0xFF000000;
            case 0xFF191C1F: // igds_prism_gray_1500 -- поднятый фон
            case 0xFF1A1A1A:
                return 0xFF0B0B0B;
            case 0xFF212328: // igds_prism_gray_10
                return 0xFF121212;
            case 0xFF25292E: // igds_prism_gray_09 -- поля ввода, поиск
                return 0xFF1C1C1C;
            case 0xFF2B3036: // кнопки на фоне
                return 0xFF242424;
            default:
                return c;
        }
    }

    private static boolean active(Resources res) {
        return res != null
                && (res.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
                && ModSettings.on(ModSettings.AMOLED);
    }

    /** То же для горячих мест (Paint.setColor): пересчитываем не чаще раза в секунду. */
    private static volatile boolean cached;
    private static volatile long cachedAt;

    private static boolean activeCached() {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - cachedAt > 1000) {
            Object app = XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("android.app.ActivityThread", null), "currentApplication");
            // Тёмная тема Instagram своя, системная может быть светлой -- смотрим на приложение.
            cached = app != null && active(((android.content.Context) app).getResources());
            cachedAt = now;
        }
        return cached;
    }

    static boolean install() {
        try {
            XC_MethodHook intResult = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object r = param.getResult();
                    if (r instanceof Integer && active(res(param.thisObject))) {
                        param.setResult(map((Integer) r));
                    }
                }
            };
            XposedHelpers.findAndHookMethod(Resources.class, "getColor", int.class, Resources.Theme.class, intResult);
            XposedHelpers.findAndHookMethod(android.content.res.TypedArray.class, "getColor", int.class, int.class,
                    intResult);
            XposedHelpers.findAndHookMethod(Resources.class, "getColorStateList", int.class, Resources.Theme.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            ColorStateList l = (ColorStateList) param.getResult();
                            if (l != null && !l.isStateful() && active((Resources) param.thisObject)) {
                                int c = l.getDefaultColor();
                                if (map(c) != c) {
                                    param.setResult(ColorStateList.valueOf(map(c)));
                                }
                            }
                        }
                    });
            XposedBridge.hookAllMethods(XposedHelpers.findClass("android.content.res.ResourcesImpl", null),
                    "loadDrawable", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            for (Object a : param.args) {
                                if (a instanceof TypedValue) {
                                    TypedValue v = (TypedValue) a;
                                    if (v.type >= TypedValue.TYPE_FIRST_COLOR_INT
                                            && v.type <= TypedValue.TYPE_LAST_COLOR_INT
                                            && map(v.data) != v.data && active(res(param.args[0]))) {
                                        v.data = map(v.data);
                                    }
                                }
                            }
                        }
                    });
            XC_MethodHook barColor = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    android.view.Window w = (android.view.Window) param.thisObject;
                    if (active(w.getContext().getResources())) {
                        param.args[0] = map((Integer) param.args[0]);
                    }
                }
            };
            // Экраны на Compose (профиль и др.) берут цвета из констант и красят кистью.
            XC_MethodHook firstIntArg = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int c = (Integer) param.args[0];
                    if (map(c) != c && activeCached()) {
                        param.args[0] = map(c);
                    }
                }
            };
            XposedHelpers.findAndHookMethod(android.graphics.Paint.class, "setColor", int.class, firstIntArg);
            for (java.lang.reflect.Method m : android.graphics.Canvas.class.getDeclaredMethods()) {
                if (m.getName().equals("drawColor") && m.getParameterTypes().length > 0
                        && m.getParameterTypes()[0] == int.class) {
                    XposedBridge.hookMethod(m, firstIntArg);
                }
            }
            XposedHelpers.findAndHookMethod(android.graphics.drawable.ColorDrawable.class, "setColor", int.class,
                    firstIntArg);
            XposedHelpers.findAndHookConstructor(android.graphics.drawable.ColorDrawable.class, int.class, firstIntArg);
            Class<?> phoneWindow = XposedHelpers.findClass("com.android.internal.policy.PhoneWindow", null);
            XposedHelpers.findAndHookMethod(phoneWindow, "setStatusBarColor", int.class, barColor);
            XposedHelpers.findAndHookMethod(phoneWindow, "setNavigationBarColor", int.class, barColor);
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("amoled: hook failed", t);
            return false;
        }
    }

    /** Resources у объекта, на котором вызван метод (Resources, TypedArray, обёртка ResourcesImpl). */
    private static Resources res(Object o) {
        if (o instanceof Resources) {
            return (Resources) o;
        }
        if (o instanceof android.content.res.TypedArray) {
            return ((android.content.res.TypedArray) o).getResources();
        }
        Object app = XposedHelpers.callStaticMethod(
                XposedHelpers.findClass("android.app.ActivityThread", null), "currentApplication");
        return app != null ? ((android.content.Context) app).getResources() : Resources.getSystem();
    }
}
