package ru.lexa.igmod;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashSet;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Долгое нажатие на ник: «Скопировать ник», «Скопировать ссылку на профиль»,
 * «Поделиться ссылкой». Работает на заголовке профиля, на нике автора поста в
 * ленте и в списках людей -- это TextView с id ниже.
 */
final class NickCopy {

    private NickCopy() {
    }

    private static final String[] VIEW_IDS = {"action_bar_title", "row_feed_photo_profile_name", "username",
            "username_text", "username_textview", "username_text_view", "username_view"};
    private static Set<Integer> ids;
    private static long shownAt;
    private static final java.util.Map<View, Boolean> TARGETS = new java.util.WeakHashMap<>();

    private static Runnable pending;
    private static boolean swallow;
    private static float downX;
    private static float downY;

    /**
     * Своё долгое нажатие на ник: через 0,4 с (раньше родного таймера Instagram)
     * показываем меню и отдаём окну ACTION_CANCEL, остаток жеста съедаем.
     */
    private static void onWindowTouch(final android.app.Activity a, android.view.MotionEvent e,
                                      XC_MethodHook.MethodHookParam param) {
        switch (e.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN:
                swallow = false;
                cancelPending(a);
                final View hit = ModSettings.on(ModSettings.NICK_COPY) ? targetAt(e.getRawX(), e.getRawY()) : null;
                if (hit == null) {
                    return;
                }
                downX = e.getRawX();
                downY = e.getRawY();
                final long downTime = e.getDownTime();
                final float x = e.getX();
                final float y = e.getY();
                pending = () -> {
                    pending = null;
                    if (!onLongClick(hit)) {
                        return;
                    }
                    swallow = true;
                    android.view.MotionEvent c = android.view.MotionEvent.obtain(downTime,
                            android.os.SystemClock.uptimeMillis(), android.view.MotionEvent.ACTION_CANCEL, x, y, 0);
                    a.getWindow().superDispatchTouchEvent(c);
                    c.recycle();
                };
                a.getWindow().getDecorView().postDelayed(pending, 400);
                return;
            case android.view.MotionEvent.ACTION_MOVE:
                float slop = 12 * a.getResources().getDisplayMetrics().density;
                if (Math.abs(e.getRawX() - downX) > slop || Math.abs(e.getRawY() - downY) > slop) {
                    cancelPending(a);
                }
                break;
            case android.view.MotionEvent.ACTION_UP:
            case android.view.MotionEvent.ACTION_CANCEL:
                cancelPending(a);
                break;
            default:
                break;
        }
        if (swallow) {
            param.setResult(true);
        }
    }

    private static void cancelPending(android.app.Activity a) {
        if (pending != null) {
            a.getWindow().getDecorView().removeCallbacks(pending);
            pending = null;
        }
    }

    /** Видимая надпись-ник под точкой касания (экранные координаты). */
    private static View targetAt(float x, float y) {
        android.graphics.Rect r = new android.graphics.Rect();
        synchronized (TARGETS) {
            for (View v : TARGETS.keySet()) {
                if (v.isAttachedToWindow() && v.isShown() && v.getGlobalVisibleRect(r)) {
                    int[] loc = new int[2];
                    v.getLocationOnScreen(loc);
                    if (x >= loc[0] && x <= loc[0] + v.getWidth() && y >= loc[1] && y <= loc[1] + v.getHeight()) {
                        return v;
                    }
                }
            }
        }
        return null;
    }

    static boolean install() {
        try {
            XposedHelpers.findAndHookMethod(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    View v = (View) param.thisObject;
                    if (!(v instanceof TextView) || v.getId() == View.NO_ID) {
                        return;
                    }
                    if (ids == null) {
                        ids = new HashSet<>();
                        for (String n : VIEW_IDS) {
                            int id = v.getResources().getIdentifier(n, "id", Branding.ORIGINAL);
                            if (id != 0) {
                                ids.add(id);
                            }
                        }
                    }
                    if (ids.contains(v.getId())) {
                        v.setOnLongClickListener(NickCopy::onLongClick);
                        synchronized (TARGETS) {
                            TARGETS.put(v, Boolean.TRUE);
                        }
                    }
                }
            });
            // В ленте Instagram сам обрабатывает касание ника (открывает профиль), и до
            // самой надписи касание может не дойти -- смотрим на всё окно: долгое касание
            // в пределах видимого ника -> меню, а Instagram получает отменённое касание.
            XposedHelpers.findAndHookMethod(android.app.Activity.class, "dispatchTouchEvent",
                    android.view.MotionEvent.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            onWindowTouch((android.app.Activity) param.thisObject,
                                    (android.view.MotionEvent) param.args[0], param);
                        }
                    });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("nick: hook failed", t);
            return false;
        }
    }

    private static boolean onLongClick(View v) {
        if (!ModSettings.on(ModSettings.NICK_COPY)) {
            return false;
        }
        if (android.os.SystemClock.uptimeMillis() - shownAt < 1000) {
            return true; // меню уже показано своим таймером
        }
        final String nick = nick(((TextView) v).getText());
        if (nick == null) {
            return false;
        }
        Context host = HiddenChats.activityOf(v.getContext());
        final Context ctx = host != null ? host : v.getContext();
        final String link = "https://www.instagram.com/" + nick + "/";
        shownAt = android.os.SystemClock.uptimeMillis();
        new Ui.Sheet(ctx).title("@" + nick, null)
                .item("instagram_copy_pano_outline_24", L.t("Скопировать ник"), () -> copy(ctx, nick))
                .item("instagram_link_pano_outline_24", L.t("Скопировать ссылку на профиль"), link, false,
                        () -> copy(ctx, link))
                .item("instagram_share_android_pano_outline_24", L.t("Поделиться ссылкой"), () -> {
                    Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, link);
                    ctx.startActivity(Intent.createChooser(i, L.t("Поделиться профилем")));
                })
                .show();
        return true;
    }

    private static void copy(Context ctx, String text) {
        ((ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE))
                .setPrimaryClip(ClipData.newPlainText("instagram", text));
        Toast.makeText(ctx, L.t("Скопировано: ") + text, Toast.LENGTH_SHORT).show();
    }

    /** Ник из надписи: первое слово, если оно похоже на ник Instagram. */
    static String nick(CharSequence text) {
        if (text == null) {
            return null;
        }
        String s = text.toString().trim();
        int sp = s.indexOf(' ');
        if (sp > 0) {
            s = s.substring(0, sp);
        }
        if (s.startsWith("@")) {
            s = s.substring(1);
        }
        return s.matches("[A-Za-z0-9._]{1,30}") && s.matches(".*[A-Za-z0-9].*") ? s : null;
    }
}
