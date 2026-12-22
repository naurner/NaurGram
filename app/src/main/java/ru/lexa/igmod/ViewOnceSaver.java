package ru.lexa.igmod;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Исчезающие фото и видео в директе: кнопка «Скачать» в окне просмотра и
 * снятие запрета на скриншоты.
 *
 * Окно просмотра -- instagram.features.direct.visual.internal.DirectVisualMessageViewerController
 * (имя не обфусцировано). Текущий элемент лежит в поле A0V (X.0cC8 в 453), пост
 * Media -- в одном из его полей, ищем через MediaUrls.findMedia. Кнопку кладём
 * в viewerContainer, когда контроллер что-то делает со своим окном.
 *
 * Запрет скриншотов -- FLAG_SECURE на окне (и setSecure у SurfaceView видео).
 * Уведомление «сделан скриншот» глушится в DirectPrivacy.installViewOnce.
 */
final class ViewOnceSaver {

    private ViewOnceSaver() {
    }

    private static final String CONTROLLER =
            "instagram.features.direct.visual.internal.DirectVisualMessageViewerController";
    private static final String CURRENT_ITEM = V.f("DirectVisualMessageViewerController", "A0V");
    private static final String TAG = "igmod-save";

    /** Таймер показа фото (X.0KTj в 453): A04/A05 -- старт, A02 -- продолжить, A0B -- слушатель. */
    private static final String PHOTO_TIMER = V.c("X.0KTj");

    static boolean install(ClassLoader loader) {
        boolean secure = installNoSecure();
        boolean timer = installNoTimer(loader);
        boolean menu = installMessageMenu(loader);
        return installButton(loader) | secure | timer | menu;
    }

    /*
     * Пункт «Скачать» в меню, которое открывается при зажатии сообщения в чате.
     *
     * В 453: X.0QzM.Has(PointF, сообщение X.0WAH, ...) собирает список
     * LongPressActionData и отдаёт его в X.0PmR.A03(...), который показывает меню.
     * Нажатие -- X.0pSq.A02(пункт, контроллер меню, String), см. MENU_CONTROLLER.
     * Модель сообщения достаёт this.A0l.A01(this.A02 -- UserSession, id, tag),
     * где id -- сообщение.CpZ().A00; Media лежит в ней (у обычных фото -- A0V).
     *
     * Свой пункт делаем с действием "none" (в меню сообщений его нет): по нему
     * узнаём своё нажатие. Добавляем сообщениям с Media (фото, видео) и голосовым.
     */
    private static final String INTERACTOR = V.c("X.0QzM");
    private static final String MENU = V.c("X.0PmR");
    private static final String ACTION = V.c("X.0N1B");
    private static final String ITEM =
            "com.instagram.direct.messagethread.interaction.longpressaction.LongPressActionData";
    private static final String MENU_LABEL = "Скачать";
    /** Контроллер открытого меню (MessageActionsController): A0Q -- UserSession, A0U -- чат, A0T.A08.A00 -- id. */
    private static final String MENU_CONTROLLER = V.c("X.0pSq");
    /** Хранилище сообщений: X.00NM.A00(UserSession).CpP(чат, id). */
    private static final String MESSAGE_STORE = V.c("X.00NM");
    private static final ThreadLocal<Object> menuMedia = new ThreadLocal<>();

    private static boolean installMessageMenu(ClassLoader loader) {
        try {
            final Class<?> interactor = XposedHelpers.findClass(INTERACTOR, loader);
            final Class<?> actionClass = XposedHelpers.findClass(ACTION, loader);
            final Class<?> itemClass = XposedHelpers.findClass(ITEM, loader);
            final Object none = actionByName(actionClass, "none");
            if (none == null) {
                ModuleEntry.Log.e("view-once: action \"none\" not found", null);
                return false;
            }
            final java.lang.reflect.Constructor<?> newItem = itemClass.getDeclaredConstructors()[0];
            final Object style = XposedHelpers.findClass(V.c("X.0MVR"), loader).getField("A0B").get(null);

            XposedBridge.hookAllMethods(interactor, V.m("X.0QzM", "Has"), new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    boolean on = ModSettings.on(ModSettings.VIEW_ONCE) || ModSettings.on(ModSettings.DOWNLOAD);
                    Object model = on ? messageModel(param.thisObject, param.args[1]) : null;
                    menuMedia.set(model != null && (mediaOf(model) != null || audioUrl(model) != null)
                            ? model : null);
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    menuMedia.remove();
                }
            });

