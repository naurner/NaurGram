package ru.lexa.igmod;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.MethodDataList;

import java.lang.reflect.Method;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Директ: «нечиталка» (собеседник не видит «Просмотрено») и «неписалка»
 * (не видит «печатает…»).
 *
 * Как это устроено в Instagram 453.0.0.55.79 (имена -- для ориентира, ищем по строкам):
 *
 *   «печатает»  -- X.01PM.A00(01PM, threadId): шлёт по MQTT команду с action
 *                  "indicate_activity". Строка есть ещё в обработчике входящих
 *                  (08UF.handleRealtimeOperation) -- его не трогаем.
 *   «прочитано» -- X.0B39.A0A(UserSession, .., threadId, itemId, ..): ставит в очередь
 *                  мутацию с ключом "mark_thread_seen-<thread>".
 *
 * Оба метода ничего не возвращают, поэтому просто не даём им выполниться.
 * Локально чат при этом может остаться «непрочитанным» -- так и задумано.
 */
final class DirectPrivacy {

    private DirectPrivacy() {
    }

    private static final String TYPING = "indicate_activity";
    private static final String SEEN = "mark_thread_seen-";

    static boolean installNoTyping(DexKitBridge bridge, ClassLoader loader) {
        return block(bridge, loader, TYPING, "typing", "handleRealtimeOperation", ModSettings.NO_TYPING);
    }

    static boolean installNoSeen(DexKitBridge bridge, ClassLoader loader) {
        return block(bridge, loader, SEEN, "seen", null, ModSettings.NO_SEEN);
    }

    /**
     * Исчезающие фото и видео в директе. Отметки «открыто», «пересмотрено» и
     * «сделан скриншот» -- мутации общей очереди директа (X.04wv в 453), у каждой
     * тип в A04(): send_visual_item_seen_marker, send_visual_item_replayed_marker,
     * mark_ephemeral_item_ranges_viewed, send_*_screenshot. Не пускаем их в очередь
     * (04wv.A0F) -- отправитель ничего не узнаёт, а сообщение остаётся доступным.
     * Имена классов зашиты под 453.
     */
    private static final java.util.Set<String> VIEW_ONCE_TYPES = new java.util.HashSet<>(
            java.util.Arrays.asList("send_visual_item_seen_marker", "send_visual_item_replayed_marker",
                    "mark_ephemeral_item_ranges_viewed"));

    static boolean installViewOnce(ClassLoader loader) {
        try {
            Class<?> queue = de.robv.android.xposed.XposedHelpers.findClass(V.c("X.04wv"), loader);
            Class<?> mutation = de.robv.android.xposed.XposedHelpers.findClass(V.c("X.0B1C"), loader);
            final Method type = mutation.getMethod("A04");
            int hooked = 0;
            for (Method m : queue.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (!m.getName().equals(V.m("X.04wv", "A0F")) || p.length == 0 || p[0] != mutation
                        || m.getReturnType() != boolean.class) {
                    continue;
                }
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        String t;
                        try {
                            t = String.valueOf(type.invoke(param.args[0]));
                        } catch (Throwable e) {
                            return;
                        }
                        if (!ModSettings.on(ModSettings.VIEW_ONCE)) {
                            return;
                        }
                        if (VIEW_ONCE_TYPES.contains(t) || t.contains("screenshot")) {
                            ModuleEntry.Log.i("direct: dropped " + t);
                            param.setResult(true);
                        }
                    }
                });
                hooked++;
            }
            ModuleEntry.Log.i("direct: view-once hooks " + hooked);
            return hooked > 0;
        } catch (Throwable t) {
            ModuleEntry.Log.e("direct: view-once setup failed", t);
            return false;
        }
    }

    /** Глушит все void-методы, использующие строку {@code anchor}, кроме {@code skipName}. */
    private static boolean block(DexKitBridge bridge, ClassLoader loader, String anchor,
                                 final String what, String skipName, final String setting) {
        MethodDataList found;
        try {
            found = bridge.findMethod(FindMethod.create().matcher(
                    MethodMatcher.create().usingStrings(anchor).returnType("void")));
        } catch (Throwable t) {
            ModuleEntry.Log.e("direct: DexKit query for " + what + " failed", t);
            return false;
        }
        int hooked = 0;
        for (MethodData md : found) {
            if (!md.isMethod() || md.getName().equals(skipName)) {
                continue;
            }
            try {
                Method m = md.getMethodInstance(loader);
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!ModSettings.on(setting)) {
                            return;
                        }
                        if (MediaDownload.DEBUG) {
                            ModuleEntry.Log.i("direct: blocked " + what);
                        }
                        param.setResult(null);
                    }
                });
                ModuleEntry.Log.i("direct: " + what + " blocked in " + m);
                hooked++;
            } catch (Throwable t) {
                ModuleEntry.Log.e("direct: could not hook " + md.getDescriptor(), t);
            }
        }
        if (hooked == 0) {
            ModuleEntry.Log.e("direct: anchor \"" + anchor + "\" not found, " + what + " is OFF", null);
        }
        return hooked > 0;
    }
}
