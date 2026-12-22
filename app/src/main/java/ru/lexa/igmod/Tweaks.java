package ru.lexa.igmod;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.query.matchers.MethodsMatcher;
import org.luckypray.dexkit.result.MethodData;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Мелкие переключатели поведения Instagram:
 *   - видео в ленте не запускаются сами;
 *   - незаметный просмотр прямых эфиров;
 *   - без отправки аналитики;
 *   - меню разработчика (как у сотрудников).
 */
final class Tweaks {

    private Tweaks() {
    }

    static boolean install(DexKitBridge bridge, ClassLoader loader) {
        boolean ok = installNoAutoplay(loader);
        ok |= installGhostLive(loader);
        ok |= installDevOptions(bridge, loader);
        return ok;
    }

    // ---------- автозапуск видео ----------

    /**
     * X.02yI.A00(UserSession) (453) -- «автозапуск выключен?»: родная настройка
     * ig_disable_video_autoplay (и ig_olympus_disable_video_autoplay). Отвечаем «да».
     */
    private static final String AUTOPLAY_SETTING = "X.02yI";

    private static boolean installNoAutoplay(ClassLoader loader) {
        try {
            if (V.is460()) {
                // Настройки «не запускать видео» в 460 больше нет, зато все проверки
                // сходятся в VideoAutoplayChecker: X.00YU.A01() -- «автозапуск разрешён?».
                XposedHelpers.findAndHookMethod("X.00YU", loader, "A01", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (ModSettings.on(ModSettings.NO_AUTOPLAY)) {
                            param.setResult(false);
                        }
                    }
                });
                return true;
            }
            Class<?> session = XposedHelpers.findClass("com.instagram.common.session.UserSession", loader);
            XposedHelpers.findAndHookMethod(XposedHelpers.findClass(AUTOPLAY_SETTING, loader), "A00", session,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (ModSettings.on(ModSettings.NO_AUTOPLAY)) {
                                param.setResult(true);
                            }
                        }
                    });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("autoplay: hook failed", t);
            return false;
        }
    }

    // ---------- прямые эфиры ----------

    /**
     * Зритель попадает в список эфира через периодический запрос
     * live/{id}/heartbeat_and_get_viewer_count/. Все запросы проходят через
     * TigonServiceLayer.startRequest(запрос, ..): в запросе ссылка лежит
     * несколькими копиями (URI и строка), подменяем все на мёртвый адрес.
     */
    private static final String TIGON = "com.instagram.api.tigon.TigonServiceLayer";
    private static final String HEARTBEAT = "/heartbeat_and_get_viewer_count/";
    private static final URI DEAD_URI = URI.create("https://127.0.0.1/404");

    private static boolean installGhostLive(ClassLoader loader) {
        try {
            int hooked = 0;
            for (Method m : XposedHelpers.findClass(TIGON, loader).getDeclaredMethods()) {
                if (!m.getName().equals("startRequest") || m.getParameterCount() != 3) {
                    continue;
                }
                final Class<?> request = m.getParameterTypes()[0];
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args[0] == null) {
                            return;
                        }
                        URI uri = uriOf(param.args[0], request);
                        if (uri == null || uri.getPath() == null) {
                            return;
                        }
                        if (ModSettings.on(ModSettings.GHOST_LIVE) && uri.getPath().contains(HEARTBEAT)) {
                            neutralize(param.args[0], uri, DEAD_URI);
                            ModuleEntry.Log.i("live: dropped " + uri.getPath());
                        } else if (ModSettings.on(ModSettings.NO_ANALYTICS) && isAnalytics(uri)) {
                            // Отвечаем сами «200 OK» -- без сети. Instagram считает пачку
                            // отправленной и удаляет её из очереди.
                            if (!AnalyticsSink.fakeOk(param, loader)) {
                                neutralize(param.args[0], uri, DEAD_URI);
                            }
                            if (analyticsDropped++ < 3 || analyticsDropped % 50 == 0 || MediaDownload.DEBUG) {
                                ModuleEntry.Log.i("analytics: dropped " + uri.getHost() + uri.getPath());
                            }
                        }
                    }
                });
                hooked++;
            }
            return hooked > 0;
        } catch (Throwable t) {
            ModuleEntry.Log.e("live: hook failed", t);
            return false;
        }
    }

    /**
     * Аналитика: пачки событий логгера Pigeon (graph.instagram.com/pigeon_nest,
     * ~10 в минуту) и logging_client_events. Остальной graph.* не трогаем.
     */
    private static int analyticsDropped;

    private static boolean isAnalytics(URI uri) {
        String host = uri.getHost();
        String path = uri.getPath();
        return path.contains("/logging_client_events")
                || host != null && host.startsWith("graph.") && path.startsWith("/pigeon_nest");
    }

    private static URI uriOf(Object request, Class<?> type) {
        for (Class<?> k = type; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (f.getType() == URI.class && !Modifier.isStatic(f.getModifiers())) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(request);
                        if (v != null) {
                            return (URI) v;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return null;
    }

    private static int neutralize(Object request, URI original, URI target) {
        int changed = 0;
        String orig = original.toString();
        String path = original.getPath();
        for (Class<?> k = request.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                // Статические не трогаем: там общая для всех запросов константа.
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object v = f.get(request);
                    if (v instanceof URI) {
                        f.set(request, target);
                        changed++;
                    } else if (v instanceof String && ((String) v).startsWith("http")
                            && (v.equals(orig) || ((String) v).contains(path))) {
                        f.set(request, target.toString());
                        changed++;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return changed;
    }

    // ---------- меню разработчика ----------

    /**
     * Проверка «сотрудник Meta» -- маленький метод (UserSession)->boolean, который
     * читает флаг MobileConfig через MobileConfigUnsafeContext(long)->boolean и
     * зовётся из многих несвязанных классов. Имя и id флага меняются каждую
     * сборку, поэтому ищем по форме: из ~сотни таких проверок берём самую
     * короткую с наибольшим числом вызывающих классов.
     */
    private static final String MOBILECONFIG = "com.facebook.mobileconfig.factory.MobileConfigUnsafeContext";
    private static final String SESSION = "com.instagram.common.session.UserSession";
    private static final int MAX_OPCODES = 16;
    private static final int MIN_CALLER_CLASSES = 3;

    private static boolean installDevOptions(DexKitBridge bridge, ClassLoader loader) {
        if (!ModSettings.on(ModSettings.DEV_OPTIONS)) {
            // Поиск занимает пару секунд -- только когда функция включена.
            return false;
        }
        try {
            List<MethodData> getters = bridge.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                    .declaredClass(MOBILECONFIG).returnType("boolean").paramTypes("long")));
            if (getters.isEmpty()) {
                ModuleEntry.Log.e("dev: no MobileConfig getter", null);
                return false;
            }
            MethodsMatcher invokes = MethodsMatcher.create();
            for (MethodData g : getters) {
                invokes.add(MethodMatcher.create(g.getDescriptor()));
            }
            List<MethodData> candidates = bridge.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                    .returnType("boolean").paramTypes(SESSION).invokeMethods(invokes)));
            MethodData best = null;
            int bestCallers = 0;
            for (MethodData c : candidates) {
                if (c.getOpCodes().size() > MAX_OPCODES) {
                    continue;
                }
                Set<String> classes = new HashSet<>();
                for (MethodData caller : c.getCallers()) {
                    classes.add(caller.getClassName());
                }
                if (classes.size() > bestCallers) {
                    bestCallers = classes.size();
                    best = c;
                }
            }
            if (best == null || bestCallers < MIN_CALLER_CLASSES) {
                ModuleEntry.Log.e("dev: employee check not found among " + candidates.size(), null);
                return false;
            }
            ModuleEntry.Log.i("dev: employee check " + best.getClassName() + "." + best.getName()
                    + " (" + bestCallers + " caller classes, " + candidates.size() + " candidates)");
            XposedBridge.hookMethod(best.getMethodInstance(loader), new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(true);
                }
            });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("dev: hook failed", t);
            return false;
        }
    }
}
