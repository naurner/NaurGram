package ru.lexa.igmod;

import android.content.Context;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Push-уведомления в клоне.
 *
 * Instagram 453.0.0.55.79 получает пуши через свой FBNS (MQTT, сервис
 * com.facebook.rti.pushv2.inapp.InappFbnsService в процессе :fbns). Регистрирует
 * его X.07Nz, но только если X.05xZ.A0P(context) -- «это Instagram»: имя пакета
 * com.instagram.android или .debug. У клона имя другое, поэтому регистрация
 * молча пропускается и уведомлений нет. Отвечаем «да» для своего пакета.
 */
final class PushFix {

    private PushFix() {
    }

    static boolean install(ClassLoader loader) {
        try {
            // В 460 проверки имени пакета в регистраторе уже нет.
            if (!V.is460()) XposedHelpers.findAndHookMethod("X.05xZ", loader, "A0P", Context.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object c = param.args[0];
                    if (Boolean.FALSE.equals(param.getResult()) && c instanceof Context
                            && String.valueOf(((Context) c).getPackageName()).startsWith("com.lexa.naurgram")) {
                        param.setResult(true);
                    }
                }
            });
            // Хозяин FBNS: если в системе есть предустановленный Facebook Services
            // (com.facebook.services на Xiaomi и др.), X.07Pz.A00/A01 отдают его, и
            // клон регистрируется через чужой сервис, который без принятого
            // соглашения молчит (tos_not_accepted). Пусть клон держит FBNS сам.
            XC_MethodHook ownHost = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Object c = param.args[0];
                    if (c instanceof Context
                            && String.valueOf(((Context) c).getPackageName()).startsWith("com.lexa.naurgram")) {
                        param.setResult(null);
                    }
                }
            };
            Class<?> host = XposedHelpers.findClass(V.c("X.07Pz"), loader);
            XposedBridge.hookAllMethods(host, "A00", ownHost);
            XposedBridge.hookAllMethods(host, "A01", ownHost);
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("push-fix: hook failed", t);
            return false;
        }
    }
}
