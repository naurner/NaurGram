package ru.lexa.igmod;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.PowerManager;

import java.util.List;

/**
 * Уведомления в фоне. Пуши Naurgram держит сам (PushFix): процесс :fbns с
 * MQTT-соединением. MIUI и другие оболочки убивают его в фоне, и тогда
 * уведомления приходят только при открытии приложения. Здесь -- проверка
 * состояния и быстрые переходы в нужные настройки системы.
 */
final class PushHealth {

    private PushHealth() {
    }

    static boolean fbnsAlive(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningAppProcessInfo> ps = am.getRunningAppProcesses();
            if (ps != null) {
                for (ActivityManager.RunningAppProcessInfo p : ps) {
                    if (p.processName != null && p.processName.endsWith(":fbns")) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    static boolean batteryFree(Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean notificationsAllowed(Context ctx) {
        try {
            return ((android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE))
                    .areNotificationsEnabled();
        } catch (Throwable t) {
            return true;
        }
    }

    static String summary(Context ctx) {
        if (!notificationsAllowed(ctx)) {
            return "Уведомления запрещены в системе";
        }
        if (!fbnsAlive(ctx)) {
            return "Служба уведомлений не запущена";
        }
        return batteryFree(ctx) ? "Работают" : "Работают, но система может усыпить";
    }

    /** Через минуту после запуска -- в журнал, жива ли служба (для разбора по логам). */
    static void watch(final Context ctx) {
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() ->
                ModuleEntry.Log.i("push-health: fbns=" + fbnsAlive(ctx) + " battery-free=" + batteryFree(ctx)
                        + " allowed=" + notificationsAllowed(ctx)), 60_000);
    }

    static void show(final Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append(notificationsAllowed(ctx) ? "✓ Уведомления разрешены\n" : "✗ Уведомления запрещены\n");
        sb.append(fbnsAlive(ctx) ? "✓ Служба уведомлений запущена\n" : "✗ Служба уведомлений не запущена\n");
        sb.append(batteryFree(ctx) ? "✓ Без ограничений батареи\n" : "✗ Система может усыплять Naurgram\n");
        sb.append("\nНа Xiaomi включите «Автозапуск» и в «Контроле активности» -- «Нет ограничений».");
        Ui.Sheet sh = new Ui.Sheet(ctx).title("Уведомления в фоне", summary(ctx));
        sh.view(Ui.text(ctx, sb, Ui.primary(ctx), 15, false));
        sh.item("instagram_lightning_pano_outline_24", "Автозапуск (Xiaomi)", null, false, () -> open(ctx,
                new Intent().setComponent(new ComponentName("com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity"))));
        sh.item("instagram_settings_pano_outline_24", "Батарея и разрешения", null, false, () -> open(ctx,
                new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + ctx.getPackageName()))));
        sh.show();
    }

    private static void open(Context ctx, Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable t) {
            try {
                ctx.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + ctx.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable ignored) {
            }
        }
    }
}
