package ru.lexa.igmod;

import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Paint;
import android.util.TypedValue;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Оформление на выбор: как в Instagram, чёрное AMOLED или фирменное Naurgram
 * (фиолетовое, как у установщика). AMOLED меняет только тёмный режим, у Naurgram
 * в светлом режиме фиолетовыми становятся кнопки и ссылки.
 *
 * Меняем значения цветов, а не ресурсы: Instagram берёт фон то через
 * Resources.getColor, то через атрибуты темы (TypedArray.getColor), то из XML
 * (ResourcesImpl.loadDrawable по TypedValue). Подменяем во всех трёх местах и в
 * цветах строки состояния.
 */
final class Theme {

    private Theme() {
    }

    static final String INSTAGRAM = "instagram";
    static final String AMOLED = "amoled";
    static final String NAURGRAM = "naurgram";

    /** Выбранное при запуске: часть цветов уже разобрана, поэтому смена -- после перезапуска. */
    private static volatile String current = AMOLED;

    /**
     * Первые цвета Instagram разбирает до Application.attach, когда SharedPreferences
     * ещё недоступны, поэтому выбор читаем прямо из файла настроек.
     */
    private static String saved(String dataDir) {
        java.io.File f = new java.io.File(dataDir, "shared_prefs/" + ModSettings.FILE + ".xml");
        if (!f.exists()) {
            return AMOLED;
        }
        try {
            String xml = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            for (String t : new String[]{INSTAGRAM, AMOLED, NAURGRAM}) {
                if (xml.contains("name=\"theme\">" + t + "<")) {
                    return t;
                }
            }
            // До 0.4 был только переключатель AMOLED.
            return xml.contains("name=\"amoled\" value=\"false\"") ? INSTAGRAM : AMOLED;
        } catch (java.io.IOException e) {
            ModuleEntry.Log.e("theme: settings unreadable", e);
            return AMOLED;
        }
    }

    static int map(int c, boolean night) {
        if (c >>> 24 != 0xFF) {
            return c;
        }
        switch (current) {
            case AMOLED:
                return night ? amoled(c) : c;
            case NAURGRAM:
                int a = accent(c, night);
                return a == c && night ? violet(c) : a;
            default:
                return c;
        }
    }

