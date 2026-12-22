package ru.lexa.igmod;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.result.ClassDataList;

import android.graphics.Bitmap;

import java.io.FileOutputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Загрузка фото без лишнего сжатия на телефоне.
 *
 * Instagram 453 кодирует фото в JPEG с качеством из серверного конфига (75–85).
 * В меню разработчика есть переопределение: флаг
 * "dev_options_image_upload_quality_override_enabled" и число "image_upload_quality"
 * (класс настроек X.06Fa, геттеры A0e() / A0C()). Все три кодировщика фото
 * (0HoX, 0HoZ, 0KcU) при включённом флаге берут качество оттуда. Включаем флаг
 * и отдаём 100.
 *
 * Сторис идут другим путём: WebP с качеством из серверного конфига. Поэтому
 * дополнительно перехватываем Bitmap.compress(): если файл пишется в
 * pending_media* (так Instagram называет подготовленные к загрузке файлы),
 * качество поднимаем до 100 -- и для JPEG, и для WebP.
 *
 * Сервер всё равно пережимает загруженное по-своему -- это убирает только
 * сжатие на телефоне. Класс ищем по строке, имена геттеров зашиты под 453.
 */
final class UploadQuality {

    private UploadQuality() {
    }

    private static final String ANCHOR = "dev_options_image_upload_quality_override_enabled";
    private static final String OVERRIDE_ENABLED = V.m("X.06Fa", "A0e");
    private static final String QUALITY = V.m("X.06Fa", "A0C");
    static final int JPEG_QUALITY = 100;

    static boolean install(DexKitBridge bridge, ClassLoader loader) {
        boolean compress = installCompress();
        boolean video = installVideoBitrate();
        return installPrefs(bridge, loader) | compress | video;
    }

    /**
     * Битрейт видео: Instagram на Android кодирует загружаемое видео с осторожным
     * битрейтом из серверного конфига. Перехватываем MediaCodec.configure() для
     * видеокодировщиков и поднимаем KEY_BIT_RATE до ~0.2 бита на пиксель кадра
     * (1080x1920 @30 ≈ 12 Мбит/с), не больше MAX_BITRATE. Звонки (WebRTC) не
     * трогаем: там битрейт подстраивается под сеть на лету.
     */
    private static final int MAX_BITRATE = 20_000_000;

    private static boolean installVideoBitrate() {
        try {
            XposedHelpers.findAndHookMethod(android.media.MediaCodec.class, "configure",
                    android.media.MediaFormat.class, android.view.Surface.class,
                    android.media.MediaCrypto.class, int.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            int flags = (Integer) param.args[3];
                            android.media.MediaFormat f = (android.media.MediaFormat) param.args[0];
                            if ((flags & android.media.MediaCodec.CONFIGURE_FLAG_ENCODE) == 0 || f == null) {
                                return;
                            }
                            String mime = f.getString(android.media.MediaFormat.KEY_MIME);
                            if (mime == null || !mime.startsWith("video/") || fromRealtime()
                                    || !ModSettings.on(ModSettings.UPLOAD_VIDEO)) {
                                return;
                            }
                            raiseBitrate(f);
                        }
                    });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("upload: video bitrate hook failed", t);
            return false;
        }
    }

    private static void raiseBitrate(android.media.MediaFormat f) {
        try {
            int w = f.getInteger(android.media.MediaFormat.KEY_WIDTH);
            int h = f.getInteger(android.media.MediaFormat.KEY_HEIGHT);
            float fps = 30;
            if (f.containsKey(android.media.MediaFormat.KEY_FRAME_RATE)) {
                try {
                    fps = f.getInteger(android.media.MediaFormat.KEY_FRAME_RATE);
                } catch (ClassCastException e) {
                    fps = f.getFloat(android.media.MediaFormat.KEY_FRAME_RATE);
                }
            }
            int old = f.containsKey(android.media.MediaFormat.KEY_BIT_RATE)
                    ? f.getInteger(android.media.MediaFormat.KEY_BIT_RATE) : 0;
            int target = (int) Math.min(MAX_BITRATE, (long) w * h * Math.max(24, Math.min(60, fps)) / 5);
            ModuleEntry.Log.i("upload: video encoder " + f.getString(android.media.MediaFormat.KEY_MIME)
                    + " " + w + "x" + h + "@" + fps + " bitrate " + old + " -> " + Math.max(old, target));
            if (old < target) {
                f.setInteger(android.media.MediaFormat.KEY_BIT_RATE, target);
            }
        } catch (Throwable t) {
            ModuleEntry.Log.e("upload: raise bitrate failed", t);
        }
    }

    /** Видеозвонки и эфиры (WebRTC/RSYS) -- битрейт там регулирует сеть, не трогаем. */
    private static boolean fromRealtime() {
        for (StackTraceElement e : new Throwable().getStackTrace()) {
            String c = e.getClassName().toLowerCase(java.util.Locale.ROOT);
            if (c.contains("webrtc") || c.contains("rsys") || c.contains(".live.") || c.contains("iglive")) {
                return true;
            }
        }
        return false;
    }

    private static boolean installCompress() {
        try {
            XposedHelpers.findAndHookMethod(Bitmap.class, "compress", Bitmap.CompressFormat.class,
                    int.class, OutputStream.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!ModSettings.on(ModSettings.UPLOAD_PHOTO)) {
                                return;
                            }
                            String path = pathOf(param.args[2]);
                            if (path != null && path.contains("pending_media")
                                    && (Integer) param.args[1] < JPEG_QUALITY) {
                                param.args[1] = JPEG_QUALITY;
                            }
                        }
                    });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("upload: compress hook failed", t);
            return false;
        }
    }

    /** Путь файла у FileOutputStream (поле path) или null. */
    private static String pathOf(Object stream) {
        if (!(stream instanceof FileOutputStream)) {
            return null;
        }
        try {
            return (String) XposedHelpers.getObjectField(stream, "path");
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean installPrefs(DexKitBridge bridge, ClassLoader loader) {
        try {
            ClassDataList found = bridge.findClass(FindClass.create().matcher(
                    ClassMatcher.create().usingStrings(ANCHOR, "image_upload_quality")));
            if (found.size() != 1) {
                ModuleEntry.Log.e("upload: settings class matched " + found.size(), null);
                return false;
            }
            Class<?> prefs = found.get(0).getInstance(loader);
            Method enabled = prefs.getDeclaredMethod(OVERRIDE_ENABLED);
            Method quality = prefs.getDeclaredMethod(QUALITY);
            if (enabled.getReturnType() != boolean.class || quality.getReturnType() != int.class) {
                ModuleEntry.Log.e("upload: getters changed in " + prefs.getName(), null);
                return false;
            }
            XposedBridge.hookMethod(enabled, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ModSettings.on(ModSettings.UPLOAD_PHOTO)) {
                        param.setResult(true);
                    }
                }
            });
            XposedBridge.hookMethod(quality, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (ModSettings.on(ModSettings.UPLOAD_PHOTO)) {
                        param.setResult(JPEG_QUALITY);
                    }
                }
            });
            ModuleEntry.Log.i("upload: JPEG quality " + JPEG_QUALITY + " via " + prefs.getName());
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("upload: setup failed", t);
            return false;
        }
    }
}
