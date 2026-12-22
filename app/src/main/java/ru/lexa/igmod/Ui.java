package ru.lexa.igmod;

import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Окна мода в стиле Instagram: шторка снизу со скруглёнными углами, ручка,
 * шапка (аватарка, заголовок, подзаголовок), строки с иконками Instagram.
 * Цвета -- по тёмной/светлой теме приложения.
 */
final class Ui {

    private Ui() {
    }

    static final int ACCENT = 0xFF4A5DF9;
    static final int DANGER = 0xFFED4956;

    static boolean night(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    static int bg(Context c) {
        return night(c) ? 0xFF1C1F24 : 0xFFFFFFFF;
    }

    static int primary(Context c) {
        return night(c) ? 0xFFF5F5F5 : 0xFF0C1014;
    }

    static int secondary(Context c) {
        return night(c) ? 0xFFA8A8A8 : 0xFF737373;
    }

    static int field(Context c) {
        return night(c) ? 0xFF2A2E35 : 0xFFEFEFEF;
    }

    static int px(Context c, float dp) {
        return Math.round(dp * c.getResources().getDisplayMetrics().density);
    }

    static Drawable icon(Context c, String name, int tint) {
        int id = c.getResources().getIdentifier(name, "drawable", Branding.ORIGINAL);
        if (id == 0) {
            return null;
        }
        try {
            Drawable d = c.getDrawable(id);
            if (d != null) {
                d = d.mutate();
                d.setTint(tint);
            }
            return d;
        } catch (Throwable t) {
            return null;
        }
    }

    static Drawable ripple(Context c, float radiusDp) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(px(c, radiusDp));
        return new RippleDrawable(ColorStateList.valueOf(night(c) ? 0x22FFFFFF : 0x1A000000), null, mask);
    }

    static TextView text(Context c, CharSequence s, int color, float sp, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) {
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        return t;
    }

