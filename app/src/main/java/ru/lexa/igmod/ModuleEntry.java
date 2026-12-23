package ru.lexa.igmod;

import android.app.Application;
import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import android.os.Build;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.IXposedHookZygoteInit;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Entry point of the module.
 *
 * Instagram's code is obfuscated and class names change with every release, so
 * nothing here is resolved by name. Everything goes through {@link Anchors},
 * which looks methods up at runtime by things obfuscation does not touch:
 * API endpoint paths, JSON keys and user-visible strings.
 *
 * Every hook is checked against the real APK in jadx first -- a blind method
 * replacement in a live app is how you get a crash loop.
 */
public class ModuleEntry implements IXposedHookLoadPackage, IXposedHookZygoteInit {

    public static final String TAG = "IGMOD";

    /** Path of this module's own APK; needed to pull libdexkit.so out of it. */
    private static String modulePath;

    @Override
    public void initZygote(StartupParam startupParam) {
        modulePath = startupParam.modulePath;
    }

    /** Packages we patch: official Instagram plus renamed side-by-side clones. */
    private static boolean isTarget(String pkg) {
        return "com.instagram.android".equals(pkg)
                || "com.instander.android".equals(pkg)
                || (pkg != null && pkg.startsWith("com.lexa.naurgram"))
                || (pkg != null && pkg.startsWith("ru.lexa.instagram"));
    }

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (!isTarget(lpparam.packageName)) {
            return;
        }

        Log.i("loaded into " + lpparam.packageName
                + " (processName=" + lpparam.processName + ")");

        V.init(lpparam.classLoader);

        // Надпись Naurgram и, в копии, имена провайдеров -- до старта приложения:
        // провайдеры запрашиваются уже из Application.onCreate.
        Log.i("feature branding: " + (Branding.install(lpparam.packageName) ? "ON" : "FAILED"));
        Log.i("feature theme: " + (Theme.install(lpparam.appInfo.dataDir) ? "ON" : "FAILED"));

        Log.i("feature icons: " + (Icons.install() ? "ON" : "FAILED"));

