package ru.lexa.igmod;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Аватарка в полном размере. Долгое нажатие на аватарку в профиле Instagram
 * сам открывает её крупно, но обрезанной кругом (view expanded_profile_pic).
 * Нажатие на этот круг открывает наш просмотр: целиком, в самом большом
 * размере, внизу -- «Скачать».
 *
 * Делаем круг кликабельным при появлении и перехватываем View.performClick():
 * так не важно, какой обработчик Instagram повесит на него позже.
 * Пользователь (com.instagram.user.model.User) ищется обходом от view; сам круг
 * показывает только версию 150 px, полноразмерную отдаёт User (см. MediaUrls.profilePic).
 */
final class AvatarViewer {

    private AvatarViewer() {
    }

    private static final String[] AVATAR_IDS = {"expanded_profile_pic"};
    private static int[] avatarIds;

    /** Обходим и User-/Profile-классы: пользователь лежит за ними. */
    private static final String[] NO_SKIP = {"Session", "Cache"};

    static boolean install() {
        try {
            XposedHelpers.findAndHookMethod(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    View v = (View) param.thisObject;
                    if (isAvatar(v)) {
                        v.setClickable(true);
                    }
                }
            });
            XposedHelpers.findAndHookMethod(View.class, "performClick", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    View v = (View) param.thisObject;
                    if (!isAvatar(v) || !ModSettings.on(ModSettings.AVATAR)) {
                        return;
                    }
                    param.setResult(true);
                    try {
                        show(v);
                    } catch (Throwable t) {
                        ModuleEntry.Log.e("avatar: failed", t);
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("avatar: hook failed", t);
            return false;
        }
    }

    private static boolean isAvatar(View v) {
        int id = v.getId();
        if (id == View.NO_ID) {
            return false;
        }
        if (avatarIds == null) {
            Context c = v.getContext();
            int[] ids = new int[AVATAR_IDS.length];
            for (int i = 0; i < ids.length; i++) {
                ids[i] = c.getResources().getIdentifier(AVATAR_IDS[i], "id", Branding.ORIGINAL);
            }
            avatarIds = ids;
        }
        for (int a : avatarIds) {
            if (a != 0 && a == id) {
                return true;
            }
        }
        return false;
    }

    static Object findUser(View v) {
        for (Object root : roots(v)) {
            Object user = MediaUrls.findNearest(root,
                    o -> MediaUrls.USER_CLASS.equals(o.getClass().getName()), 6, NO_SKIP);
            if (user != null) {
                return user;
            }
        }
        return null;
    }

    private static void show(View avatar) {
        Object user = findUser(avatar);
        // Сам круг держит ссылку на свою картинку (150 px) -- на крайний случай.
        MediaUrls.Url found = user != null ? MediaUrls.profilePic(user) : null;
        final MediaUrls.Url pic = found != null ? found : MediaUrls.profilePic(avatar);
        if (pic == null) {
            ModuleEntry.Log.e("avatar: no picture URL near " + avatar, null);
            return;
        }

        Context ctx = avatar.getContext();
        final Dialog dialog = new Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout root = new FrameLayout(ctx);
        root.setBackgroundColor(Color.BLACK);

        final ImageView image = new ImageView(ctx);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setOnClickListener(v -> dialog.dismiss());
        root.addView(image, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final TextView status = new TextView(ctx);
        status.setText(L.t("Загрузка…"));
        status.setTextColor(Color.LTGRAY);
        root.addView(status, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        TextView save = new TextView(ctx);
        save.setText(L.t("Скачать"));
        save.setTextColor(Color.WHITE);
        save.setTextSize(17);
        int pad = Math.round(16 * ctx.getResources().getDisplayMetrics().density);
        save.setPadding(pad * 2, pad, pad * 2, pad);
        save.setOnClickListener(v -> {
            MediaDownload.download(Collections.singletonList(pic), null);
            dialog.dismiss();
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = pad * 3;
        root.addView(save, lp);

        dialog.setContentView(root);
        dialog.show();

        new Thread(() -> {
            Bitmap bmp = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(pic.url).openConnection();
                try (InputStream in = c.getInputStream()) {
                    bmp = BitmapFactory.decodeStream(in);
                } finally {
                    c.disconnect();
                }
            } catch (Throwable t) {
                ModuleEntry.Log.e("avatar: load failed", t);
            }
            final Bitmap result = bmp;
            image.post(() -> {
                if (result != null) {
                    image.setImageBitmap(result);
                    status.setVisibility(View.GONE);
                } else {
                    status.setText(L.t("Не удалось загрузить"));
                }
            });
        }, "igmod-avatar").start();
    }

    /** Откуда искать пользователя: обработчик нажатия, предки view и их теги. */
    private static List<Object> roots(View v) {
        List<Object> out = new ArrayList<>();
        try {
            Object info = XposedHelpers.getObjectField(v, "mListenerInfo");
            if (info != null) {
                Object l = XposedHelpers.getObjectField(info, "mOnClickListener");
                if (l != null) {
                    out.add(l);
                }
            }
        } catch (Throwable ignored) {
        }
        for (ViewParent p = v.getParent(); p instanceof View; p = p.getParent()) {
            View pv = (View) p;
            if (pv.getTag() != null) {
                out.add(pv.getTag());
            }
            try {
                Object l = XposedHelpers.getObjectField(
                        XposedHelpers.getObjectField(pv, "mListenerInfo"), "mOnClickListener");
                if (l != null) {
                    out.add(l);
                }
            } catch (Throwable ignored) {
            }
        }
        out.add(v.getContext());
        return out;
    }
}
