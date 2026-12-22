package ru.lexa.igmod;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONObject;

/**
 * Веер аватарок над самолётиком, как в старом Instagram: удерживаете «Поделиться» --
 * над пальцем дугой появляются частые контакты; ведёте палец на аватарку, она
 * растёт и над ней имя; отпускаете -- отправлено. Отпустили мимо -- веер остаётся,
 * можно нажать на аватарку; нажатие мимо закрывает.
 *
 * Рисуем сами поверх окна активности; касания забирает QuickShare из
 * Activity.dispatchTouchEvent, пока веер открыт.
 */
final class ShareFan extends View {

    interface Pick {
        void picked(JSONObject contact);
    }

    /** Последний кружок веера -- «закрепить контакты». */
    static final String PINS_ID = "__pins";

    private final List<JSONObject> contacts;
    private final Pick pick;
    private final float cx;
    private final float cy;
    private final float[] ax;
    private final float[] ay;
    private final float dp;
    private final Paint dim = new Paint();
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint img = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint placeholder = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint letter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubble = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubbleText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint origin = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float progress;
    private int hovered = -1;
    private boolean firstGesture = true;
    private boolean closing;

    /** Показывает веер в активности; cx, cy -- центр кнопки в координатах экрана. */
    static ShareFan show(Activity a, List<JSONObject> contacts, float cx, float cy, Pick pick) {
        ViewGroup decor = (ViewGroup) a.getWindow().getDecorView();
        int[] at = new int[2];
        decor.getLocationOnScreen(at);
        ShareFan f = new ShareFan(a, contacts, cx - at[0], cy - at[1], decor.getWidth(), decor.getHeight(), pick);
        decor.addView(f, new ViewGroup.LayoutParams(-1, -1));
        f.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        ValueAnimator an = ValueAnimator.ofFloat(0f, 1f).setDuration(220);
        an.setInterpolator(new OvershootInterpolator(1.4f));
        an.addUpdateListener(v -> {
            f.progress = (Float) v.getAnimatedValue();
            f.invalidate();
        });
        an.start();
        return f;
    }

    private ShareFan(Context c, List<JSONObject> contacts, float cx, float cy, int w, int h, Pick pick) {
        super(c);
        this.contacts = contacts;
        this.pick = pick;
        this.cx = cx;
        this.cy = cy;
        dp = c.getResources().getDisplayMetrics().density;
        int n = contacts.size();
        ax = new float[n];
        ay = new float[n];
        // Дуга вокруг пальца. До 5 кружков -- одна дуга; больше -- две: ближняя
        // (первые, обычно закреплённые) и внешняя. Расстояние между соседями --
        // не меньше 68dp, чтобы увеличенный под пальцем кружок никого не задевал.
        float[] rad = new float[n];
        double[] off = new double[n];
        int inner = n <= 5 ? n : Math.min(4, n / 2);
        placeRow(rad, off, 0, inner, 100 * dp);
        placeRow(rad, off, inner, n - inner, 172 * dp);
        float outer = n > inner ? 172 * dp : 100 * dp;
        // Направление: к середине экрана; перебираем повороты и берём тот, где
        // все кружки целиком на экране (или вылезают меньше всего).
        double pref = cx > w * 0.7f ? -135 : cx < w * 0.3f ? -45 : -90;
        if (cy < outer + 80 * dp) {
            pref = -pref; // кнопка у верха -- веер вниз
        }
        float margin = 34 * dp;
        double best = pref;
        float bestOver = Float.MAX_VALUE;
        for (int k = 0; k <= 36; k++) {
            double b = pref + (k % 2 == 0 ? 1 : -1) * ((k + 1) / 2) * 10;
            float over = 0;
            for (int i = 0; i < n; i++) {
                double ang = Math.toRadians(b + off[i]);
                float x = (float) (cx + rad[i] * Math.cos(ang));
                float y = (float) (cy + rad[i] * Math.sin(ang));
                over += Math.max(0, margin - x) + Math.max(0, x - (w - margin))
                        + Math.max(0, 80 * dp - y) + Math.max(0, y - (h - 72 * dp));
            }
            if (over < bestOver - 0.5f) {
                bestOver = over;
                best = b;
                if (over == 0) {
                    break;
                }
            }
        }
        for (int i = 0; i < n; i++) {
            double ang = Math.toRadians(best + off[i]);
            ax[i] = (float) (cx + rad[i] * Math.cos(ang));
            ay[i] = (float) (cy + rad[i] * Math.sin(ang));
            ax[i] = Math.max(34 * dp, Math.min(w - 34 * dp, ax[i]));
            ay[i] = Math.max(80 * dp, Math.min(h - 72 * dp, ay[i]));
        }
        dim.setColor(0x80000000);
        ring.setColor(0xFFFFFFFF);
        placeholder.setColor(0xFF5B6168);
        letter.setColor(0xFFFFFFFF);
        letter.setTextAlign(Paint.Align.CENTER);
        letter.setFakeBoldText(true);
        bubble.setColor(0xFFFFFFFF);
        bubbleText.setColor(0xFF000000);
        bubbleText.setTextSize(14 * dp);
        bubbleText.setTextAlign(Paint.Align.CENTER);
        bubbleText.setFakeBoldText(true);
        origin.setColor(0x33FFFFFF);
        for (JSONObject o : contacts) {
            if (PINS_ID.equals(o.optString("id"))) {
                continue;
            }
            load(o.optString("id"), o.optString("pic"));
            if (o.optBoolean("vpic")) {
                load(o.optString("id") + "#v", null);
            }
            if (o.optBoolean("group") && !o.optString("pic2").isEmpty()) {
                load(o.optString("id") + "#2", o.optString("pic2"));
            }
        }
    }

