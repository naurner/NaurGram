package ru.lexa.igmod;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Комментарии и профиль: «Копировать» и «Скачать» (фото/GIF) в меню комментария, копирование описания
 * профиля долгим нажатием, метка «Подписан(-а) на вас».
 *
 * Имена под 453:
 *   меню комментария -- X.0IGm.A04(фрагмент, X.0IkW, .., List, float): X.0IkW --
 *     состояние комментария, текст в A08 (X.0AJg, как у подписи поста, Dom()).
 *     Пункты -- X.0dzy(иконка-слева, иконка, X.0ulO обработчик, цвет, текст, ...),
 *     список уходит в X.0G37.A09(List). X.0ulO: FGV() -- нажатие, C3d() -- закрыть меню.
 *   данные пользователя -- X.02af (XDTUserDict): A70 -- biography, A2H -- followed_by,
 *     A1A -- friendship_status (RelationshipInfoDict, словарь ключей через Hhj()).
 */
final class ProfileExtras {

    private ProfileExtras() {
    }

    private static final String COMMENT_MENU = V.c("X.0IGm");
    private static final String POPUP = V.c("X.0G37");
    private static final String POPUP_ITEM = V.c("X.0dzy");
    private static final String POPUP_LISTENER = V.c("X.0ulO");
    private static final String USER_DATA = V.c("X.02af");
    private static final String BIO = V.f("X.02af", "A70");
    private static final String FOLLOWED_BY = V.f("X.02af", "A2H");
    private static final String RELATIONSHIP = V.f("X.02af", "A1A");
    private static final String BIO_VIEW = "profile_user_info_compose_view";
    private static final String TITLE_VIEW = "action_bar_title";
    private static final String LABEL_TAG = "igmod-follows-you";
    /** Обходим и User-/Profile-классы: пользователь лежит за ними. */
    private static final String[] NO_SKIP = {"Session", "Cache"};

    private static final ThreadLocal<String> menuComment = new ThreadLocal<>();

    static boolean install(ClassLoader loader) {
        boolean comments = installCommentCopy(loader);
        boolean bio = installBio();
        return comments | bio;
    }

    // ---------- комментарии ----------

