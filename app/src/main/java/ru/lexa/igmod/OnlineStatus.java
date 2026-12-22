package ru.lexa.igmod;

import java.lang.reflect.Field;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Невидимка в сети: собеседники не видят «В сети» / «Был(а) N мин назад».
 *
 * «В сети» сервер выставляет по соединению MQTT (com.facebook.mqtt.service,
 * нативный клиент XplatNativeClientWrapper):
 *   - ConnectionConfig.chatOnEnabled -- при подключении «доступен для чата»;
 *   - setForeground(z, payload, ..) -- при выходе на передний план публикует
 *     payload в топик обновления foreground-состояния.
 * Подключаемся с chatOnEnabled = false и не публикуем payload (само соединение и
 * доставка сообщений не меняются). Родную настройку «Показывать сетевой статус»
 * не трогаем -- поэтому чужой статус по-прежнему виден.
 * Действует со следующего подключения (перезапуск приложения).
 */
final class OnlineStatus {

    private OnlineStatus() {
    }

    private static final String WRAPPER = "com.facebook.mqtt.service.XplatNativeClientWrapper";
    private static final String CONFIG = "com.facebook.mqtt.service.ConnectionConfig";

    static boolean install(ClassLoader loader) {
        try {
            Class<?> config = XposedHelpers.findClass(CONFIG, loader);
            final Field chatOn = config.getDeclaredField("chatOnEnabled");
            chatOn.setAccessible(true);
            Class<?> wrapper = XposedHelpers.findClass(WRAPPER, loader);
            XposedBridge.hookAllMethods(wrapper, "initHybrid", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    if (ModSettings.on(ModSettings.GHOST_ONLINE) && config.isInstance(param.args[0])) {
                        chatOn.setBoolean(param.args[0], false);
                        ModuleEntry.Log.i("online: connecting with chatOn=false");
                    }
                }
            });
            XposedBridge.hookAllMethods(wrapper, "setForeground", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ModSettings.on(ModSettings.GHOST_ONLINE) && param.args.length > 1) {
                        param.args[1] = null; // без payload -- ничего не публикуется
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("online: hook failed", t);
            return false;
        }
    }
}