    /** Ряд из count кружков на радиусе r, по центру дуги, соседи в 68dp друг от друга. */
    private void placeRow(float[] rad, double[] off, int from, int count, float r) {
        // хорда между соседями = 68dp
        double step = Math.min(40, Math.toDegrees(2 * Math.asin(Math.min(1, 34 * dp / r))));
        for (int i = 0; i < count; i++) {
            rad[from + i] = r;
            off[from + i] = (i - (count - 1) / 2.0) * step;
        }
    }

    /** Круглая картинка с белой обводкой; без картинки -- серый круг с буквой. */
    private void face(Canvas c, Bitmap b, String name, float x, float y, float r, float stroke) {
        c.drawCircle(x, y, r + stroke, ring);
        if (b != null) {
            BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            float s = 2 * r / Math.min(b.getWidth(), b.getHeight());
            m.setScale(s, s);
            m.postTranslate(x - b.getWidth() * s / 2, y - b.getHeight() * s / 2);
            sh.setLocalMatrix(m);
            img.setShader(sh);
            c.drawCircle(x, y, r, img);
        } else {
            c.drawCircle(x, y, r, placeholder);
            letter.setTextSize(r);
            String l = name.isEmpty() ? "?"
                    : name.substring(name.startsWith("@") && name.length() > 1 ? 1 : 0).substring(0, 1).toUpperCase();
            c.drawText(l, x, y + r / 3, letter);
        }
    }

    // ---------- рисование ----------

