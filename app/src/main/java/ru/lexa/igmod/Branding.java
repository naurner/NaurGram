package ru.lexa.igmod;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.ImageView;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Naurgram: надпись вместо логотипа над лентой и всё, что нужно копии с
 * другим именем пакета (com.lexa.naurgram.app), чтобы жить рядом с Instagram.
 *
 * В копии все android:authorities в манифесте переименованы (иначе вторая
 * установка падает с CONFLICTING_PROVIDER): "com.instagram.android.X" ->
 * "<пакет>.X", остальные -> "naurgram.X". Код Instagram местами зашивает старые
 * имена строками, поэтому на входе в ContentResolver и PackageManager
 * переводим старые имена в новые.
 */
final class Branding {

    private Branding() {
    }

    /** Имя пакета Instagram; в копии под ним же остались ресурсы (getIdentifier ищет по нему). */
    static final String ORIGINAL = "com.instagram.android";
    private static final String LOGO_VIEW = "title_logo";
    private static final String NAME = "Naurgram";

    /** Свои провайдеры Instagram, имена которых не начинаются с имени пакета. */
    private static final Set<String> OWN_AUTHORITIES = new HashSet<>(Arrays.asList(
            "com.instagram.contentprovider.DeferredCurrentUserProvider",
            "com.instagram.barcelona.feed.crossapp.contentprovider.ThreadsContentProvider",
            "com.instagram.quicksnap.seenstate",
            "com.instagram.contentprovider.FamilyAppsUserValuesProvider",
            "com.instagram.liteprovider.FirstPartyUserValuesLiteProviderV2",
            "com.instagram.liteprovider.usdid.UsdidValuesProvider",
            "com.instagram.contentprovider.InstallReferrerProvider",
            "com.instagram.foabackuptoken.FoaBackupTokenProvider",
            "com.instagram.fileprovider",
            "com.instagram.creation.drafts.contentprovider.ClipsDraftProvider",
            "com.instagram.contentprovider.DeferredDeeplinkProvider",
            "com.instagram.barcelonaig.tixu.directtransfer.TixuDirectTransferProvider",
            "com.instagram.barcelonaig.deferreddeeplink.TixuDeferredDeeplinkProvider",
            "com.instagram.growth.xav.fifudeferreddeeplink.FifuDeferredDeeplinkProvider",
            "com.facebook.pages.app.ig4work.tokenhandoff"));

    static boolean install(String packageName) {
        boolean ok = installLogo();
        if (!ORIGINAL.equals(packageName)) {
            ok &= installAuthorities(packageName);
        }
        return ok;
    }

    // ---------- надпись над лентой ----------

    private static int logoId;