    private static boolean installCommentCopy(ClassLoader loader) {
        try {
            final Class<?> itemClass = XposedHelpers.findClass(POPUP_ITEM, loader);
            final Class<?> listener = XposedHelpers.findClass(POPUP_LISTENER, loader);
            final Constructor<?> newItem = itemClass.getDeclaredConstructors()[0];
            XposedBridge.hookAllMethods(XposedHelpers.findClass(COMMENT_MENU, loader), "A04", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args.length > 1 && ModSettings.on(ModSettings.COPY_TEXT)) {
                        menuComment.set(commentText(param.args[1]));
                    }
                    if (param.args.length > 1 && ModSettings.on(ModSettings.DOWNLOAD)) {
                        List<MediaUrls.Url> urls = commentMedia(param.args[1]);
                        if (!urls.isEmpty()) {
                            menuMedia.set(urls);
                        }
                    }
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    menuComment.remove();
                    menuMedia.remove();
                }
            });
            XposedBridge.hookAllMethods(XposedHelpers.findClass(POPUP, loader), V.m("X.0G37", "A09"), new XC_MethodHook() {
                @Override
                @SuppressWarnings("unchecked")
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    if (!(param.args[0] instanceof List)) {
                        return;
                    }
                    List<Object> items = (List<Object>) param.args[0];
                    final List<MediaUrls.Url> urls = menuMedia.get();
                    if (urls != null) {
                        items.add(0, menuItem(newItem, "instagram_download_pano_outline_24",
                                listener(loader, listener, () -> MediaDownload.download(urls, null)), "Скачать"));
                    }
                    final String text = menuComment.get();
                    if (text != null && !text.isEmpty()) {
                        items.add(0, menuItem(newItem, "instagram_copy_pano_outline_24",
                                listener(loader, listener, () -> MediaDownload.copy(text)), "Копировать"));
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("comments: copy setup failed", t);
            return false;
        }
    }

    /** Пункт меню: (Drawable, Drawable, listener, Integer, String, String, boolean x6 в 453 или x4 в 460). */
    private static Object menuItem(Constructor<?> newItem, String icon, Object listener, String label) throws Exception {
        Object[] args = new Object[newItem.getParameterTypes().length];
        java.util.Arrays.fill(args, 6, args.length, false);
        args[1] = icon(icon);
        args[2] = listener;
        args[4] = L.t(label);
        args[8] = true;
        return newItem.newInstance(args);
    }

    /** Обработчик пункта меню (X.0ulO): FGV() -- нажатие, C3d() -- закрыть меню. */
    private static Object listener(ClassLoader loader, Class<?> type, Runnable action) {
        return Proxy.newProxyInstance(loader, new Class<?>[]{type},
                (proxy, m, a) -> {
                    if (m.getName().equals(V.m("X.0ulO", "FGV"))) {
                        action.run();
                        return null;
                    }
                    if (m.getName().equals(V.m("X.0ulO", "C3d"))) {
                        return true;
                    }
                    switch (m.getName()) {
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == a[0];
                        default:
                            return m.getReturnType() == boolean.class ? false : null;
                    }
                });
    }

    private static Drawable icon(String name) {
        Context ctx = (Context) XposedHelpers.callStaticMethod(
                XposedHelpers.findClass("android.app.ActivityThread", null), "currentApplication");
        int id = ctx.getResources().getIdentifier(name, "drawable", Branding.ORIGINAL);
        return id != 0 ? ctx.getDrawable(id) : null;
    }

    /**
     * Фото или GIF, прикреплённые к комментарию. У фото-комментария внутри
     * лежит обычный Media, у GIF -- схема CommentGiphyMedia*, ссылка у неё
     * за геттером getUrl(). Pando-схемы держат данные за геттерами, поэтому
     * кроме полей зовём и геттеры, которые возвращают Media или такие схемы.
     */
    private static final ThreadLocal<List<MediaUrls.Url>> menuMedia = new ThreadLocal<>();

    private static List<MediaUrls.Url> commentMedia(Object state) {
        List<MediaUrls.Url> out = new java.util.ArrayList<>();
        try {
            java.util.IdentityHashMap<Object, Boolean> seen = new java.util.IdentityHashMap<>();
            java.util.ArrayDeque<Object[]> queue = new java.util.ArrayDeque<>();
            queue.add(new Object[]{state, 0});
            while (!queue.isEmpty() && seen.size() < 400) {
                Object[] e = queue.poll();
                Object o = e[0];
                int depth = (Integer) e[1];
                if (o == null || seen.put(o, Boolean.TRUE) != null) {
                    continue;
                }
                String name = o.getClass().getName();
                if (MediaUrls.isMedia(o)) {
                    out.addAll(MediaUrls.extract(o));
                    if (!out.isEmpty()) {
                        return out;
                    }
                    continue;
                }
                if (name.contains("Giphy")) {
                    String url = giphyUrl(o);
                    if (url != null) {
                        out.add(new MediaUrls.Url(url, 0, false));
                        return out;
                    }
                }
                if (o instanceof java.util.Collection) {
                    for (Object it : (java.util.Collection<?>) o) {
                        queue.add(new Object[]{it, depth + 1});
                    }
                    continue;
                }
                if (depth >= 5 || !(name.startsWith("X.") || name.startsWith("com.instagram."))
                        || MediaUrls.skipped(name, new String[]{"User", "Session", "Cache"})) {
                    continue;
                }
                for (Class<?> k = o.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
                    for (Field f : k.getDeclaredFields()) {
                        Class<?> t = f.getType();
                        if (Modifier.isStatic(f.getModifiers()) || t.isPrimitive() || t == String.class
                                || View.class.isAssignableFrom(t) || Context.class.isAssignableFrom(t)) {
                            continue;
                        }
                        try {
                            f.setAccessible(true);
                            queue.add(new Object[]{f.get(o), depth + 1});
                        } catch (Throwable ignored) {
                        }
                    }
                }
                for (java.lang.reflect.Method m : o.getClass().getMethods()) {
                    String rt = m.getReturnType().getName();
                    if (m.getParameterCount() != 0 || Modifier.isStatic(m.getModifiers())
                            || !(rt.equals(MediaUrls.MEDIA_CLASS) || rt.startsWith("com.instagram.api.schemas.")
                            && (rt.contains("Comment") || rt.contains("Giphy") || rt.contains("MediaInfo")))) {
                        continue;
                    }
                    try {
                        queue.add(new Object[]{m.invoke(o), depth + 1});
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable t) {
            ModuleEntry.Log.e("comments: media lookup failed", t);
        }
        return out;
    }

    /** Первая http-ссылка через getUrl() у самой схемы или у её дочерних схем. */
    private static String giphyUrl(Object o) {
        List<Object> candidates = new java.util.ArrayList<>();
        candidates.add(o);
        for (java.lang.reflect.Method m : o.getClass().getMethods()) {
            if (m.getParameterCount() == 0 && !Modifier.isStatic(m.getModifiers())
                    && m.getReturnType().getName().startsWith("com.instagram.api.schemas.")) {
                try {
                    candidates.add(m.invoke(o));
                } catch (Throwable ignored) {
                }
            }
        }
        for (Object c : candidates) {
            if (c == null) {
                continue;
            }
            try {
                Object url = c.getClass().getMethod("getUrl").invoke(c);
                if (url instanceof String && ((String) url).startsWith("http")) {
                    return (String) url;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** Текст комментария из его состояния (X.0IkW): поле с X.0AJg, у него Dom(). */
    private static String commentText(Object state) {
        try {
            if (V.is460()) {
                // Самого комментария в состоянии больше нет, только его текст (X.0Ch7.A0Q).
                return (String) XposedHelpers.getObjectField(state, "A0Q");
            }
            for (Field f : state.getClass().getDeclaredFields()) {
                if (f.getType().getName().equals(MediaDownload.CAPTION_CLASS)) {
                    f.setAccessible(true);
                    Object c = f.get(state);
                    return c == null ? null : (String) XposedHelpers.callMethod(c, MediaDownload.CAPTION_TEXT);
                }
            }
        } catch (Throwable t) {
            ModuleEntry.Log.e("comments: no text", t);
        }
        return null;
    }

    // ---------- профиль ----------

    private static int bioId;
    private static Runnable pendingPress;
    private static float downX;
    private static float downY;

    private static boolean installBio() {
        try {
            // Описание -- ComposeView, а ViewGroup переопределяет dispatchTouchEvent.
            XposedHelpers.findAndHookMethod(ViewGroup.class, "dispatchTouchEvent", MotionEvent.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            View v = (View) param.thisObject;
                            if (isBio(v)) {
                                onBioTouch(v, (MotionEvent) param.args[0]);
                            }
                        }
                    });
            XposedHelpers.findAndHookMethod(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    View v = (View) param.thisObject;
                    if (isBio(v) && ModSettings.on(ModSettings.FOLLOWS_YOU)) {
                        watchFollowsYou(v);
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("profile: hooks failed", t);
            return false;
        }
    }

    private static boolean isBio(View v) {
        if (bioId == 0) {
            Context c = v.getContext();
            bioId = c.getResources().getIdentifier(BIO_VIEW, "id", Branding.ORIGINAL);
            if (bioId == 0) {
                bioId = -1;
            }
        }
        return bioId > 0 && v.getId() == bioId;
    }

    /** Долгое нажатие на описание: Compose сам ловит касания, поэтому считаем время по событиям. */
    private static void onBioTouch(final View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancel(v);
                if (!ModSettings.on(ModSettings.COPY_TEXT)) {
                    return;
                }
                downX = e.getRawX();
                downY = e.getRawY();
                pendingPress = () -> {
                    pendingPress = null;
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                    Object data = userData(v);
                    String bio = data == null ? null : (String) XposedHelpers.getObjectField(data, BIO);
                    if (bio != null && !bio.isEmpty()) {
                        MediaDownload.copy(bio);
                    } else {
                        ModuleEntry.Log.i("profile: no bio (data=" + (data != null) + ")");
                    }
                };
                v.postDelayed(pendingPress, android.view.ViewConfiguration.getLongPressTimeout());
                break;
            case MotionEvent.ACTION_MOVE:
                float slop = android.view.ViewConfiguration.get(v.getContext()).getScaledTouchSlop();
                if (Math.abs(e.getRawX() - downX) > slop || Math.abs(e.getRawY() - downY) > slop) {
                    cancel(v);
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                cancel(v);
                break;
            default:
                break;
        }
    }

    private static void cancel(View v) {
        if (pendingPress != null) {
            v.removeCallbacks(pendingPress);
            pendingPress = null;
        }
    }

    /**
     * Данные пользователя открытого профиля. Ищем от view (как аватарку) и
     * проверяем по заголовку экрана -- в нём ник, он есть среди строк данных.
     */
    private static Object userData(View v) {
        Object user = findProfileUser(v);
        if (user == null) {
            return null;
        }
        Object data = USER_DATA.equals(user.getClass().getName()) ? user
                : MediaUrls.findNearest(user, o -> USER_DATA.equals(o.getClass().getName()), 2, NO_SKIP);
        if (data == null) {
            return null;
        }
        String title = titleText(v);
        if (title != null && !hasString(data, title)) {
            ModuleEntry.Log.i("profile: found user is not " + title);
            return null;
        }
        return data;
    }

    /**
     * Пользователь профиля: сначала фрагмент профиля (androidx кладёт его в тег
     * fragment_container_view_tag корневой view фрагмента), затем аватарка шапки.
     */
    private static Object findProfileUser(View v) {
        Context c = v.getContext();
        int tag = c.getResources().getIdentifier("fragment_container_view_tag", "id", Branding.ORIGINAL);
        for (android.view.ViewParent p = v.getParent(); tag != 0 && p instanceof View; p = p.getParent()) {
            Object fragment = ((View) p).getTag(tag);
            if (fragment != null) {
                Object user = MediaUrls.findNearest(fragment, o -> {
                    String n = o.getClass().getName();
                    return MediaUrls.USER_CLASS.equals(n) || USER_DATA.equals(n);
                }, 5, NO_SKIP);
                if (user != null) {
                    return user;
                }
            }
        }
        int avatar = c.getResources().getIdentifier("avatar_on_profile_header_view", "id", Branding.ORIGINAL);
        View a = avatar == 0 ? null : v.getRootView().findViewById(avatar);
        Object user = a != null ? AvatarViewer.findUser(a) : null;
        return user != null ? user : AvatarViewer.findUser(v);
    }

    private static String titleText(View v) {
        Context c = v.getContext();
        int id = c.getResources().getIdentifier(TITLE_VIEW, "id", Branding.ORIGINAL);
        View t = id == 0 ? null : v.getRootView().findViewById(id);
        return t instanceof TextView ? ((TextView) t).getText().toString().trim() : null;
    }

    private static boolean hasString(Object data, String value) {
        for (Field f : data.getClass().getDeclaredFields()) {
            if (f.getType() == String.class && !Modifier.isStatic(f.getModifiers())) {
                f.setAccessible(true);
                try {
                    if (value.equals(f.get(data))) {
                        return true;
                    }
                } catch (IllegalAccessException ignored) {
                }
            }
        }
        return false;
    }

    /** Ждём, пока профиль загрузится (до 15 с), и один раз ставим метку под описанием. */
    private static void watchFollowsYou(final View bio) {
        final long until = System.currentTimeMillis() + 15_000;
        bio.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!bio.isAttachedToWindow()) {
                    return;
                }
                Object data = userData(bio);
                Object followed = data == null ? null : followedBy(data);
                if (followed == null && System.currentTimeMillis() < until) {
                    bio.postDelayed(this, 500);
                    return;
                }
                ModuleEntry.Log.i("profile: data=" + (data != null) + " followed_by=" + followed);
                if (Boolean.TRUE.equals(followed)) {
                    addLabel(bio);
                }
            }
        }, 300);
    }

    /**
     * followed_by: в 02af.A2H (обычно пусто) или в friendship_status (02af.A1A,
     * RelationshipInfoDict) -- его Hhj() отдаёт словарь с исходными ключами.
     */
    private static Object followedBy(Object data) {
        Object direct = XposedHelpers.getObjectField(data, FOLLOWED_BY);
        if (direct != null) {
            return direct;
        }
        try {
            Object rel = XposedHelpers.getObjectField(data, RELATIONSHIP);
            if (rel != null) {
                Object map = XposedHelpers.callMethod(rel, V.m("RelationshipInfoDict", "Hhj"));
                if (map instanceof java.util.Map) {
                    return ((java.util.Map<?, ?>) map).get("followed_by");
                }
            }
        } catch (Throwable t) {
            ModuleEntry.Log.e("profile: friendship status unreadable", t);
        }
        return null;
    }

    private static void addLabel(View bio) {
        if (!(bio.getParent() instanceof ViewGroup)) {
            return;
        }
        ViewGroup parent = (ViewGroup) bio.getParent();
        if (parent.findViewWithTag(LABEL_TAG) != null) {
            return;
        }
        Context ctx = bio.getContext();
        float dp = ctx.getResources().getDisplayMetrics().density;
        boolean dark = (ctx.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        TextView label = new TextView(ctx);
        label.setTag(LABEL_TAG);
        label.setText(L.t("Подписан(-а) на вас"));
        label.setTextSize(12);
        label.setTextColor(dark ? 0xFFE0E0E0 : 0xFF262626);
        int h = (int) (8 * dp);
        int vpad = (int) (3 * dp);
        label.setPadding(h, vpad, h, vpad);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(6 * dp);
        bg.setColor(dark ? 0xFF363636 : 0xFFEFEFEF);
        label.setBackground(bg);

        int index = parent.indexOfChild(bio) + 1;
        if (parent instanceof LinearLayout) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ViewGroup.LayoutParams bl = bio.getLayoutParams();
            if (bl instanceof ViewGroup.MarginLayoutParams) {
                lp.leftMargin = ((ViewGroup.MarginLayoutParams) bl).leftMargin;
            }
            lp.topMargin = (int) (6 * dp);
            parent.addView(label, index, lp);
        } else {
            ModuleEntry.Log.i("profile: bio parent is " + parent.getClass().getName() + ", label not added");
            return;
        }
        ModuleEntry.Log.i("profile: follows-you label added");
    }
}