    @Override
    protected void onDraw(Canvas c) {
        float p = Math.max(0f, progress);
        dim.setAlpha((int) (0x80 * Math.min(1f, p)));
        c.drawPaint(dim);
        c.drawCircle(cx, cy, 30 * dp * Math.min(1f, p), origin);
        for (int i = 0; i < contacts.size(); i++) {
            float x = cx + (ax[i] - cx) * p;
            float y = cy + (ay[i] - cy) * p;
            float r = (i == hovered ? 34 : 26) * dp * Math.min(1f, p);
            if (i == hovered) {
                y -= 10 * dp;
            }
            JSONObject o = contacts.get(i);
            String id = o.optString("id");
            if (PINS_ID.equals(id)) {
                c.drawCircle(x, y, r + 2.5f * dp, ring);
                c.drawCircle(x, y, r, placeholder);
                letter.setTextSize(r * 0.8f);
                c.drawText("📌", x, y + r / 3, letter);
            } else if (o.optBoolean("vpic") && Avatars.cached(id + "#v") != null) {
                // Как Instagram рисует эту группу в «Поделиться» (фото группы или пара участников).
                face(c, Avatars.cached(id + "#v"), shortName(o), x, y, r, 2.5f * dp);
            } else if (o.optBoolean("group") && !o.optString("pic2").isEmpty()) {
                // Группа: две аватарки внахлёст, как в списке чатов.
                float sr = r * 0.66f;
                c.drawCircle(x, y, r + 2.5f * dp, origin);
                face(c, Avatars.cached(id + "#2"), shortName(o), x + r * 0.32f, y - r * 0.32f, sr, 0);
                face(c, Avatars.cached(id), shortName(o), x - r * 0.32f, y + r * 0.32f, sr, 2f * dp);
            } else {
                face(c, Avatars.cached(id), shortName(o), x, y, r, 2.5f * dp);
            }
            if (contacts.get(i).optBoolean("pinned") && r > 10 * dp) {
                c.drawText("📌", x + r * 0.7f, y - r * 0.6f, bubbleText);
            }
            if (i == hovered && p >= 0.99f) {
                drawBubble(c, shortName(contacts.get(i)), x, y - r - 12 * dp);
            }
        }
    }

    private void drawBubble(Canvas c, String text, float x, float bottom) {
        float tw = bubbleText.measureText(text);
        float pad = 12 * dp;
        float h = 30 * dp;
        float left = Math.max(8 * dp, Math.min(getWidth() - 8 * dp - tw - 2 * pad, x - tw / 2 - pad));
        RectF r = new RectF(left, bottom - h, left + tw + 2 * pad, bottom);
        c.drawRoundRect(r, h / 2, h / 2, bubble);
        c.drawText(text, r.centerX(), r.centerY() + bubbleText.getTextSize() / 3, bubbleText);
    }

    /** Имя без «(@ник)», если имя есть. */
    static String shortName(JSONObject o) {
        String n = o.optString("name", "?");
        int k = n.indexOf(" (@");
        return k > 0 ? n.substring(0, k) : n;
    }

    // ---------- касания ----------

    /** Касание окна, пока веер открыт (экранные координаты). */
    void touch(MotionEvent e) {
        if (closing) {
            return;
        }
        int[] at = new int[2];
        getLocationOnScreen(at);
        float x = e.getRawX() - at[0];
        float y = e.getRawY() - at[1];
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                firstGesture = false;
                hover(hit(x, y));
                break;
            case MotionEvent.ACTION_MOVE:
                hover(hit(x, y));
                break;
            case MotionEvent.ACTION_UP:
                int i = hit(x, y);
                if (i >= 0) {
                    JSONObject o = contacts.get(i);
                    close();
                    pick.picked(o);
                } else if (!firstGesture) {
                    close();
                } else {
                    firstGesture = false; // отпустили мимо -- ждём нажатия
                    hover(-1);
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                close();
                break;
            default:
                break;
        }
    }

    private int hit(float x, float y) {
        int best = -1;
        float bestD = 44 * dp;
        for (int i = 0; i < ax.length; i++) {
            float d = (float) Math.hypot(x - ax[i], y - ay[i]);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    private void hover(int i) {
        if (i != hovered) {
            hovered = i;
            if (i >= 0) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            invalidate();
        }
    }

    boolean isClosing() {
        return closing;
    }

    void close() {
        if (closing) {
            return;
        }
        closing = true;
        ValueAnimator an = ValueAnimator.ofFloat(progress, 0f).setDuration(140);
        an.addUpdateListener(v -> {
            progress = (Float) v.getAnimatedValue();
            invalidate();
        });
        an.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (getParent() instanceof ViewGroup) {
                    ((ViewGroup) getParent()).removeView(ShareFan.this);
                }
            }
        });
        an.start();
    }

    // ---------- аватарки ----------

    private void load(final String id, final String url) {
        Avatars.load(getContext(), id, url, bmp -> invalidate());
    }
}
