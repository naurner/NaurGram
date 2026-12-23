package ru.lexa.igmod;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Иконка приложения на выбор. Значки Naurgram лежат в отдельной части APK
 * (папка icons, split_naurgram.apk): у каждого свой activity-alias, включён
 * всегда ровно один. Иконки из подписки Instagram Plus не трогаем.
 */
final class Icons {

    private Icons() {
    }

    private static final String PREFIX = "ru.lexa.naurgram.icon.";
    private static final String STANDARD = "com.instagram.android.activity.MainTabActivity";
    private static final String[][] ALL = {
            {STANDARD, "Стандартная"},
            {PREFIX + "naurgram", "Naurgram"},
            {PREFIX + "retro", "Ретро"},
            {PREFIX + "night", "Ночь"},
            {PREFIX + "neon", "Неон"},
            {PREFIX + "sunset", "Закат"},
            {PREFIX + "gold", "Золото"},
            {PREFIX + "light", "Светлая"},
            {PREFIX + "pixel", "Пиксели"},
    };
    private static final int COLUMNS = 3;

    /** Идёт наша собственная смена значка. */
    private static final ThreadLocal<Boolean> OURS = new ThreadLocal<>();

    /**
     * Instagram сам включает обратно всё, что выключено, в том числе свой
     * стандартный значок -- на экране стало бы два. Пока выбран наш, не даём.
     */
    static boolean install() {
        try {
            Class<?> pm = XposedHelpers.findClass("android.app.ApplicationPackageManager", null);
            XposedHelpers.findAndHookMethod(pm, "setComponentEnabledSetting", ComponentName.class, int.class, int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (blocked((PackageManager) param.thisObject, (ComponentName) param.args[0])) {
                                param.setResult(null);
                            }
                        }
                    });
            if (Build.VERSION.SDK_INT >= 33) {
                XposedHelpers.findAndHookMethod(pm, "setComponentEnabledSettings", List.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        List<Object> keep = new ArrayList<>();
                        for (Object s : (List<?>) param.args[0]) {
                            ComponentName n = ((PackageManager.ComponentEnabledSetting) s).getComponentName();
                            if (n == null || !blocked((PackageManager) param.thisObject, n)) {
                                keep.add(s);
                            }
                        }
                        if (keep.isEmpty()) {
                            param.setResult(null);
                        } else {
                            param.args[0] = keep;
                        }
                    }
                });
            }
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("icon: hook failed", t);
            return false;
        }
    }

    private static boolean blocked(PackageManager pm, ComponentName n) {
        String cls = n.getClassName();
        return (cls.equals(STANDARD) || cls.startsWith(PREFIX)) && OURS.get() == null
                && !current(pm, n.getPackageName()).equals(STANDARD);
    }

    private static ComponentName component(Context c, String cls) {
        return new ComponentName(c.getPackageName(), cls);
    }

    /** Есть ли в этой сборке часть со значками. */
    static boolean available(Context c) {
        try {
            c.getPackageManager().getActivityInfo(component(c, ALL[1][0]), PackageManager.MATCH_DISABLED_COMPONENTS);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /**
     * В копии рядом с Instagram главный значок -- Naurgram, а стандартный лежит
     * на его месте (CopyManifest в установщике), поэтому подписи меняются местами.
     */
    private static String name(Context c, int i) {
        boolean copy = !Branding.ORIGINAL.equals(c.getPackageName());
        return L.t(ALL[copy && i < 2 ? 1 - i : i][1]);
    }

    private static String current(Context c) {
        return current(c.getPackageManager(), c.getPackageName());
    }

    private static String current(PackageManager pm, String pkg) {
        for (int i = 1; i < ALL.length; i++) {
            if (pm.getComponentEnabledSetting(new ComponentName(pkg, ALL[i][0]))
                    == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return ALL[i][0];
            }
        }
        return STANDARD;
    }

    static String currentName(Context c) {
        String now = current(c);
        for (int i = 0; i < ALL.length; i++) {
            if (ALL[i][0].equals(now)) {
                return name(c, i);
            }
        }
        return "";
    }

    private static void set(Context c, String cls) {
        PackageManager pm = c.getPackageManager();
        // Сначала включаем новую: без единого значка приложение пропало бы с экрана.
        pm.setComponentEnabledSetting(component(c, cls), PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP);
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(c.getPackageName());
        for (ResolveInfo r : pm.queryIntentActivities(launcher, 0)) {
            if (!r.activityInfo.name.equals(cls)) {
                pm.setComponentEnabledSetting(component(c, r.activityInfo.name),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
            }
        }
        ModuleEntry.Log.i("icon: " + cls);
    }

    static void choose(Context c, Runnable changed) {
        Ui.Sheet sheet = new Ui.Sheet(c).title(L.t("Иконка приложения"),
                L.t("Приложение закроется, это нормально"));
        LinearLayout grid = new LinearLayout(c);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(Ui.px(c, 12), 0, Ui.px(c, 12), 0);
        String now = current(c);
        LinearLayout row = null;
        for (int i = 0; i < ALL.length; i++) {
            if (i % COLUMNS == 0) {
                row = new LinearLayout(c);
                grid.addView(row);
            }
            String cls = ALL[i][0];
            View cell = cell(c, cls, name(c, i), cls.equals(now));
            cell.setOnClickListener(v -> {
                sheet.dialog.dismiss();
                if (cls.equals(now)) {
                    return;
                }
                OURS.set(true);
                try {
                    set(c, cls);
                } catch (Throwable t) {
                    ModuleEntry.Log.e("icon: change failed", t);
                    Toast.makeText(c, L.t("Не получилось сменить иконку"), Toast.LENGTH_LONG).show();
                } finally {
                    OURS.remove();
                }
                changed.run();
            });
            row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        sheet.view(grid).show();
    }

    private static View cell(Context c, String cls, String name, boolean selected) {
        LinearLayout cell = new LinearLayout(c);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(0, Ui.px(c, 10), 0, Ui.px(c, 10));
        cell.setBackground(Ui.ripple(c, 16));
        cell.setContentDescription(name);
        cell.setSelected(selected);
        ImageView icon = new ImageView(c);
        try {
            // getActivityIcon не видит выключенные варианты.
            PackageManager pm = c.getPackageManager();
            icon.setImageDrawable(pm.getActivityInfo(component(c, cls), PackageManager.MATCH_DISABLED_COMPONENTS)
                    .loadIcon(pm));
        } catch (PackageManager.NameNotFoundException e) {
            ModuleEntry.Log.e("icon: no " + cls, e);
        }
        int pad = Ui.px(c, 5);
        icon.setPadding(pad, pad, pad, pad);
        if (selected) {
            GradientDrawable ring = new GradientDrawable();
            ring.setCornerRadius(Ui.px(c, 22));
            ring.setStroke(Ui.px(c, 2.5f), Ui.ACCENT);
            icon.setBackground(ring);
        }
        cell.addView(icon, new LinearLayout.LayoutParams(Ui.px(c, 74), Ui.px(c, 74)));
        TextView t = Ui.text(c, name, selected ? Ui.primary(c) : Ui.secondary(c), 13, selected);
        t.setPadding(0, Ui.px(c, 6), 0, 0);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.addView(t);
        return cell;
    }
}
