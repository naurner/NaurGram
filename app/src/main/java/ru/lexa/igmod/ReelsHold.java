package ru.lexa.igmod;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Рилсы: зажатие посередине снова ставит видео на паузу (пока держишь), зажатие
 * у левого или правого края -- 2x, пока держишь. Новое меню «Во весь экран /
 * Скорость / Автопрокрутка / Субтитры» открывается из «⋯».
 *
 * Как это устроено в Instagram 453.0.0.55.79:
 *
 *   GestureActionHandler (X.03EV).A02(View, 03m8, 055f, Integer, Integer, float x, float y)
 *   при зажатии (x, y -- в координатах View): если ClipsExperimentUtil 04AJ.A0B && 04AJ.A08 --
 *   показывает меню и выходит, иначе зовёт ClipsLongPressController (X.04HO, лямбда
 *   X.0Hb8 case 5 -- onLongPressToPause). На время A02 отвечаем A0B = false.
 *
 *   У края (по четверти ширины) A02 не зовём вовсе: плеер рилса -- ClipsVideoPlayer
 *   (X.0SWX), его рилс -- BwH() (тот же 03m8), скорость -- HME(float). Отпустили
 *   (ACTION_UP/CANCEL в Activity) -- скорость, что была до этого (её ставит меню).
 *
 *   Само меню строит ClipsOrganicMoreOptionsHelper (X.04MW).Hap() по рилсу,
 *   который ему привязали через AWH(03m8, 055f, Media, String). AWH вызывается
 *   и при открытии «⋯», так что берём последний привязанный 04MW и зовём Hap().
 */
final class ReelsHold {

    private ReelsHold() {
    }

    static final String LABEL = "Скорость и воспроизведение";

    private static volatile WeakReference<Object> helper = new WeakReference<>(null);
    private static final ThreadLocal<Boolean> inLongPress = new ThreadLocal<>();

    /** Доля ширины слева и справа, где зажатие ускоряет. */
    private static final float EDGE = 0.25f;
    private static final float FAST = 2f;
    /** Плееры рилсов -> скорость, которую ставил не мод (меню «Скорость»). */
    private static final Map<Object, Float> players = Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile boolean settingSpeed;
    private static WeakReference<Object> fastPlayer = new WeakReference<>(null);
    private static WeakReference<View> badge = new WeakReference<>(null);