        // Application.attach gives us a Context, and more importantly the real
        // source APK path that DexKit needs to open.
        XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class,
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Context ctx = (Context) param.args[0];
                        onAppContext(ctx, lpparam);
                    }
                });
    }

    private void onAppContext(Context ctx, XC_LoadPackage.LoadPackageParam lpparam) {
        String apkPath = null;
        try {
            if (ctx != null && ctx.getApplicationInfo() != null) {
                apkPath = ctx.getApplicationInfo().sourceDir;
            }
        } catch (Throwable t) {
            Log.e("could not read sourceDir", t);
        }

        ModSettings.init(ctx);
        if (ctx != null && lpparam.packageName.equals(lpparam.processName)) {
            // До того, как Instagram откроет настройки и очередь аналитики.
            Storage.onStart(ctx);
            PushHealth.watch(ctx);
        }
        Log.i("host apk  = " + apkPath);
        Log.i("version   = " + hostVersion(ctx));

        if (apkPath == null) {
            Log.e("no apk path, cannot run DexKit", null);
            return;
        }

        if (!loadDexKitNative(ctx)) {
            return;
        }

        org.luckypray.dexkit.DexKitBridge bridge = null;
        try {
            bridge = org.luckypray.dexkit.DexKitBridge.create(apkPath);
        } catch (Throwable t) {
            // Обычная причина -- libdexkit.so не распаковалась из модуля,
            // встроенного через LSPatch. Об этом надо знать громко.
            Log.e("DexKitBridge.create failed for " + apkPath, t);
            return;
        }

        try {
            // --- функция 1: незаметный просмотр сторис (реализована) ---
            boolean ghost = GhostStoryView.install(bridge, lpparam.classLoader);
            Log.i("feature ghost-story-view: " + (ghost ? "ON" : "FAILED"));

            // --- функция 2: скачивание медиа (пункт «Скачать» в меню «⋯») ---
            boolean download = MediaDownload.install(bridge, lpparam.classLoader);
            Log.i("feature media-download: " + (download ? "ON" : "FAILED"));
            Log.i("feature download-button: " + (FeedButton.install() ? "ON" : "FAILED"));

            // --- функция 3: директ без «прочитано» и «печатает…» ---
            boolean noSeen = DirectPrivacy.installNoSeen(bridge, lpparam.classLoader);
            Log.i("feature direct-no-seen: " + (noSeen ? "ON" : "FAILED"));
            boolean noTyping = DirectPrivacy.installNoTyping(bridge, lpparam.classLoader);
            Log.i("feature direct-no-typing: " + (noTyping ? "ON" : "FAILED"));
            Log.i("feature direct-view-once: "
                    + (DirectPrivacy.installViewOnce(lpparam.classLoader) ? "ON" : "FAILED"));
            Log.i("feature view-once-save: "
                    + (ViewOnceSaver.install(lpparam.classLoader) ? "ON" : "FAILED"));

            // --- функция 4: аватарка в полном размере (долгое нажатие в профиле) ---
            Log.i("feature avatar-viewer: " + (AvatarViewer.install() ? "ON" : "FAILED"));

            // --- комментарии и профиль: копирование, «Подписан(-а) на вас» ---
            Log.i("feature profile-extras: "
                    + (ProfileExtras.install(lpparam.classLoader) ? "ON" : "FAILED"));

            // --- сторис не перелистываются сами ---
            Log.i("feature story-no-advance: "
                    + (StoryControl.install(lpparam.classLoader) ? "ON" : "FAILED"));

            // --- автозапуск видео, эфиры, меню разработчика ---
            Log.i("feature tweaks: " + (Tweaks.install(bridge, lpparam.classLoader) ? "ON" : "FAILED"));

            // --- точное время по нажатию, удалённые сообщения в директе ---
            Log.i("feature exact-time: " + (ExactTime.install(bridge, lpparam.classLoader) ? "ON" : "FAILED"));
            Log.i("feature keep-deleted: "
                    + (DeletedMessages.install(bridge, lpparam.classLoader) ? "ON" : "FAILED"));

            // --- реклама: WhatsApp только по кнопке, скрытие ---
            Log.i("feature ads: " + (Ads.install(bridge, lpparam.classLoader) ? "ON" : "FAILED"));

            // --- удобство: ник и ссылка, чёрная тема, время в приложении ---
            Log.i("feature hidden-chats: " + (HiddenChats.install(bridge, lpparam.classLoader) ? "ON" : "FAILED"));
            Log.i("feature ghost-online: " + (OnlineStatus.install(lpparam.classLoader) ? "ON" : "FAILED"));
            Log.i("feature reels-hold: " + (ReelsHold.install(lpparam.classLoader) ? "ON" : "FAILED"));
            Log.i("feature crash-fix: " + (CrashFix.install(lpparam.classLoader) ? "ON" : "FAILED"));
            Log.i("feature push-fix: " + (PushFix.install(lpparam.classLoader) ? "ON" : "FAILED"));
            Log.i("feature no-location-prompt: " + (NoLocationPrompt.install(lpparam.classLoader) ? "ON" : "FAILED"));
            Log.i("feature quick-share: " + (QuickShare.install(lpparam.classLoader) ? "ON" : "FAILED"));
            Log.i("feature nick-copy: " + (NickCopy.install() ? "ON" : "FAILED"));
            Log.i("feature usage: " + (Usage.install() ? "ON" : "FAILED"));

            // --- настройки мода: долгое нажатие на ≡ в профиле ---
            Log.i("feature settings: " + (ModSettings.install() ? "ON" : "FAILED"));

            // --- функция 5: фото загружаются с качеством JPEG 100 ---
            Log.i("feature upload-quality: "
                    + (UploadQuality.install(bridge, lpparam.classLoader) ? "ON" : "FAILED"));
        } catch (Throwable t) {
            Log.e("setup failed", t);
        } finally {
            try {
                bridge.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * DexKit 2.x does not load its native part by itself. Under LSPatch the
     * module classloader can usually find libdexkit.so inside the module APK
     * (entry must be STORED); if not, extract it to the host's code cache.
     */
    private static boolean loadDexKitNative(Context ctx) {
        try {
            System.loadLibrary("dexkit");
            Log.i("libdexkit loaded via loadLibrary");
            return true;
        } catch (Throwable t) {
            Log.i("loadLibrary(dexkit) failed, extracting: " + t);
        }
        if (modulePath == null || ctx == null) {
            Log.e("no module path, cannot extract libdexkit.so", null);
            return false;
        }
        String abi = Build.SUPPORTED_ABIS[0];
        File out = new File(ctx.getCodeCacheDir(), "igmod-libdexkit-" + abi + ".so");
        try (ZipFile zip = new ZipFile(modulePath)) {
            ZipEntry e = zip.getEntry("lib/" + abi + "/libdexkit.so");
            if (e == null) {
                Log.e("libdexkit.so for " + abi + " not in " + modulePath, null);
                return false;
            }
            if (out.length() != e.getSize()) {
                try (InputStream in = zip.getInputStream(e);
                     OutputStream os = new FileOutputStream(out)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                    }
                }
            }
            System.load(out.getAbsolutePath());
            Log.i("libdexkit loaded from " + out);
            return true;
        } catch (Throwable t) {
            Log.e("could not load libdexkit.so", t);
            return false;
        }
    }

    private static String hostVersion(Context ctx) {
        try {
            return ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    /** Thin wrapper so every line is greppable with a single tag. */
    static final class Log {
        static void i(String msg) {
            XposedBridge.log(TAG + " " + msg);
            android.util.Log.i(TAG, msg);
        }

        static void e(String msg, Throwable t) {
            XposedBridge.log(TAG + " ERROR " + msg + (t == null ? "" : ": " + t));
            android.util.Log.e(TAG, msg, t);
        }
    }
}