    private static boolean installLogo() {
        try {
            XposedHelpers.findAndHookMethod(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    View v = (View) param.thisObject;
                    if (!(v instanceof ImageView) || v.getId() == View.NO_ID) {
                        return;
                    }
                    if (logoId == 0) {
                        logoId = v.getResources().getIdentifier(LOGO_VIEW, "id", Branding.ORIGINAL);
                    }
                    if (v.getId() == logoId && !(((ImageView) v).getDrawable() instanceof Wordmark)) {
                        ((ImageView) v).setImageDrawable(new Wordmark(v.getContext()));
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("branding: logo hook failed", t);
            return false;
        }
    }

    /**
     * «Naurgram» рукописным шрифтом в цвет темы, размер как у родного логотипа,
     * справа мелко -- время в приложении за сегодня (раз в полминуты обновляется).
     */
    private static final class Wordmark extends Drawable {
        private final Context ctx;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int nameWidth;
        private final int gap;
        private final int width;
        private final int height;
        private final float baseline;
        private final Runnable tick = this::invalidateSelf;

        Wordmark(Context ctx) {
            this.ctx = ctx;
            float density = ctx.getResources().getDisplayMetrics().density;
            boolean night = (ctx.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            paint.setColor(night ? 0xFFFFFFFF : 0xFF000000);
            paint.setTypeface(Typeface.create("cursive", Typeface.BOLD));
            paint.setTextSize(30 * density);
            small.setColor(night ? 0xFFA8A8A8 : 0xFF737373);
            small.setTextSize(13 * density);
            Paint.FontMetrics fm = paint.getFontMetrics();
            nameWidth = (int) Math.ceil(paint.measureText(NAME));
            gap = Math.round(8 * density);
            // Место под самое длинное время, чтобы надпись не прыгала.
            width = nameWidth + gap + (int) Math.ceil(small.measureText(L.t("23 ч 59 мин")));
            height = (int) Math.ceil(fm.descent - fm.ascent);
            baseline = -fm.ascent;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float scale = Math.min(1f, Math.min(b.width() / (float) width, b.height() / (float) height));
            canvas.save();
            canvas.translate(b.exactCenterX() - width * scale / 2, b.exactCenterY() - height * scale / 2);
            canvas.scale(scale, scale);
            canvas.drawText(NAME, 0, baseline, paint);
            if (ModSettings.on(ModSettings.USAGE_HEADER)) {
                canvas.drawText(Usage.human(Usage.today(ctx)), nameWidth + gap, baseline, small);
            }
            canvas.restore();
            unscheduleSelf(tick);
            scheduleSelf(tick, android.os.SystemClock.uptimeMillis() + 30_000);
        }

        @Override
        public int getIntrinsicWidth() {
            return width;
        }

        @Override
        public int getIntrinsicHeight() {
            return height;
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            small.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
            // Родной логотип красится тинтом -- надпись держит свой цвет.
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    // ---------- копия с другим пакетом ----------

    private static boolean installAuthorities(final String pkg) {
        try {
            XC_MethodHook rename = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    for (int i = 0; i < param.args.length; i++) {
                        if (param.args[i] instanceof String) {
                            param.args[i] = authority(pkg, (String) param.args[i]);
                            return;
                        }
                    }
                }
            };
            Class<?> resolver = XposedHelpers.findClass("android.app.ContextImpl$ApplicationContentResolver", null);
            int n = 0;
            for (String m : new String[]{"acquireProvider", "acquireExistingProvider", "acquireUnstableProvider"}) {
                n += XposedBridge.hookAllMethods(resolver, m, rename).size();
            }
            n += XposedBridge.hookAllMethods(XposedHelpers.findClass("android.app.ApplicationPackageManager", null),
                    "resolveContentProvider", rename).size();
            ModuleEntry.Log.i("branding: clone " + pkg + ", authority hooks " + n);
            installComponents(pkg);
            return n > 0;
        } catch (Throwable t) {
            ModuleEntry.Log.e("branding: authority hooks failed", t);
            return false;
        }
    }

    /**
     * Свои экраны и сервисы Instagram зовёт по имени пакета строкой
     * ("com.instagram.android" + класс) -- в копии это открыло бы настоящий
     * Instagram. Переводим имя пакета в ComponentName и Intent на своё.
     */
    private static void installComponents(final String pkg) {
        XposedHelpers.findAndHookConstructor(android.content.ComponentName.class, String.class, String.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (ORIGINAL.equals(param.args[0])) {
                            param.args[0] = pkg;
                        }
                    }
                });
        XC_MethodHook firstArg = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args.length > 0 && ORIGINAL.equals(param.args[0])) {
                    param.args[0] = pkg;
                }
            }
        };
        XposedBridge.hookAllMethods(android.content.Intent.class, "setPackage", firstArg);
        installUris(pkg);
        // Ресурсы копии остались под старым пакетом; сам Instagram ищет их по
        // getPackageName() и без этого получает 0 (падение Resources$NotFoundException).
        XposedHelpers.findAndHookMethod(android.content.res.Resources.class, "getIdentifier",
                String.class, String.class, String.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (pkg.equals(param.args[2])) {
                            param.args[2] = ORIGINAL;
                        }
                        String name = (String) param.args[0];
                        if (name != null && name.startsWith(pkg + ":")) {
                            param.args[0] = ORIGINAL + name.substring(pkg.length());
                        }
                    }
                });
        for (java.lang.reflect.Method m : android.content.Intent.class.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (m.getName().equals("setClassName") && p.length == 2 && p[0] == String.class) {
                XposedBridge.hookMethod(m, firstArg);
            }
        }
    }

    /**
     * Ссылки content:// на свои файлы Instagram собирает со старым именем
     * провайдера (content://com.instagram.fileprovider/...). Если на телефоне
     * стоит настоящий Instagram, этот провайдер -- его, и картинка в уведомлении
     * роняет копию: SecurityException «does not have permission to content://...».
     */
    private static void installUris(final String pkg) {
        try {
            XposedHelpers.findAndHookMethod(android.net.Uri.Builder.class, "authority", String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args[0] instanceof String) {
                                param.args[0] = authority(pkg, (String) param.args[0]);
                            }
                        }
                    });
            XposedHelpers.findAndHookMethod(android.net.Uri.class, "parse", String.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    String s = (String) param.args[0];
                    if (s == null || !s.startsWith("content://")) {
                        return;
                    }
                    int end = s.indexOf('/', 10);
                    String auth = end < 0 ? s.substring(10) : s.substring(10, end);
                    String fixed = authority(pkg, auth);
                    if (!fixed.equals(auth)) {
                        param.args[0] = "content://" + fixed + (end < 0 ? "" : s.substring(end));
                    }
                }
            });
        } catch (Throwable t) {
            ModuleEntry.Log.e("branding: uri hooks failed", t);
        }
        // Запасной вариант: уведомление, которое система не приняла, не должно ронять приложение.
        try {
            XC_MethodHook safe = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Throwable t = param.getThrowable();
                    if (t instanceof SecurityException) {
                        ModuleEntry.Log.e("branding: notification rejected", t);
                        param.setResult(null);
                    }
                }
            };
            XposedBridge.hookAllMethods(android.app.NotificationManager.class, "notifyAsUser", safe);
        } catch (Throwable t) {
            ModuleEntry.Log.e("branding: notify guard failed", t);
        }
    }

    /** Старое имя провайдера (одно или список через ';') -> имя в копии. */
    static String authority(String pkg, String auth) {
        if (auth.indexOf(';') >= 0) {
            StringBuilder sb = new StringBuilder();
            for (String a : auth.split(";")) {
                sb.append(sb.length() == 0 ? "" : ";").append(authority(pkg, a));
            }
            return sb.toString();
        }
        if (auth.startsWith(ORIGINAL + ".")) {
            return pkg + auth.substring(ORIGINAL.length());
        }
        return OWN_AUTHORITIES.contains(auth) ? "naurgram." + auth : auth;
    }
}
