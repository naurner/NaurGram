package ru.lexa.igmod;

import java.lang.reflect.Method;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Сторис не перелистываются сами: досмотренная сторис (фото, видео, с музыкой)
 * стоит, пока не нажмёшь.
 *
 * Время показа фото считает X.0KTj (453), каждый кадр -- X.0ChZ.doFrame: прибавляет
 * прогресс A01 (скорость A00, длительность A02, прошлый кадр A03), сообщает его
 * слушателю A0B.G3W(item A06, f), а на 1.0 зовёт A0B.G3M(item) -- переход дальше.
 * Не даём дойти до 1.0: останавливаемся на 0.999 и больше кадров не просим.
 * Тот же таймер у окна исчезающих фото в директе -- его не трогаем (см. ViewOnceSaver).
 */
final class StoryControl {

    private StoryControl() {
    }

    private static final String FRAME_CALLBACK = V.c("X.0ChZ");
    private static final String DIRECT_VIEWER =
            "instagram.features.direct.visual.internal.DirectVisualMessageViewerController";
    private static final float STOP_AT = 0.999f;

    static boolean install(ClassLoader loader) {
        try {
            final Class<?> direct = XposedHelpers.findClass(DIRECT_VIEWER, loader);
            timer = XposedHelpers.findClass(TIMER, loader);
            XposedHelpers.findAndHookMethod(XposedHelpers.findClass(FRAME_CALLBACK, loader), "doFrame", long.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                            if (!ModSettings.on(ModSettings.STORY_NO_ADVANCE)) {
                                return;
                            }
                            Object t = XposedHelpers.getObjectField(param.thisObject, "A00");
                            Object listener = f("A0B").get(t);
                            if (!f("A09").getBoolean(t) || direct.isInstance(listener)) {
                                return;
                            }
                            long now = System.currentTimeMillis();
                            float duration = f("A02").getFloat(t);
                            float progress = f("A01").getFloat(t);
                            float next = duration > 0
                                    ? progress + (now - f("A03").getLong(t)) * f("A00").getFloat(t) / duration
                                    : 1f;
                            if (next < STOP_AT) {
                                return;
                            }
                            f("A01").setFloat(t, STOP_AT);
                            f("A03").setLong(t, now);
                            Object item = f("A06").get(t);
                            if (item != null) {
                                progressMethod(listener).invoke(listener, item, STOP_AT);
                            }
                            param.setResult(null);
                        }
                    });
            installNoAutoNext(loader);
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("story: no-advance hook failed", t);
            return false;
        }
    }

    /**
     * Видео и сторис с музыкой заканчиваются не по таймеру, а по сигналу
     * проигрывателя. Переход дальше -- ReelViewerFragment.F31(boolean). Его зовут
     * и нажатие (GPZ), и автоматика: A1d (из G3M, конец таймера), X.0MhT.F5y и
     * X.052J.run. Глушим вызовы от автоматики.
     */
    private static final String VIEWER = "instagram.features.stories.fragment.ReelViewerFragment";
    private static final String[] AUTO_CALLERS = {VIEWER + "." + V.m("ReelViewerFragment", "A1d"),
            V.c("X.0MhT.F5y"), V.c("X.052J.run")};
    private static final String NEXT = V.m("ReelViewerFragment", "F31");

    private static void installNoAutoNext(ClassLoader loader) {
        XposedBridge.hookAllMethods(XposedHelpers.findClass(VIEWER, loader), NEXT, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!ModSettings.on(ModSettings.STORY_NO_ADVANCE)) {
                    return;
                }
                String caller = null;
                for (StackTraceElement e : new Throwable().getStackTrace()) {
                    String c = e.getClassName();
                    if (c.startsWith("de.robv") || c.startsWith("org.matrix") || c.startsWith("LSPatch")
                            || c.startsWith("ru.lexa") || c.startsWith("java.lang.reflect")
                            || (c.equals(VIEWER) && e.getMethodName().equals(NEXT))) {
                        continue;
                    }
                    caller = c + "." + e.getMethodName();
                    break;
                }
                boolean auto = false;
                for (String a : AUTO_CALLERS) {
                    auto |= a.equals(caller);
                }
                if (MediaDownload.DEBUG) {
                    ModuleEntry.Log.i("story: next from " + caller + (auto ? " -> blocked" : ""));
                }
                if (auto) {
                    param.setResult(null);
                }
            }
        });
    }

    /**
     * Поля таймера X.0KTj. Читаем строго из него: у сторис таймер -- подкласс
     * (X.0ChX) со своими полями A00/A01 других типов, они перекрывают родительские.
     */
    private static final String TIMER = V.c("X.0KTj");
    private static Class<?> timer;
    private static final java.util.Map<String, java.lang.reflect.Field> fields = new java.util.HashMap<>();

    private static java.lang.reflect.Field f(String name) throws NoSuchFieldException {
        java.lang.reflect.Field field = fields.get(name);
        if (field == null) {
            field = timer.getDeclaredField(V.f("X.0KTj", name));
            field.setAccessible(true);
            fields.put(name, field);
        }
        return field;
    }

    private static Method progress;

    /** Слушатель.G3W(Object, float) -- обновить полоску прогресса. */
    private static Method progressMethod(Object listener) throws NoSuchMethodException {
        if (progress == null || !progress.getDeclaringClass().isInstance(listener)) {
            progress = XposedHelpers.findMethodBestMatch(listener.getClass(),
                    V.m("ReelViewerFragment", "G3W"), Object.class, float.class);
        }
        return progress;
    }
}