    private static int amoled(int c) {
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

    /** Тёмные серые Instagram -> тёмно-фиолетовые той же яркости. */
    private static int violet(int c) {
        switch (c) {
            case 0xFF0C1014: // основной фон
                return 0xFF100D16;
            case 0xFF191C1F: // поднятый фон, листы
            case 0xFF1A1A1A:
            case 0xFF1C1D22:
            case 0xFF1C1F24: // окна мода
            case 0xFF1D2023:
                return 0xFF1C1826;
            case 0xFF212328:
                return 0xFF231E30;
            case 0xFF25292E: // поля ввода, поиск
            case 0xFF25292F:
            case 0xFF2A2E35:
                return 0xFF292338;
            case 0xFF2B3036: // кнопки на фоне
            case 0xFF32353E:
                return 0xFF332B45;
            case 0xFF363C44:
                return 0xFF3E3554;
            default:
                return c;
        }
    }

    /** Синие кнопки и ссылки -> фиолетовые. */
    private static int accent(int c, boolean night) {
        switch (c) {
            case 0xFF4A5DF9: // главные кнопки
            case 0xFF5465FE:
            case 0xFF4D64FF:
            case 0xFF576AFF:
                return night ? 0xFF8B4DE8 : 0xFF6D28C9;
            case 0xFF4150F7: // нажатые
            case 0xFF3143E3:
            case 0xFF3B52E7:
            case 0xFF2536D0:
                return night ? 0xFF7638D4 : 0xFF5B1FAD;
            case 0xFF5C77FF: // ссылки в тёмном режиме
            case 0xFF708DFF:
            case 0xFF7595FF:
                return 0xFFAE7BFA;
            case 0xFF85A1FF:
            case 0xFFA3BCFF:
            case 0xFFA1BBFF:
                return 0xFFC79BFF;
            default:
                return c;
        }
    }

    private static boolean night(Resources res) {
        return res != null && (res.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private static int map(int c, Resources res) {
        // Ночной режим спрашиваем, только если цвет вообще подменяется.
        int dark = map(c, true);
        int light = map(c, false);
        return dark == light ? dark : night(res) ? dark : light;
    }

    /** Тот же набор состояний с подменёнными цветами; если менять нечего -- тот же объект. */
    private static ColorStateList map(ColorStateList l, Resources res) {
        if (l == null) {
            return null;
        }
        if (!l.isStateful()) {
            int c = l.getDefaultColor();
            int m = res == null ? mapCached(c) : map(c, res);
            return m == c ? l : ColorStateList.valueOf(m);
        }
        int[] old = (int[]) XposedHelpers.getObjectField(l, "mColors");
        int[] colors = old.clone();
        for (int i = 0; i < colors.length; i++) {
            colors[i] = res == null ? mapCached(colors[i]) : map(colors[i], res);
        }
        return java.util.Arrays.equals(old, colors) ? l
                : new ColorStateList((int[][]) XposedHelpers.getObjectField(l, "mStateSpecs"), colors);
    }

    /** То же для горячих мест (Paint.setColor): режим узнаём не чаще раза в секунду. */
    private static volatile boolean cachedNight;
    private static volatile long cachedAt;

    private static int mapCached(int c) {
        int dark = map(c, true);
        int light = map(c, false);
        if (dark == light) {
            return dark;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (now - cachedAt > 1000) {
            // Тёмная тема Instagram своя, системная может быть светлой -- смотрим на приложение.
            cachedNight = night(res(null));
            cachedAt = now;
        }
        return cachedNight ? dark : light;
    }

    static boolean install(String dataDir) {
        try {
            current = saved(dataDir);
            ModuleEntry.Log.i("theme: " + current);
            XC_MethodHook intResult = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object r = param.getResult();
                    if (r instanceof Integer) {
                        int c = (Integer) r;
                        int m = map(c, res(param.thisObject));
                        if (m != c) {
                            param.setResult(m);
                        }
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
                            ColorStateList m = map(l, (Resources) param.thisObject);
                            if (m != l) {
                                param.setResult(m);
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
                                            && v.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                                        v.data = map(v.data, res(param.args[0]));
                                    }
                                }
                            }
                        }
                    });
            XC_MethodHook barColor = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    android.view.Window w = (android.view.Window) param.thisObject;
                    param.args[0] = map((Integer) param.args[0], w.getContext().getResources());
                }
            };
            // Экраны на Compose (профиль и др.) берут цвета из констант и красят кистью.
            XC_MethodHook firstIntArg = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int c = (Integer) param.args[0];
                    int m = mapCached(c);
                    if (m != c) {
                        param.args[0] = m;
                    }
                }
            };
            XposedHelpers.findAndHookMethod(Paint.class, "setColor", int.class, firstIntArg);
            for (java.lang.reflect.Method m : android.graphics.Canvas.class.getDeclaredMethods()) {
                if (m.getName().equals("drawColor") && m.getParameterTypes().length > 0
                        && m.getParameterTypes()[0] == int.class) {
                    XposedBridge.hookMethod(m, firstIntArg);
                }
            }
            XposedHelpers.findAndHookMethod(android.graphics.drawable.ColorDrawable.class, "setColor", int.class,
                    firstIntArg);
            XposedHelpers.findAndHookConstructor(android.graphics.drawable.ColorDrawable.class, int.class, firstIntArg);
            // Фигуры и фоны рисует сама система: её вызовы Paint.setColor встроены в код и мимо
            // перехвата выше, поэтому меняем цвет, когда его задают.
            XposedHelpers.findAndHookMethod(android.graphics.drawable.GradientDrawable.class, "setColor", int.class,
                    firstIntArg);
            XposedHelpers.findAndHookMethod(android.view.View.class, "setBackgroundColor", int.class, firstIntArg);
            // Перекраска фильтром и цвет в виде long (sRGB: ARGB в старших 32 битах) -- так рисует директ.
            XposedHelpers.findAndHookConstructor(android.graphics.PorterDuffColorFilter.class, int.class,
                    android.graphics.PorterDuff.Mode.class, firstIntArg);
            XposedHelpers.findAndHookMethod(android.graphics.drawable.Drawable.class, "setTint", int.class, firstIntArg);
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                XposedHelpers.findAndHookConstructor(android.graphics.BlendModeColorFilter.class, int.class,
                        android.graphics.BlendMode.class, firstIntArg);
                XposedHelpers.findAndHookMethod(Paint.class, "setColor", long.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        long l = (Long) param.args[0];
                        int c = (int) (l >>> 32);
                        if ((l & 0xFFFFFFFFL) == 0 && mapCached(c) != c) {
                            param.args[0] = ((long) mapCached(c)) << 32;
                        }
                    }
                });
            }
            XposedHelpers.findAndHookMethod(android.graphics.drawable.GradientDrawable.class, "setColor",
                    ColorStateList.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.args[0] = map((ColorStateList) param.args[0], null);
                        }
                    });
            XposedHelpers.findAndHookMethod(android.content.res.TypedArray.class, "getColorStateList", int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            ColorStateList l = (ColorStateList) param.getResult();
                            ColorStateList m = map(l, res(param.thisObject));
                            if (m != l) {
                                param.setResult(m);
                            }
                        }
                    });
            Class<?> phoneWindow = XposedHelpers.findClass("com.android.internal.policy.PhoneWindow", null);
            XposedHelpers.findAndHookMethod(phoneWindow, "setStatusBarColor", int.class, barColor);
            XposedHelpers.findAndHookMethod(phoneWindow, "setNavigationBarColor", int.class, barColor);
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("theme: hook failed", t);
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
