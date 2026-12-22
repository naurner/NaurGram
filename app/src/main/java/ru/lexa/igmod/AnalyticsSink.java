package ru.lexa.igmod;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Заблокированная аналитика без накопления. Раньше мод менял адрес на мёртвый --
 * Instagram видел ошибку сети, оставлял события в очереди FFLogger.sql и пробовал
 * снова, база росла без конца (710 МБ за месяц).
 *
 * Теперь запрос вообще не уходит в сеть: в TigonServiceLayer.startRequest(04bf
 * запрос, 04bo, 04bx колбэки) возвращаем «пустую» ручку X.09lZ (её же Instagram
 * отдаёт при отказе), а колбэкам сами сообщаем успешный ответ -- так же, как
 * ответ из дискового кеша (X.08yU.A00):
 *   04bx.A02(запрос)                                    -- начало
 *   04bx.A00(new 00GK("OK", заголовки, 200, 0), запрос) -- заголовки, A01 = код
 *   04bx.A09(запрос, тело)                               -- тело
 *   04bx.A03(запрос)                                     -- готово
 * Instagram считает пачку отправленной и удаляет её.
 */
final class AnalyticsSink {

    private AnalyticsSink() {
    }

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "naur-analytics-ok");
        t.setDaemon(true);
        return t;
    });
    private static final byte[] BODY = "{\"status\":\"ok\"}".getBytes(StandardCharsets.US_ASCII);
    private static volatile long ok;
    private static volatile boolean broken;

    /** true -- ответили сами; false -- не вышло, пусть мод действует по-старому. */
    static boolean fakeOk(XC_MethodHook.MethodHookParam param, ClassLoader loader) {
        if (broken || param.args.length != 3 || param.args[2] == null) {
            return false;
        }
        final Object req = param.args[0];
        final Object cb = param.args[2];
        final Object handle;
        try {
            handle = XposedHelpers.newInstance(XposedHelpers.findClass(V.c("X.09lZ"), loader), req, 0);
        } catch (Throwable t) {
            broken = true;
            ModuleEntry.Log.e("analytics: no fake handle", t);
            return false;
        }
        param.setResult(handle);
        EXEC.execute(() -> deliver(loader, req, cb));
        return true;
    }

    private static void deliver(ClassLoader loader, Object req, Object cb) {
        try {
            List<Object> headers = new ArrayList<>();
            Class<?> header = XposedHelpers.findClass(V.c("X.03aF"), loader);
            headers.add(XposedHelpers.newInstance(header, "Content-Type", "application/json"));
            headers.add(XposedHelpers.newInstance(header, "Content-Length", String.valueOf(BODY.length)));
            Class<?> type = XposedHelpers.findClass(V.c("X.00GK"), loader);
            Object response = V.is460()
                    ? XposedHelpers.newInstance(type, "OK", 200, 0, headers)
                    : XposedHelpers.newInstance(type, "OK", headers, 200, 0);
            XposedHelpers.callMethod(cb, "A02", req);
            XposedHelpers.callMethod(cb, "A00", response, req);
            XposedHelpers.callMethod(cb, "A09", req, ByteBuffer.wrap(BODY));
            XposedHelpers.callMethod(cb, "A03", req);
            ok++;
            if (ok <= 3 || ok % 50 == 0) {
                ModuleEntry.Log.i("analytics: answered ok #" + ok);
            }
        } catch (Throwable t) {
            ModuleEntry.Log.e("analytics: fake answer failed", t);
            try {
                XposedHelpers.callMethod(cb, "A08", req, new java.io.IOException("blocked"));
            } catch (Throwable ignored) {
            }
        }
    }
}
