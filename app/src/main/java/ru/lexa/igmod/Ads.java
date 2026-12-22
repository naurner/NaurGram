package ru.lexa.igmod;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.view.View;
import android.widget.Toast;

import java.lang.reflect.Method;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Реклама:
 *   - реклама «Написать в WhatsApp» открывает WhatsApp только по кнопке, а не
 *     от случайного касания картинки или видео;
 *   - по желанию -- вся реклама в ленте скрыта.
 *
 * WhatsApp. Касание по самому объявлению идёт через распознаватель жестов, а
 * кнопка -- обычное нажатие (View.performClick) по небольшому элементу.
 * Запоминаем последнее такое нажатие; запуск WhatsApp (Instrumentation.
 * execStartActivity -- через него идут все startActivity) пропускаем, только
 * если перед ним меньше чем за 1,5 с нажали небольшой элемент.
 *
 * Скрытие. Решение «вставить ли рекламу в ленту» -- boolean-метод со строкой
 * "Is ad pod" (X.05LA.A02 в 453); отвечаем «нет».
 */
final class Ads {

    private Ads() {
    }

    private static final long CLICK_WINDOW_MS = 1500;
    private static long lastSmallClick;

    static boolean install(DexKitBridge bridge, ClassLoader loader) {
        boolean ok = installTapGuard();
        ok &= installHide(bridge, loader);
        return ok;
    }

    private static boolean installTapGuard() {
        try {
            XposedHelpers.findAndHookMethod(View.class, "performClick", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    View v = (View) param.thisObject;
                    int screen = v.getResources().getDisplayMetrics().heightPixels;
                    if (v.getHeight() > 0 && v.getHeight() < screen / 4) {
                        lastSmallClick = SystemClock.uptimeMillis();
                    }
                }
            });
            int n = XposedBridge.hookAllMethods(XposedHelpers.findClass("android.app.Instrumentation", null),
                    "execStartActivity", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            Intent intent = null;
                            for (Object a : param.args) {
                                if (a instanceof Intent) {
                                    intent = (Intent) a;
                                }
                            }
                            if (intent == null || !isWhatsApp(intent) || !ModSettings.on(ModSettings.AD_TAP_GUARD)) {
                                return;
                            }
                            if (SystemClock.uptimeMillis() - lastSmallClick < CLICK_WINDOW_MS) {
                                ModuleEntry.Log.i("ads: WhatsApp opened by a button");
                                return;
                            }
                            ModuleEntry.Log.i("ads: blocked WhatsApp launch from a tap on media");
                            param.setResult(null);
                            for (Object a : param.args) {
                                if (a instanceof Activity) {
                                    Toast.makeText((Activity) a, L.t("Чтобы перейти в WhatsApp, нажмите на кнопку"),
                                            Toast.LENGTH_SHORT).show();
                                    break;
                                }
                            }
                        }
                    }).size();
            return n > 0;
        } catch (Throwable t) {
            ModuleEntry.Log.e("ads: tap guard failed", t);
            return false;
        }
    }

    static boolean isWhatsApp(Intent intent) {
        String pkg = intent.getPackage();
        if (pkg == null && intent.getComponent() != null) {
            pkg = intent.getComponent().getPackageName();
        }
        if (pkg != null && pkg.startsWith("com.whatsapp")) {
            return true;
        }
        Uri u = intent.getData();
        if (u == null) {
            return false;
        }
        String scheme = u.getScheme() == null ? "" : u.getScheme();
        String host = u.getHost() == null ? "" : u.getHost();
        return scheme.equals("whatsapp") || host.equals("wa.me") || host.endsWith("whatsapp.com");
    }

    private static boolean installHide(DexKitBridge bridge, ClassLoader loader) {
        try {
            for (MethodData md : bridge.findMethod(FindMethod.create().matcher(
                    MethodMatcher.create().usingStrings("Is ad pod").returnType("boolean")))) {
                Method m = md.getMethodInstance(loader);
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (ModSettings.on(ModSettings.HIDE_ADS)) {
                            param.setResult(false);
                        }
                    }
                });
                ModuleEntry.Log.i("ads: hide hooked " + m);
                return true;
            }
            ModuleEntry.Log.e("ads: insert decision not found", null);
        } catch (Throwable t) {
            ModuleEntry.Log.e("ads: hide setup failed", t);
        }
        return false;
    }
}
