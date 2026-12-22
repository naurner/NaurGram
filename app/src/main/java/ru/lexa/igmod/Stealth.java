package ru.lexa.igmod;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Скрытая отправка. Окно «Поделиться» и затемнение под ним лежат в той же
 * активности в bottom_sheet_container. Пока идёт быстрая отправка, родитель его
 * не рисует (ViewGroup.drawChild -> false): окно открывается, отправляет и
 * закрывается невидимо, лента и видео под ним идут как шли. Потом -- плашка
 * «Отправлено» с аватаркой.
 *
 * Хук на drawChild ставим только на время отправки и снимаем сразу после.
 */
final class Stealth {

    private Stealth() {
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static XC_MethodHook.Unhook unhook;
    private static int sheetId;
    private static Runnable timeout;

    /** Спрятать окно «Поделиться» в этой активности до end() (не дольше 5 с). */
    static void begin(Activity a) {
        if (sheetId == 0) {
            sheetId = a.getResources().getIdentifier("bottom_sheet_container", "id", Branding.ORIGINAL);
        }
        if (sheetId == 0) {
            ModuleEntry.Log.e("stealth: no sheet id", null);
            return;
        }
        if (unhook == null) {
            unhook = XposedHelpers.findAndHookMethod(ViewGroup.class, "drawChild", Canvas.class, View.class,
                    long.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (((View) param.args[1]).getId() == sheetId) {
                                param.setResult(false);
                            }
                        }
                    });
        }
        redraw(a);
        if (timeout != null) {
            MAIN.removeCallbacks(timeout);
        }
        timeout = () -> stop(a);
        MAIN.postDelayed(timeout, 5000);
    }

    /** Отправлено: ждём, пока окно уедет, показываем плашку и снова рисуем как обычно. */
    static void end(final Activity a, String text, String id, String pic) {
        if (timeout != null) {
            MAIN.removeCallbacks(timeout);
        }
        timeout = null;
        MAIN.postDelayed(() -> stop(a), 900);
        if (text != null) {
            pill(a, text, id, pic);
        }
    }

    private static void stop(Activity a) {
        if (unhook != null) {
            unhook.unhook();
            unhook = null;
        }
        redraw(a);
    }

    /** Родитель контейнера перерисовывает список детей -- иначе берёт старую запись. */
    private static void redraw(Activity a) {
        try {
            View sheet = a.findViewById(sheetId);
            if (sheet != null && sheet.getParent() instanceof View) {
                ((View) sheet.getParent()).invalidate();
            }
            a.getWindow().getDecorView().invalidate();
        } catch (Throwable ignored) {
        }
    }

    /** Плашка «Отправлено» внизу экрана с аватаркой получателя. */
    static void pill(Activity a, String text, String id, String pic) {
        final ViewGroup decor = (ViewGroup) a.getWindow().getDecorView();
        LinearLayout pill = new LinearLayout(a);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        int ph = Ui.px(a, 6);
        pill.setPadding(ph, ph, Ui.px(a, 16), ph);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Ui.night(a) ? 0xF22A2E35 : 0xF2FFFFFF);
        bg.setCornerRadius(Ui.px(a, 24));
        pill.setBackground(bg);
        pill.setElevation(Ui.px(a, 6));
        if (id != null) {
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Ui.px(a, 30), Ui.px(a, 30));
            alp.rightMargin = Ui.px(a, 10);
            pill.addView(Ui.avatar(a, 30, id, pic, text), alp);
        }
        pill.addView(Ui.text(a, text, Ui.primary(a), 14, true));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Ui.px(a, 96);
        final FrameLayout box = new FrameLayout(a);
        box.addView(pill, lp);
        decor.addView(box, new ViewGroup.LayoutParams(-1, -1));
        pill.setAlpha(0f);
        pill.setTranslationY(Ui.px(a, 16));
        pill.animate().alpha(1f).translationY(0).setDuration(200).start();
        MAIN.postDelayed(() -> pill.animate().alpha(0f).translationY(Ui.px(a, 16)).setDuration(220)
                .withEndAction(() -> decor.removeView(box)).start(), 1800);
    }
}
