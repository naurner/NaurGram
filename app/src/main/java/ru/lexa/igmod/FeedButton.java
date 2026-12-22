package ru.lexa.igmod;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.PopupMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Кнопка «скачать» в строке кнопок поста, слева от «Сохранить».
 *
 * Кнопка «Сохранить» -- это view с id row_feed_button_save. Строка поста --
 * Litho (LithoView/ComponentHost), туда добавлять свои view нельзя. Поэтому
 * кнопки живут в оверлее: в первом FrameLayout над RecyclerView ленты, и перед
 * каждой отрисовкой ставятся рядом со своей «Сохранить» (строки переиспользуются
 * и скроллятся -- позиция пересчитывается каждый кадр).
 *
 * Пост и номер текущего слайда ищем в момент нажатия обходом в ширину от
 * строки (LithoView) и от обработчика нажатия «Сохранить».
 */
final class FeedButton {

    private FeedButton() {
    }

    private static final String TAG = "igmod-download-button";

    /** Кнопка Instagram, слева от которой ставим свою. В рилсах кнопки нет -- там пункт в «⋯». */
    private static final String ANCHOR_ID = "row_feed_button_save";
    private static int anchorId = -1;

    static boolean install() {
        try {
            XposedHelpers.findAndHookMethod(View.class, "onAttachedToWindow",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            final View v = (View) param.thisObject;
                            if (isAnchor(v)) {
                                // Не трогаем иерархию посреди её обхода -- после кадра.
                                v.post(() -> attach(v));
                            }
                        }
                    });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("button: hook failed", t);
            return false;
        }
    }

    private static boolean isAnchor(View v) {
        if (anchorId == -1) {
            Context c = v.getContext();
            anchorId = c.getResources().getIdentifier(ANCHOR_ID, "id", Branding.ORIGINAL);
        }
        return anchorId != 0 && v.getId() == anchorId;
    }

    /** «Сохранить» -> наша кнопка в оверлее. */
    private static final Map<View, ImageView> buttons = new WeakHashMap<>();
    /** Оверлеи, на которые уже повешен пересчёт позиций. */
    private static final Map<View, Boolean> watched = new WeakHashMap<>();

    private static void attach(final View save) {
        if (buttons.containsKey(save)) {
            return;
        }
        final ViewGroup overlay = overlayFor(save);
        if (overlay == null) {
            ModuleEntry.Log.e("button: no overlay container for " + save, null);
            return;
        }
        try {
            final ImageView btn = new ImageView(save.getContext());
            btn.setTag(TAG);
            btn.setContentDescription(L.t("Скачать"));
            btn.setImageDrawable(new ArrowIcon(save.getContext()));
            btn.setScaleType(ImageView.ScaleType.CENTER);
            btn.setOnClickListener(v -> onClick(save, btn));
            btn.setVisibility(View.GONE);
            int w = save.getWidth() > 0 ? save.getWidth() : dp(save, 48);
            int h = save.getHeight() > 0 ? save.getHeight() : dp(save, 48);
            overlay.addView(btn, new FrameLayout.LayoutParams(w, h, Gravity.TOP | Gravity.START));
            buttons.put(save, btn);
            watch(overlay);
        } catch (Throwable t) {
            ModuleEntry.Log.e("button: attach failed", t);
        }
    }

    /**
     * Первый FrameLayout выше списка (RecyclerView ленты / ViewPager рилсов),
     * чтобы кнопка не уезжала вместе с переиспользуемой строкой. Если списка
     * нет -- ближайший FrameLayout.
     */
    private static ViewGroup overlayFor(View save) {
        boolean pastList = false;
        ViewGroup nearest = null;
        for (ViewParent p = save.getParent(); p instanceof View; p = p.getParent()) {
            String n = p.getClass().getName();
            if (n.contains("RecyclerView") || n.contains("ViewPager")) {
                pastList = true;
            } else if (p instanceof FrameLayout && !n.startsWith("com.facebook.litho.")) {
                if (pastList) {
                    return (ViewGroup) p;
                }
                if (nearest == null) {
                    nearest = (ViewGroup) p;
                }
            }
        }
        return nearest;
    }

    /** Перед каждой отрисовкой ставит кнопки рядом с их «Сохранить». */
    private static void watch(final ViewGroup overlay) {
        if (watched.put(overlay, Boolean.TRUE) != null) {
            return;
        }
        final int[] at = new int[2];
        final int[] origin = new int[2];
        overlay.getViewTreeObserver().addOnPreDrawListener(() -> {
            boolean enabled = ModSettings.on(ModSettings.DOWNLOAD_BUTTON);
            overlay.getLocationInWindow(origin);
            for (Map.Entry<View, ImageView> e : new ArrayList<>(buttons.entrySet())) {
                View save = e.getKey();
                ImageView btn = e.getValue();
                if (btn.getParent() != overlay) {
                    continue;
                }
                if (!enabled || save == null || !save.isAttachedToWindow() || !save.isShown()) {
                    if (btn.getVisibility() != View.GONE) {
                        btn.setVisibility(View.GONE);
                    }
                    continue;
                }
                save.getLocationInWindow(at);
                float x = at[0] - origin[0] - btn.getWidth();
                float y = at[1] - origin[1];
                if (btn.getTranslationX() != x) {
                    btn.setTranslationX(x);
                }
                if (btn.getTranslationY() != y) {
                    btn.setTranslationY(y);
                }
                if (btn.getVisibility() != View.VISIBLE) {
                    btn.setVisibility(View.VISIBLE);
                }
            }
            return true;
        });
    }

    private static int dp(View v, int dp) {
        return Math.round(dp * v.getResources().getDisplayMetrics().density);
    }

    private static void onClick(View save, View btn) {
        try {
            showMenu(save, btn);
        } catch (Throwable t) {
            // Ошибка модуля не должна ронять Instagram.
            ModuleEntry.Log.e("button: click failed", t);
        }
    }

    private static void showMenu(View save, View btn) {
        Object media = null;
        int index = -1;
        for (Object root : roots(save)) {
            if (media == null) {
                media = MediaUrls.findNearest(root, MediaUrls::isMedia, 6);
            }
            if (index < 0) {
                Object state = MediaUrls.findNearest(root,
                        o -> MediaDownload.FEED_STATE_CLASS.equals(o.getClass().getName()), 6);
                index = MediaDownload.carouselIndex(state);
            }
            if (media != null && index >= 0) {
                break;
            }
        }
        if (MediaDownload.DEBUG) {
            ModuleEntry.Log.i("button: media=" + media + " index=" + index);
        }
        if (media == null) {
            ModuleEntry.Log.e("button: no Media around " + save, null);
            return;
        }
        List<MediaDownload.Item> items = MediaDownload.menuItems(media, index);
        if (items.size() == 1) {
            items.get(0).action.run();
            return;
        }
        PopupMenu menu = new PopupMenu(btn.getContext(), btn);
        for (int i = 0; i < items.size(); i++) {
            menu.getMenu().add(Menu.NONE, i, i, items.get(i).label);
        }
        menu.setOnMenuItemClickListener(mi -> {
            items.get(mi.getItemId()).action.run();
            return true;
        });
        menu.show();
    }

    /** Откуда искать пост: обработчик нажатия «Сохранить» и строка ленты (LithoView). */
    static List<Object> roots(View save) {
        List<Object> out = new ArrayList<>();
        try {
            Object info = XposedHelpers.getObjectField(save, "mListenerInfo");
            if (info != null) {
                Object l = XposedHelpers.getObjectField(info, "mOnClickListener");
                if (l != null) {
                    out.add(l);
                }
            }
        } catch (Throwable ignored) {
        }
        for (ViewParent p = save.getParent(); p instanceof View; p = p.getParent()) {
            View v = (View) p;
            out.add(v);
            // Не-Litho экраны (рилсы) держат привязанный элемент в тегах view.
            if (v.getTag() != null) {
                out.add(v.getTag());
            }
            try {
                Object keyed = XposedHelpers.getObjectField(v, "mKeyedTags");
                if (keyed instanceof android.util.SparseArray) {
                    android.util.SparseArray<?> arr = (android.util.SparseArray<?>) keyed;
                    for (int i = 0; i < arr.size(); i++) {
                        out.add(arr.valueAt(i));
                    }
                }
            } catch (Throwable ignored) {
            }
            if (p.getClass().getName().endsWith("LithoView")) {
                break;
            }
        }
        return out;
    }

    /** Стрелка вниз над полочкой, цветом как у остальных иконок (светлая/тёмная тема). */
    private static final class ArrowIcon extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int size;

        ArrowIcon(Context c) {
            float d = c.getResources().getDisplayMetrics().density;
            size = Math.round(24 * d);
            boolean night = (c.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            paint.setColor(night ? 0xFFF5F5F5 : 0xFF0C1014);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * d);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height());
            float x = b.exactCenterX();
            float top = b.exactCenterY() - s * 0.38f;
            float bottom = b.exactCenterY() + s * 0.38f;
            Path path = new Path();
            path.moveTo(x, top);
            path.lineTo(x, bottom - s * 0.22f);
            path.moveTo(x - s * 0.22f, bottom - s * 0.44f);
            path.lineTo(x, bottom - s * 0.22f);
            path.lineTo(x + s * 0.22f, bottom - s * 0.44f);
            path.moveTo(x - s * 0.34f, bottom);
            path.lineTo(x + s * 0.34f, bottom);
            canvas.drawPath(path, paint);
        }

        @Override
        public int getIntrinsicWidth() {
            return size;
        }

        @Override
        public int getIntrinsicHeight() {
            return size;
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
            paint.setColorFilter(cf);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