    /** Круглая аватарка; пока картинки нет -- серый круг с буквой. */
    static ImageView avatar(Context c, int sizeDp, String id, String url, String name) {
        final ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setClipToOutline(true);
        GradientDrawable round = new GradientDrawable();
        round.setShape(GradientDrawable.OVAL);
        round.setColor(night(c) ? 0xFF3A3F47 : 0xFFDBDBDB);
        iv.setBackground(round);
        iv.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });
        Bitmap b = Avatars.cached(id);
        if (b != null) {
            iv.setImageBitmap(b);
        } else {
            iv.setImageDrawable(new LetterDrawable(name, px(c, sizeDp)));
            Avatars.load(c, id, url, bmp -> iv.setImageBitmap(bmp));
        }
        return iv;
    }

    private static final class LetterDrawable extends Drawable {
        private final String letter;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        LetterDrawable(String name, int size) {
            String n = name == null ? "" : name.replace("@", "").trim();
            letter = n.isEmpty() ? "?" : n.substring(0, 1).toUpperCase();
            p.setColor(0xFFFFFFFF);
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
            p.setTextSize(size * 0.42f);
            p.setFakeBoldText(true);
        }

        @Override
        public void draw(android.graphics.Canvas c) {
            android.graphics.Rect r = getBounds();
            c.drawText(letter, r.exactCenterX(), r.exactCenterY() + p.getTextSize() / 3, p);
        }

        @Override
        public void setAlpha(int a) {
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter f) {
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    // ---------- шторка ----------

    static final class Sheet {
        final Context ctx;
        final Dialog dialog;
        final LinearLayout root;
        final LinearLayout body;

        Sheet(Context ctx) {
            this.ctx = ctx;
            dialog = new Dialog(ctx);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(bg(ctx));
            float r = px(ctx, 20);
            shape.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            root.setBackground(shape);
            root.setPadding(0, px(ctx, 10), 0, px(ctx, 18));
            View handle = new View(ctx);
            GradientDrawable hs = new GradientDrawable();
            hs.setColor(secondary(ctx));
            hs.setCornerRadius(px(ctx, 2));
            handle.setBackground(hs);
            handle.setAlpha(0.5f);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(px(ctx, 40), px(ctx, 4));
            hlp.gravity = Gravity.CENTER_HORIZONTAL;
            hlp.bottomMargin = px(ctx, 12);
            root.addView(handle, hlp);
            body = new LinearLayout(ctx);
            body.setOrientation(LinearLayout.VERTICAL);
            // Не выше 70% экрана -- чтобы кнопка внизу всегда была видна.
            final int maxH = (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.7f);
            ScrollView scroll = new ScrollView(ctx) {
                @Override
                protected void onMeasure(int w, int h) {
                    super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST));
                }
            };
            scroll.setVerticalScrollBarEnabled(false);
            scroll.addView(body);
            root.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        }

        /** Заголовок по центру. */
        Sheet title(String title, String subtitle) {
            TextView t = text(ctx, title, primary(ctx), 17, true);
            t.setGravity(Gravity.CENTER_HORIZONTAL);
            t.setPadding(px(ctx, 20), 0, px(ctx, 20), 0);
            root.addView(t, 1);
            int last = 1;
            if (subtitle != null) {
                TextView s = text(ctx, subtitle, secondary(ctx), 13, false);
                s.setGravity(Gravity.CENTER_HORIZONTAL);
                s.setPadding(px(ctx, 24), px(ctx, 3), px(ctx, 24), 0);
                root.addView(s, 2);
                last = 2;
            }
            divider(root, last, 12);
            return this;
        }

        /** Шапка: аватарка слева, имя и подпись. */
        Sheet person(String id, String url, String name, String sub) {
            LinearLayout line = new LinearLayout(ctx);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(px(ctx, 20), px(ctx, 2), px(ctx, 20), px(ctx, 12));
            line.addView(avatar(ctx, 44, id, url, name), new LinearLayout.LayoutParams(px(ctx, 44), px(ctx, 44)));
            LinearLayout texts = new LinearLayout(ctx);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(px(ctx, 12), 0, 0, 0);
            TextView n = text(ctx, name, primary(ctx), 16, true);
            n.setSingleLine(true);
            n.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(n);
            if (sub != null) {
                texts.addView(text(ctx, sub, secondary(ctx), 13, false));
            }
            line.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
            root.addView(line, 1);
            divider(root, 1, 0);
            return this;
        }

        private void divider(LinearLayout into, int index, int topDp) {
            View d = new View(ctx);
            d.setBackgroundColor(night(ctx) ? 0x1FFFFFFF : 0x1F000000);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, px(ctx, 0.5f)));
            lp.topMargin = px(ctx, topDp);
            lp.bottomMargin = px(ctx, 6);
            into.addView(d, Math.min(index + 1, into.getChildCount()), lp);
        }

        Sheet item(String icon, String label, Runnable action) {
            return item(icon, label, null, false, action);
        }

        Sheet item(String icon, String label, String hint, boolean danger, final Runnable action) {
            LinearLayout line = new LinearLayout(ctx);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(px(ctx, 20), px(ctx, 13), px(ctx, 20), px(ctx, 13));
            line.setBackground(ripple(ctx, 0));
            int color = danger ? DANGER : primary(ctx);
            ImageView iv = new ImageView(ctx);
            Drawable d = icon != null ? icon(ctx, icon, color) : null;
            if (d != null) {
                iv.setImageDrawable(d);
            }
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(px(ctx, 24), px(ctx, 24));
            ilp.rightMargin = px(ctx, 16);
            line.addView(iv, ilp);
            LinearLayout texts = new LinearLayout(ctx);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.addView(text(ctx, label, color, 16, false));
            if (hint != null) {
                texts.addView(text(ctx, hint, secondary(ctx), 13, false));
            }
            line.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
            line.setOnClickListener(v -> {
                dialog.dismiss();
                if (action != null) {
                    action.run();
                }
            });
            body.addView(line);
            return this;
        }

        Sheet view(View v) {
            body.addView(v);
            return this;
        }

        /** Большая синяя кнопка внизу. */
        Sheet button(String label, final Runnable action) {
            TextView b = text(ctx, label, 0xFFFFFFFF, 15, true);
            b.setGravity(Gravity.CENTER);
            GradientDrawable g = new GradientDrawable();
            g.setColor(ACCENT);
            g.setCornerRadius(px(ctx, 12));
            b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), g, null));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, px(ctx, 46));
            lp.setMargins(px(ctx, 20), px(ctx, 14), px(ctx, 20), 0);
            b.setOnClickListener(v -> action.run());
            root.addView(b, lp);
            return this;
        }

        Dialog show() {
            dialog.setContentView(root);
            Window w = dialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(0));
                w.setGravity(Gravity.BOTTOM);
                w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                w.setWindowAnimations(android.R.style.Animation_InputMethod);
                w.setDimAmount(0.5f);
            }
            dialog.show();
            return dialog;
        }
    }

    // ---------- готовые окна ----------

    /** Сообщение с заголовком и кнопкой «Понятно». */
    static void message(Context c, String title, CharSequence text) {
        Sheet s = new Sheet(c).title(title, null);
        TextView t = text(c, text, primary(c), 15, false);
        t.setPadding(px(c, 24), px(c, 4), px(c, 24), px(c, 4));
        t.setTextIsSelectable(true);
        s.view(t);
        final Dialog[] d = new Dialog[1];
        s.button(L.t("Понятно"), () -> d[0].dismiss());
        d[0] = s.show();
    }

    interface Input {
        void done(String value);
    }

    /** Поле для PIN-кода. */
    static void pin(final Context c, String title, String subtitle, final Input then) {
        final Sheet s = new Sheet(c).title(title, subtitle);
        final EditText in = new EditText(c);
        in.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        in.setGravity(Gravity.CENTER);
        in.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        in.setLetterSpacing(0.4f);
        in.setTextColor(primary(c));
        in.setHintTextColor(secondary(c));
        in.setHint("••••");
        GradientDrawable g = new GradientDrawable();
        g.setColor(field(c));
        g.setCornerRadius(px(c, 12));
        in.setBackground(g);
        in.setPadding(px(c, 16), px(c, 12), px(c, 16), px(c, 12));
        LinearLayout wrap = new LinearLayout(c);
        wrap.setPadding(px(c, 20), px(c, 8), px(c, 20), 0);
        wrap.addView(in, new LinearLayout.LayoutParams(-1, -2));
        s.view(wrap);
        final Dialog[] d = new Dialog[1];
        s.button(L.t("Готово"), () -> {
            d[0].dismiss();
            then.done(in.getText().toString());
        });
        d[0] = s.show();
        Window w = d[0].getWindow();
        if (w != null) {
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        in.requestFocus();
        in.postDelayed(() -> ((InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE))
                .showSoftInput(in, InputMethodManager.SHOW_IMPLICIT), 200);
    }
}