    static boolean install(ClassLoader loader) {
        boolean ok = true;
        try {
            // Пока GestureActionHandler разбирает зажатие -- «меню по зажатию выключено».
            XposedBridge.hookAllMethods(XposedHelpers.findClass(V.c("X.03EV"), loader), V.m("X.03EV", "A02"),
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args.length != 7 || !ModSettings.on(ModSettings.REELS_HOLD)) {
                                return;
                            }
                            if (atEdge(param.args[0], param.args[5]) && speedUp(param.args[0], param.args[1])) {
                                param.setResult(null); // ни паузы, ни меню
                                return;
                            }
                            inLongPress.set(Boolean.TRUE);
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            inLongPress.remove();
                        }
                    });
            XposedBridge.hookAllMethods(XposedHelpers.findClass(V.c("X.04AJ"), loader), V.m("X.04AJ", "A0B"),
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (inLongPress.get() != null) {
                                param.setResult(false);
                            }
                        }
                    });
        } catch (Throwable t) {
            ModuleEntry.Log.e("reels-hold: long-press hook failed", t);
            ok = false;
        }
        try {
            Class<?> player = XposedHelpers.findClass(V.c("X.0SWX"), loader);
            XposedBridge.hookAllConstructors(player, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    players.put(param.thisObject, 1f);
                }
            });
            XposedBridge.hookAllMethods(player, V.m("X.0SWX", "HME"), new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!settingSpeed && param.args.length == 1 && param.args[0] instanceof Float) {
                        players.put(param.thisObject, (Float) param.args[0]);
                    }
                }
            });
            XposedHelpers.findAndHookMethod(Activity.class, "dispatchTouchEvent", MotionEvent.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            int a = ((MotionEvent) param.args[0]).getActionMasked();
                            if ((a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL)
                                    && fastPlayer.get() != null) {
                                slowDown();
                            }
                        }
                    });
        } catch (Throwable t) {
            ModuleEntry.Log.e("reels-hold: speed hooks failed", t);
            ok = false;
        }
        try {
            XposedBridge.hookAllMethods(XposedHelpers.findClass(V.c("X.04MW"), loader), V.m("X.04MW", "AWH"),
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            helper = new WeakReference<>(param.thisObject);
                        }
                    });
        } catch (Throwable t) {
            ModuleEntry.Log.e("reels-hold: 04MW hook failed", t);
            ok = false;
        }
        return ok;
    }

    private static boolean atEdge(Object view, Object x) {
        if (!(view instanceof View) || !(x instanceof Float)) {
            return false;
        }
        int w = ((View) view).getWidth();
        float f = (Float) x;
        return w > 0 && (f < w * EDGE || f > w * (1 - EDGE));
    }

    /** Плеер этого рилса -> 2x. false -- плеер не нашли (тогда обычная пауза). */
    private static boolean speedUp(Object view, Object media) {
        Object found = null;
        synchronized (players) {
            for (Object p : players.keySet()) {
                try {
                    if (p != null && XposedHelpers.getObjectField(p, V.f("X.0SWX", "A03")) == media) {
                        found = p;
                        break;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        if (found == null) {
            ModuleEntry.Log.i("reels-hold: no player for 2x (" + players.size() + " known)");
            return false;
        }
        if (!setSpeed(found, FAST)) {
            return false;
        }
        fastPlayer = new WeakReference<>(found);
        View v = (View) view;
        v.performHapticFeedback(0);
        for (ViewParent pr = v.getParent(); pr != null; pr = pr.getParent()) {
            pr.requestDisallowInterceptTouchEvent(true); // не листать, пока держим
        }
        showBadge(v);
        return true;
    }

    private static void slowDown() {
        Object p = fastPlayer.get();
        fastPlayer = new WeakReference<>(null);
        if (p != null) {
            Float back = players.get(p);
            setSpeed(p, back != null ? back : 1f);
        }
        final View b = badge.get();
        badge = new WeakReference<>(null);
        if (b != null) {
            b.animate().alpha(0f).setDuration(120).withEndAction(() -> {
                if (b.getParent() instanceof ViewGroup) {
                    ((ViewGroup) b.getParent()).removeView(b);
                }
            }).start();
        }
    }

    private static boolean setSpeed(Object player, float speed) {
        settingSpeed = true;
        try {
            XposedHelpers.callMethod(player, V.m("X.0SWX", "HME"), speed);
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("reels-hold: speed failed", t);
            return false;
        } finally {
            settingSpeed = false;
        }
    }

    /** Плашка «2x ▶▶» сверху по центру, пока держим. */
    private static void showBadge(View anchor) {
        View root = anchor.getRootView();
        if (!(root instanceof ViewGroup)) {
            return;
        }
        android.content.Context c = anchor.getContext();
        float dp = c.getResources().getDisplayMetrics().density;
        TextView t = new TextView(c);
        t.setText("2x  ▶▶");
        t.setTextColor(Color.WHITE);
        t.setTextSize(15);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding((int) (14 * dp), (int) (7 * dp), (int) (14 * dp), (int) (7 * dp));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x99000000);
        bg.setCornerRadius(100 * dp);
        t.setBackground(bg);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = (int) (110 * dp);
        t.setAlpha(0f);
        ((ViewGroup) root).addView(t, lp);
        t.animate().alpha(1f).setDuration(120).start();
        badge = new WeakReference<>(t);
    }

    /** Пункт для «⋯» рилса или null, если функция выключена. */
    static MediaDownload.Item sheetItem() {
        if (!ModSettings.on(ModSettings.REELS_HOLD)) {
            return null;
        }
        return new MediaDownload.Item(L.t(LABEL), ReelsHold::openMenu, "instagram_play_pano_prism_outline_24");
    }

    private static void openMenu() {
        final Object h = helper.get();
        if (h == null) {
            ModuleEntry.Log.i("reels-hold: no helper");
            return;
        }
        // Даём листу «⋯» закрыться, потом открываем меню воспроизведения.
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                XposedHelpers.callMethod(h, V.m("X.04MW", "Hap"));
            } catch (Throwable t) {
                ModuleEntry.Log.e("reels-hold: Hap failed", t);
            }
        }, 350);
    }
}