            XposedBridge.hookAllMethods(XposedHelpers.findClass(MENU, loader), V.m("X.0PmR", "A03"), new XC_MethodHook() {
                @Override
                @SuppressWarnings("unchecked")
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    if (menuMedia.get() == null) {
                        return;
                    }
                    for (Object a : param.args) {
                        if (!(a instanceof java.util.ArrayList)) {
                            continue;
                        }
                        java.util.List<Object> list = (java.util.List<Object>) a;
                        if (list.isEmpty() || !itemClass.isInstance(list.get(0))) {
                            continue;
                        }
                        for (Object it : list) {
                            if (XposedHelpers.getObjectField(it, "A04") == none) {
                                return;
                            }
                        }
                        Context ctx = (Context) param.args[0];
                        int icon = ctx.getResources().getIdentifier("instagram_download_pano_outline_24",
                                "drawable", Branding.ORIGINAL);
                        // LongPressActionData(span, style, action, a2, a3, icon, icon2, label, s1, s2, s3)
                        list.add(Math.min(1, list.size()), newItem.newInstance(null, style, none, null, null,
                                icon != 0 ? Integer.valueOf(icon) : null, null, L.t(MENU_LABEL), null, null, null));
                        return;
                    }
                }
            });

            // Нажатие на пункт: X.0pSq.A02(LongPressActionData, контроллер меню, String).
            // На "none" Instagram ничего не делает и просто закрывает меню.
            XposedBridge.hookAllMethods(XposedHelpers.findClass(MENU_CONTROLLER, loader), V.m("X.0pSq", "A02"),
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args.length < 2 || !itemClass.isInstance(param.args[0])
                                    || XposedHelpers.getObjectField(param.args[0], "A04") != none) {
                                return;
                            }
                            final Object model = menuMessage(param.args[1]);
                            new Thread(() -> {
                                // Сначала Media сообщения; у просмотренного исчезающего
                                // ссылки бывают стёрты -- тогда ищем по всей модели.
                                Object media = mediaOf(model);
                                java.util.List<MediaUrls.Url> urls = media != null
                                        ? MediaUrls.extract(media) : new java.util.ArrayList<>();
                                if (urls.isEmpty() && model != null) {
                                    urls = MediaUrls.extract(model);
                                }
                                if (urls.isEmpty() && model != null) {
                                    String audio = audioUrl(model);
                                    if (audio != null) {
                                        urls = java.util.Collections.singletonList(
                                                new MediaUrls.Url(audio, 0, true));
                                    }
                                }
                                ModuleEntry.Log.i("view-once: menu save, media=" + (media != null)
                                        + " urls=" + urls.size());
                                MediaDownload.download(urls, null);
                            }, "igmod-extract").start();
                        }
                    });
            ModuleEntry.Log.i("view-once: message menu hooks installed");
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("view-once: message menu setup failed", t);
            return false;
        }
    }

    /** Константа перечисления с этим строковым именем (у обфусцированных enum имя в поле String). */
    private static Object actionByName(Class<?> enumClass, String name) throws IllegalAccessException {
        for (java.lang.reflect.Field f : enumClass.getDeclaredFields()) {
            if (f.getType() != enumClass || !Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            f.setAccessible(true);
            Object c = f.get(null);
            for (java.lang.reflect.Field s : enumClass.getDeclaredFields()) {
                if (s.getType() == String.class && !Modifier.isStatic(s.getModifiers())) {
                    s.setAccessible(true);
                    if (name.equals(s.get(c))) {
                        return c;
                    }
                }
            }
        }
        return null;
    }

    /** Модель сообщения, на котором открыто меню. */
    private static Object menuMessage(Object controller) {
        try {
            Object session = XposedHelpers.getObjectField(controller, V.f("X.0pSq", "A0Q"));
            Object thread = XposedHelpers.getObjectField(controller, V.f("X.0pSq", "A0U"));
            Object id = XposedHelpers.getObjectField(XposedHelpers.getObjectField(
                    XposedHelpers.getObjectField(controller, V.f("X.0pSq", "A0T")), "A08"), V.f("MessageIdentifier", "A00"));
            Object store = XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass(MESSAGE_STORE, controller.getClass().getClassLoader()), "A00", session);
            return XposedHelpers.callMethod(store, V.m("X.00NM", "CpP"), thread, id);
        } catch (Throwable t) {
            ModuleEntry.Log.e("view-once: menu media lookup failed", t);
            return null;
        }
    }

    private static Object mediaOf(Object model) {
        if (model == null) {
            return null;
        }
        Object media = XposedHelpers.getObjectField(model, "A0V");
        return media != null ? media : MediaUrls.findNearest(model, MediaUrls::isMedia, 3);
    }

    /** Media сообщения через хранилище сообщений чата, или null. */
    private static Object messageModel(Object interactor, Object message) {
        try {
            Object id = XposedHelpers.getObjectField(XposedHelpers.callMethod(message, V.m("X.0WAH", "CpZ")),
                    V.f("MessageIdentifier", "A00"));
            Object store = XposedHelpers.getObjectField(interactor, "A0l");
            Object session = XposedHelpers.getObjectField(interactor, "A02");
            return XposedHelpers.callMethod(store, "A01", session, id, "igmod");
        } catch (Throwable t) {
            ModuleEntry.Log.e("view-once: message lookup failed", t);
            return null;
        }
    }

    /**
     * Голосовое сообщение: Media у него нет, ссылка на аудио (CDN, .mp4/.m4a/
     * audioclip) лежит строкой где-то в модели. Обходим неглубоко.
     */
    private static String audioUrl(Object model) {
        java.util.IdentityHashMap<Object, Boolean> seen = new java.util.IdentityHashMap<>();
        java.util.List<Object> level = java.util.Collections.singletonList(model);
        for (int depth = 0; depth < 4 && !level.isEmpty(); depth++) {
            java.util.List<Object> next = new java.util.ArrayList<>();
            for (Object o : level) {
                if (o == null || seen.put(o, Boolean.TRUE) != null || seen.size() > 2000) {
                    continue;
                }
                String n = o.getClass().getName();
                if (!(n.startsWith("X.") || n.startsWith("com.instagram.")) || n.contains("Session")
                        || n.contains("User") || n.contains("Cache")) {
                    continue;
                }
                for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                    for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                        if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) {
                            continue;
                        }
                        f.setAccessible(true);
                        Object v;
                        try {
                            v = f.get(o);
                        } catch (IllegalAccessException e) {
                            continue;
                        }
                        if (v instanceof String) {
                            String u = (String) v;
                            if (u.startsWith("http") && (u.contains("audioclip") || u.contains(".m4a")
                                    || (u.contains(".mp4") && u.contains("audio")))) {
                                return u;
                            }
                        } else if (v != null) {
                            next.add(v);
                        }
                    }
                }
            }
            level = next;
        }
        return null;
    }

    /**
     * Исчезающее фото закрывается само через несколько секунд. Таймер общий со
     * сторис, поэтому останавливаем его, только если слушатель -- окно директа:
     * старт без автозапуска, «продолжить» не выполняем. Фото висит, пока не закроешь.
     */
    private static boolean installNoTimer(ClassLoader loader) {
        try {
            Class<?> timer = XposedHelpers.findClass(PHOTO_TIMER, loader);
            final Class<?> controller = XposedHelpers.findClass(CONTROLLER, loader);
            int hooked = 0;
            for (final Method m : timer.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                final int autoStart = p.length > 0 && p[p.length - 1] == boolean.class
                        && (m.getName().equals("A04") || m.getName().equals("A05")) ? p.length - 1 : -1;
                if (autoStart < 0 && !(m.getName().equals("A02") && p.length == 0)) {
                    continue;
                }
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!ModSettings.on(ModSettings.VIEW_ONCE)
                                || !controller.isInstance(XposedHelpers.getObjectField(param.thisObject, V.f("X.0KTj", "A0B")))) {
                            return;
                        }
                        if (autoStart >= 0) {
                            param.args[autoStart] = false;
                        } else {
                            param.setResult(null);
                        }
                    }
                });
                hooked++;
            }
            ModuleEntry.Log.i("view-once: timer hooks " + hooked);
            return hooked == 3;
        } catch (Throwable t) {
            ModuleEntry.Log.e("view-once: timer hook failed", t);
            return false;
        }
    }

    private static boolean installNoSecure() {
        try {
            XposedHelpers.findAndHookMethod(Window.class, "setFlags", int.class, int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            int mask = (Integer) param.args[1];
                            if ((mask & WindowManager.LayoutParams.FLAG_SECURE) != 0
                                    && ModSettings.on(ModSettings.VIEW_ONCE)) {
                                param.args[0] = (Integer) param.args[0] & ~WindowManager.LayoutParams.FLAG_SECURE;
                            }
                        }
                    });
            XposedHelpers.findAndHookMethod(SurfaceView.class, "setSecure", boolean.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (ModSettings.on(ModSettings.VIEW_ONCE)) {
                                param.args[0] = false;
                            }
                        }
                    });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("view-once: secure hook failed", t);
            return false;
        }
    }

    private static boolean installButton(ClassLoader loader) {
        try {
            Class<?> controller = XposedHelpers.findClass(CONTROLLER, loader);
            XC_MethodHook hook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object c = param.thisObject;
                    if (c == null) {
                        for (Object a : param.args) {
                            if (controller.isInstance(a)) {
                                c = a;
                                break;
                            }
                        }
                    }
                    if (c != null && ModSettings.on(ModSettings.VIEW_ONCE)) {
                        addButton(c);
                    }
                }
            };
            int hooked = 0;
            for (Method m : controller.getDeclaredMethods()) {
                boolean takesController = !Modifier.isStatic(m.getModifiers());
                boolean animation = false;
                for (Class<?> p : m.getParameterTypes()) {
                    takesController |= p == controller;
                    animation |= p == float.class || p == double.class;
                }
                if (takesController && !animation && !m.isBridge() && !Modifier.isAbstract(m.getModifiers())) {
                    XposedBridge.hookMethod(m, hook);
                    hooked++;
                }
            }
            ModuleEntry.Log.i("view-once: save button hooks " + hooked);
            return hooked > 0;
        } catch (Throwable t) {
            ModuleEntry.Log.e("view-once: button setup failed", t);
            return false;
        }
    }

    private static void addButton(final Object controller) {
        Object root = XposedHelpers.getObjectField(controller, "viewerContainer");
        if (!(root instanceof FrameLayout)) {
            return;
        }
        FrameLayout box = (FrameLayout) root;
        if (box.findViewWithTag(TAG) != null) {
            return;
        }
        Context ctx = box.getContext();
        float dp = ctx.getResources().getDisplayMetrics().density;
        ImageView b = new ImageView(ctx);
        b.setTag(TAG);
        int icon = ctx.getResources().getIdentifier("instagram_download_pano_outline_24",
                "drawable", Branding.ORIGINAL);
        if (icon != 0) {
            b.setImageResource(icon);
        }
        b.setColorFilter(Color.WHITE);
        int pad = (int) (10 * dp);
        b.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x66000000);
        b.setBackground(bg);
        b.setContentDescription(L.t("Скачать"));
        int size = (int) (44 * dp);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.END);
        lp.topMargin = (int) (110 * dp);
        lp.rightMargin = (int) (12 * dp);
        b.setOnClickListener(v -> save(controller));
        box.addView(b, lp);
        ModuleEntry.Log.i("view-once: save button added");
    }

    private static void save(Object controller) {
        Object item = XposedHelpers.getObjectField(controller, CURRENT_ITEM);
        Object media = MediaUrls.findMedia(item);
        ModuleEntry.Log.i("view-once: save " + (item == null ? "no item" : item.getClass().getName())
                + " media=" + (media != null));
        if (media == null) {
            MediaDownload.download(java.util.Collections.emptyList(), null);
            return;
        }
        MediaDownload.start(media);
    }
}
