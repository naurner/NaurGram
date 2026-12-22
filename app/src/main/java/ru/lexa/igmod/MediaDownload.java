package ru.lexa.igmod;

import android.app.DownloadManager;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Toast;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassDataList;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.MethodDataList;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Скачивание медиа: пункт «Скачать» в меню «⋯» у постов в ленте, у сторис и
 * рилсов. У карусели -- «Скачать все (N)» и по пункту на каждый слайд.
 *
 * Как это устроено в Instagram 453.0.0.55.79 (имена для ориентира, в коде
 * классы ищутся через DexKit по строкам и сигнатурам):
 *
 *   Лента. MediaOptionsOverflowMenuCreator (X.0WFj) собирает пункты меню
 *   статическим A00(icon, Option, creator, label, ArrayList, bool); пост лежит
 *   у него в поле типа Media. Нажатие приходит в MediaOptionsOverflowHelper
 *   (X.0WfR).A09(Option). В Instagram уже есть Option.DOWNLOAD (показывается
 *   только для своих постов) -- его и подкладываем в каждый список, а в A09
 *   перехватываем и качаем сами.
 *
 *   Сторис. Лист «⋯» строят через общий конструктор X.0CP5 с именем
 *   "ReelOptionsOverflowHelper" -- в просмотрщике это ReelViewerItemDelegateImpl
 *   (X.0Bs2).A0V(ReelItem, ...), есть и другие места. Пока такой метод
 *   выполняется, сразу после создания листа добавляем в него свой пункт
 *   методом (String, View.OnClickListener).
 *
 *   Рилсы. Тот же X.0CP5, имя "ClipsOrganicMediaItemViewMoreOptionsController",
 *   строит ClipsOrganicMoreOptions (X.04MS).A0a(View, ...).
 *
 *   Новое меню поста в ленте показывает свой набор пунктов -- см. installFeedSheet.
 *
 * Ссылки на файлы достаёт {@link MediaUrls}, качает системный DownloadManager
 * в Pictures/Instagram и Movies/Instagram -- файлы сразу видны в галерее.
 */
final class MediaDownload {

    private MediaDownload() {
    }

    static final String LABEL = "Скачать";

    private static final String OPTION_CLASS =
            "com.instagram.feed.media.mediaoption.MediaOption$Option";
    private static final String REEL_ITEM_CLASS = "com.instagram.model.reels.ReelItem";

    /** Список пунктов ленты, в который мы уже подложили DOWNLOAD. */
    private static WeakReference<Object> injectedList = new WeakReference<>(null);
    private static boolean injecting;

    /** Пост, чьё меню только что открыли в ленте, и когда. */
    private static volatile Object feedMedia;
    private static volatile long feedMediaAt;
    private static volatile int feedIndex = -1;

    /**
     * Состояние поста в ленте (X.07sP в 453): A0A -- номер текущего слайда
     * карусели (A0I -- самый дальний просмотренный, A0C -- число слайдов).
     * Имена зашиты под 453; проверено листанием 1→3→2.
     */
    static final String FEED_STATE_CLASS = V.c("X.07sP");
    private static final String FEED_STATE_INDEX = "A0A";

    /** Номер текущего слайда из объекта, держащего состояние поста; -1, если не нашли. */
    static int carouselIndex(Object holder) {
        Object state = null;
        if (holder != null && FEED_STATE_CLASS.equals(holder.getClass().getName())) {
            state = holder;
        } else if (holder != null) {
            Field f = fieldOfType(holder.getClass(), FEED_STATE_CLASS);
            if (f != null) {
                try {
                    state = f.get(holder);
                } catch (Throwable ignored) {
                }
            }
        }
        if (state == null) {
            return -1;
        }
        try {
            return XposedHelpers.getIntField(state, FEED_STATE_INDEX);
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * Листы «⋯», в которые добавляем пункты, по имени, с которым их создают:
     * сторис и рилсы. Оба строятся общим конструктором X.0CP5.
     */
    private static final String[] SHEETS = {
            "ReelOptionsOverflowHelper",
            "ClipsOrganicMediaItemViewMoreOptionsController",
    };

    /** {имя листа, ReelItem или Media}; живёт только пока выполняется построитель листа. */
    private static final ThreadLocal<Object[]> pendingSheet = new ThreadLocal<>();

    /** Разведка: какие обработчики нажатий и листы срабатывают. Выключить после отладки. */
    static final boolean DEBUG = false;

    static String stack(int depth) {
        StringBuilder sb = new StringBuilder();
        StackTraceElement[] st = new Throwable().getStackTrace();
        for (int i = 2; i < st.length && i < depth + 2; i++) {
            sb.append("\n    at ").append(st[i]);
        }
        return sb.toString();
    }

    /** Разведка: все int-поля объекта и его полей -- ищем номер текущего слайда. */
    static void dumpInts(String path, Object o, int depth) {
        if (o == null || depth < 0) {
            return;
        }
        String n = o.getClass().getName();
        if (!(n.startsWith("X.") || n.startsWith("com.instagram."))
                || n.contains("Session") || n.contains("Cache")) {
            return;
        }
        for (Class<?> k = o.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object v = f.get(o);
                    String p = path + "/" + k.getName() + "." + f.getName();
                    if (v instanceof Integer) {
                        ModuleEntry.Log.i("debug: int " + p + " = " + v);
                    } else if (v != null && !(v instanceof String) && !MediaUrls.isMedia(v)) {
                        dumpInts(p, v, depth - 1);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    static boolean install(DexKitBridge bridge, ClassLoader loader) {
        if (DEBUG) {
            XposedHelpers.findAndHookMethod(View.class, "performClick", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Object info = XposedHelpers.getObjectField(param.thisObject, "mListenerInfo");
                    Object l = info == null ? null
                            : XposedHelpers.getObjectField(info, "mOnClickListener");
                    View v = (View) param.thisObject;
                    ModuleEntry.Log.i("debug: click " + v.getClass().getName()
                            + " desc=" + v.getContentDescription()
                            + " listener=" + (l == null ? null : l.getClass().getName()));
                }
            });
            // Кто рисует пункт «Пожаловаться» в меню поста -- ищем, где строится этот лист.
            XposedHelpers.findAndHookMethod(android.widget.TextView.class, "setText",
                    CharSequence.class, android.widget.TextView.BufferType.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            Object t = param.args[0];
                            if (t != null && "Пожаловаться".contentEquals((CharSequence) t)) {
                                ModuleEntry.Log.i("debug: report row " + stack(40));
                            }
                        }
                    });
        }
        Object download;
        try {
            download = XposedHelpers.getStaticObjectField(
                    XposedHelpers.findClass(OPTION_CLASS, loader), "DOWNLOAD");
        } catch (Throwable t) {
            ModuleEntry.Log.e("download: MediaOption.Option.DOWNLOAD not found", t);
            return false;
        }

        boolean feed = false;
        boolean sheets = false;
        try {
            feed = installFeed(bridge, loader, download);
        } catch (Throwable t) {
            ModuleEntry.Log.e("download: feed setup failed", t);
        }
        try {
            sheets = installSheets(bridge, loader);
        } catch (Throwable t) {
            ModuleEntry.Log.e("download: story/reels setup failed", t);
        }
        ModuleEntry.Log.i("download: feed=" + (feed ? "ON" : "OFF")
                + " story/reels=" + (sheets ? "ON" : "OFF"));
        return feed || sheets;
    }

    // --- лента -------------------------------------------------------------

    private static boolean installFeed(DexKitBridge bridge, ClassLoader loader,
                                       final Object download) throws Throwable {
        ClassDataList creators = bridge.findClass(FindClass.create().matcher(
                ClassMatcher.create().usingStrings("MediaOptionsOverflowMenuCreator")));
        if (creators.size() != 1) {
            ModuleEntry.Log.e("download: menu creator matched " + creators.size(), null);
            return false;
        }
        final Class<?> creator = creators.get(0).getInstance(loader);
        Class<?> option = download.getClass();

        // 453: A00(icon, Option, creator, CharSequence, ArrayList, boolean)
        // 460: A00(icon, Option, creator, X.0Y1Y, CharSequence, ArrayList, boolean)
        Method add = null;
        for (Method m : creator.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (p.length >= 6 && p[1] == option && p[2] == creator
                    && p[p.length - 3] == CharSequence.class && p[p.length - 2] == ArrayList.class) {
                add = m;
            }
        }
        if (add == null) {
            ModuleEntry.Log.e("download: add-item method not found in " + creator.getName(), null);
            return false;
        }
        final Method addItem = add;
        final int listAt = add.getParameterTypes().length - 2;
        XposedBridge.hookMethod(addItem, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                if (injecting || !ModSettings.on(ModSettings.DOWNLOAD)) {
                    return;
                }
                Object list = param.args[listAt];
                if (injectedList.get() == list) {
                    // Свой DOWNLOAD уже первым пунктом; родной дубль не нужен.
                    if (param.args[1] == download) {
                        param.setResult(null);
                    }
                    return;
                }
                injectedList = new WeakReference<>(list);
                if (DEBUG) {
                    ModuleEntry.Log.i("debug: feed menu first item " + param.args[1]);
                    dumpInts("creator", param.args[2], 2);
                }
                feedMedia = MediaUrls.findMedia(param.args[2]);
                feedIndex = carouselIndex(param.args[2]);
                feedMediaAt = System.currentTimeMillis();
                injecting = true;
                try {
                    Object[] own = param.args.clone();
                    own[0] = null;
                    own[1] = download;
                    own[listAt - 1] = L.t(LABEL);
                    own[listAt + 1] = false;
                    XposedBridge.invokeOriginalMethod(addItem, null, own);
                } catch (Throwable t) {
                    ModuleEntry.Log.e("download: could not add menu item", t);
                } finally {
                    injecting = false;
                }
                if (param.args[1] == download) {
                    param.setResult(null);
                }
            }
        });
        ModuleEntry.Log.i("download: hooked " + addItem);
        installFeedSheet(loader);

        // Обработчик нажатия: void X(Option) в классе, у которого есть поле типа creator.
        MethodDataList clicks = bridge.findMethod(FindMethod.create().matcher(
                MethodMatcher.create().paramTypes(OPTION_CLASS).returnType("void")));
        int hooked = 0;
        for (MethodData md : clicks) {
            Method m = md.getMethodInstance(loader);
            if (!hasFieldOfType(m.getDeclaringClass(), creator)) {
                continue;
            }
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args[0] != download) {
                        return;
                    }
                    Object media = MediaUrls.findMedia(param.thisObject);
                    if (media == null) {
                        ModuleEntry.Log.e("download: no Media in " + param.thisObject, null);
                        return; // пусть отработает родной обработчик
                    }
                    param.setResult(null);
                    start(media);
                }
            });
            ModuleEntry.Log.i("download: hooked click " + m);
            hooked++;
        }
        return hooked > 0;
    }

    /**
     * Новое меню поста (453) показывает не весь список опций, а свой короткий
     * набор пунктов ButtonItem (X.0CP6), который кладёт в адаптер X.0Xvq.A02(List).
     * Поэтому пост запоминаем, когда собирается список опций (это происходит
     * при открытии меню), и сразу после этого дописываем свои пункты в набор.
     * Имена классов здесь зашиты под 453: якоря для них пока не нашлось.
     */
    private static void installFeedSheet(ClassLoader loader) {
        try {
            Class<?> button = XposedHelpers.findClass(V.c("X.0CP6"), loader);
            final Constructor<?> newButton = button.getDeclaredConstructor(
                    Context.class, View.OnClickListener.class, String.class);
            Class<?> sheet = XposedHelpers.findClass(V.c("X.0Xvq"), loader);
            Method setItems = sheet.getDeclaredMethod(V.m("X.0Xvq", "A02"), List.class);
            XposedBridge.hookMethod(setItems, new XC_MethodHook() {
                @Override
                @SuppressWarnings("unchecked")
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    final Object media = feedMedia;
                    if (media == null || System.currentTimeMillis() - feedMediaAt > 5000) {
                        return;
                    }
                    feedMedia = null; // только в первое меню после открытия
                    List<Object> items = (List<Object>) param.args[0];
                    if (items == null || items.isEmpty() || !button.isInstance(items.get(0))) {
                        return;
                    }
                    List<Object> copy = new ArrayList<>(items);
                    int at = 0;
                    for (final Item it : sheetItems(media, feedIndex)) {
                        copy.add(at++, sheetButton(newButton, it));
                    }
                    param.args[0] = copy;
                }
            });
            ModuleEntry.Log.i("download: hooked feed sheet " + setItems);
        } catch (Throwable t) {
            ModuleEntry.Log.e("download: feed sheet hook failed", t);
        }
    }

    private static boolean hasFieldOfType(Class<?> c, Class<?> type) {
        for (Field f : c.getDeclaredFields()) {
            if (f.getType() == type) {
                return true;
            }
        }
        return false;
    }

    // --- сторис и рилсы ----------------------------------------------------

    private static boolean installSheets(DexKitBridge bridge, ClassLoader loader) throws Throwable {
        // Лист «⋯» сторис строят несколько мест (0nsR.A01, ReelViewerItemDelegateImpl 0Bs2.A0V
        // и т.д.), рилсов -- ClipsOrganicMoreOptions (04MS.A0a); каждый подписывает лист своим именем.
        List<MethodData> builders = new ArrayList<>();
        for (String name : SHEETS) {
            MethodDataList found = bridge.findMethod(FindMethod.create().matcher(
                    MethodMatcher.create().usingStrings(name)));
            ModuleEntry.Log.i("download: sheet " + name + ": " + found.size() + " builder(s)");
            builders.addAll(found);
        }

        // Конструктор листа: вызывается из этих методов, и его класс умеет (String, OnClickListener).
        Constructor<?> sheetCtor = null;
        Method addAction = null;
        for (MethodData md : builders) {
            for (MethodData inv : md.getInvokes()) {
                if (!inv.isConstructor()) {
                    continue;
                }
                Class<?> c;
                try {
                    c = inv.getClassInstance(loader);
                } catch (Throwable t) {
                    continue;
                }
                for (Method m : c.getDeclaredMethods()) {
                    Class<?>[] p = m.getParameterTypes();
                    if (p.length == 2 && p[0] == String.class && p[1] == View.OnClickListener.class
                            && m.getReturnType() == void.class) {
                        // Таких две (обычный пункт и пункт с другим стилем) -- годится любая.
                        addAction = m;
                    }
                }
                if (addAction != null) {
                    sheetCtor = inv.getConstructorInstance(loader);
                    break;
                }
            }
            if (sheetCtor != null) {
                break;
            }
        }
        if (sheetCtor == null) {
            ModuleEntry.Log.e("download: action sheet builder not found", null);
            return false;
        }
        addAction.setAccessible(true);
        final Method addSheetItem = addAction;
        final Class<?> reelClass = XposedHelpers.findClass(REEL_ITEM_CLASS, loader);

        int hooked = 0;
        for (MethodData md : builders) {
            if (!md.isMethod()) {
                continue;
            }
            final String name = sheetName(md);
            try {
                XposedBridge.hookMethod(md.getMethodInstance(loader), new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        // Построители вызывают друг друга -- внешний не должен терять своё.
                        param.setObjectExtra("prev", pendingSheet.get());
                        pendingSheet.set(new Object[]{name, findTarget(reelClass, param),
                                reelsIndex(param.args)});
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Object[] prev = (Object[]) param.getObjectExtra("prev");
                        if (prev == null) {
                            pendingSheet.remove();
                        } else {
                            pendingSheet.set(prev);
                        }
                    }
                });
                hooked++;
            } catch (Throwable t) {
                ModuleEntry.Log.e("download: could not hook " + md.getDescriptor(), t);
            }
        }

        XposedBridge.hookMethod(sheetCtor, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (DEBUG) {
                    ModuleEntry.Log.i("debug: sheet " + param.args[2] + " from " + stack(12));
                }
                Object[] pending = pendingSheet.get();
                if (pending == null || pending[1] == null || !pending[0].equals(param.args[2])) {
                    return;
                }
                pendingSheet.remove(); // только в первый лист этого вызова
                try {
                    for (final Item it : sheetItems(MediaUrls.findMedia(pending[1]), -1)) {
                        addSheetItem.invoke(param.thisObject, it.label,
                                (View.OnClickListener) v -> it.action.run());
                    }
                } catch (Throwable t) {
                    ModuleEntry.Log.e("download: could not add sheet menu item", t);
                }
            }
        });
        installReelsSheet(loader);
        ModuleEntry.Log.i("download: " + hooked + " sheet builder(s), sheet " + sheetCtor
                + " add " + addSheetItem.getName());
        return hooked > 0;
    }

    /**
     * Лист «⋯» рилсов строится не через X.0CP5, а через X.0efU(01tx, String name):
     * пункты -- ButtonItem X.0CP6 в его LinkedList. Дописываем свои сразу после
     * конструктора, т.е. в начало списка. Имена классов зашиты под 453.
     */
    /** Имена листа рилсов: полное меню и сокращённое (кнопка «≡» во вкладке Reels). */
    private static final List<String> REELS_SHEETS = java.util.Arrays.asList(
            "ClipsOrganicMediaItemViewMoreOptionsController", "ReducedOptionsOverflowBottomSheet");

    private static void installReelsSheet(ClassLoader loader) {
        try {
            Class<?> builder = XposedHelpers.findClass(V.c("X.0efU"), loader);
            final Constructor<?> newButton = XposedHelpers.findClass(V.c("X.0CP6"), loader)
                    .getDeclaredConstructor(Context.class, View.OnClickListener.class, String.class);
            final Field rows = fieldOfType(builder, java.util.LinkedList.class.getName());
            XposedBridge.hookAllConstructors(builder, new XC_MethodHook() {
                @Override
                @SuppressWarnings("unchecked")
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    Object[] pending = pendingSheet.get();
                    if (pending == null || pending[1] == null || param.args.length < 2
                            || !REELS_SHEETS.contains(param.args[1])) {
                        return;
                    }
                    pendingSheet.remove();
                    List<Object> list = (List<Object>) rows.get(param.thisObject);
                    for (final Item it : sheetItems(MediaUrls.findMedia(pending[1]),
                            (Integer) pending[2])) {
                        list.add(sheetButton(newButton, it));
                    }
                    Item hold = ReelsHold.sheetItem();
                    if (hold != null) {
                        list.add(sheetButton(newButton, hold));
                    }
                }
            });
            ModuleEntry.Log.i("download: hooked reels sheet " + builder.getName());
        } catch (Throwable t) {
            ModuleEntry.Log.e("download: reels sheet hook failed", t);
        }
    }

    /** Родная иконка «скачать» из ресурсов Instagram (0, если её нет). */
    private static final java.util.Map<String, Integer> icons = new java.util.HashMap<>();

    /** ButtonItem X.0CP6 для листа: подпись, нажатие и иконка (поле A01 -- id drawable). */
    private static Object sheetButton(Constructor<?> newButton, final Item it) throws Throwable {
        Context ctx = appContext();
        Object b = newButton.newInstance(ctx, (View.OnClickListener) v -> it.action.run(), it.label);
        Integer icon = icons.get(it.icon);
        if (icon == null) {
            icon = ctx.getResources().getIdentifier(it.icon, "drawable", Branding.ORIGINAL);
            icons.put(it.icon, icon);
        }
        if (icon != 0) {
            try {
                XposedHelpers.setIntField(b, "A01", icon);
            } catch (Throwable ignored) {
            }
        }
        return b;
    }

    /** Номер слайда карусели в рилсах: X.055f.A0x (Integer) среди аргументов; иначе -1. */
    private static int reelsIndex(Object[] args) {
        for (Object a : args) {
            if (a != null && V.c("X.055f").equals(a.getClass().getName())) {
                try {
                    Object v = XposedHelpers.getObjectField(a, V.f("X.055f", "A0x"));
                    return v instanceof Integer ? (Integer) v : -1;
                } catch (Throwable t) {
                    return -1;
                }
            }
        }
        return -1;
    }

    private static String sheetName(MethodData md) {
        for (String s : md.getUsingStrings()) {
            for (String name : SHEETS) {
                if (name.equals(s)) {
                    return name;
                }
            }
        }
        return SHEETS[0];
    }

    /** То, чьё меню строится: Media или ReelItem из аргументов, иначе из полей. */
    private static Object findTarget(Class<?> reelClass, XC_MethodHook.MethodHookParam param) {
        for (Object a : param.args) {
            if (MediaUrls.isMedia(a)) {
                return a;
            }
        }
        Object reel = findReel(reelClass, param);
        if (reel != null) {
            return reel;
        }
        for (Object a : param.args) {
            Object m = a == null ? null : MediaUrls.findMedia(a);
            if (m != null) {
                return m;
            }
        }
        return MediaUrls.findMedia(param.thisObject);
    }

    /** ReelItem из аргументов метода, из полей this или из полей аргументов. */
    private static Object findReel(Class<?> reelClass, XC_MethodHook.MethodHookParam param) {
        for (Object a : param.args) {
            if (reelClass.isInstance(a)) {
                return a;
            }
        }
        List<Object> holders = new ArrayList<>();
        holders.add(param.thisObject);
        for (Object a : param.args) {
            holders.add(a);
        }
        for (Object h : holders) {
            if (h == null) {
                continue;
            }
            Field f = fieldOfType(h.getClass(), REEL_ITEM_CLASS);
            if (f != null) {
                try {
                    Object v = f.get(h);
                    if (v != null) {
                        return v;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static Field fieldOfType(Class<?> c, String typeName) {
        for (Field f : c.getDeclaredFields()) {
            if (f.getType().getName().equals(typeName)) {
                f.setAccessible(true);
                return f;
            }
        }
        return null;
    }

    // --- скачивание --------------------------------------------------------

    /** Пункт меню: подпись, что делать по нажатию и иконка (имя drawable Instagram). */
    static final class Item {
        final String label;
        final Runnable action;
        final String icon;

        Item(String label, Runnable action) {
            this(label, action, "instagram_download_pano_outline_24");
        }

        Item(String label, Runnable action, String icon) {
            this.label = label;
            this.action = action;
            this.icon = icon;
        }
    }

    /**
     * Подпись поста (caption) -- модель комментария X.0AJg (XDTCommentDict), текст --
     * её геттер Dom() (D7I()/DjY() -- это id). Сам Media отдаёт её геттером без параметров. Имена зашиты под 453.
     */
    static final String CAPTION_CLASS = V.c("X.0AJg");
    static final String CAPTION_TEXT = V.m("X.0AJg", "Dom");

    static String captionText(Object media) {
        if (media == null) {
            return null;
        }
        for (Method m : media.getClass().getMethods()) {
            if (m.getParameterTypes().length != 0 || !m.getReturnType().getName().equals(CAPTION_CLASS)) {
                continue;
            }
            try {
                Object caption = m.invoke(media);
                if (caption != null) {
                    Object text = XposedHelpers.callMethod(caption, CAPTION_TEXT);
                    if (text instanceof String && !((String) text).isEmpty()) {
                        return (String) text;
                    }
                }
            } catch (Throwable t) {
                ModuleEntry.Log.e("copy: caption lookup failed", t);
            }
        }
        return null;
    }

    /** Пункты листа «⋯»: скачивание и, если есть подпись, «Копировать текст». */
    static List<Item> sheetItems(Object media, int current) {
        List<Item> out = ModSettings.on(ModSettings.DOWNLOAD)
                ? menuItems(media, current) : new ArrayList<>();
        final String text = ModSettings.on(ModSettings.COPY_TEXT) ? captionText(media) : null;
        if (text != null) {
            out.add(new Item(L.t("Копировать текст"), () -> copy(text), "instagram_copy_pano_outline_24"));
        }
        return out;
    }

    static void copy(final String text) {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                android.content.ClipboardManager cm = (android.content.ClipboardManager)
                        appContext().getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Instagram", text));
                Toast.makeText(appContext(), L.t("Текст скопирован"), Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                ModuleEntry.Log.e("copy failed", t);
            }
        });
    }

    static List<Item> menuItems(Object media) {
        return menuItems(media, -1);
    }

    /**
     * Пункты для поста: просто «Скачать», а у карусели -- «Скачать это фото
     * (k из N)» и «Скачать все (N)». Если номер текущего слайда неизвестен
     * ({@code current} < 0), вместо первого -- по пункту на каждый слайд.
     */
    static List<Item> menuItems(Object media, int current) {
        List<Item> out = new ArrayList<>();
        List<MediaUrls.Url> urls = new ArrayList<>();
        try {
            if (media != null) {
                urls = MediaUrls.extract(media);
            }
        } catch (Throwable t) {
            ModuleEntry.Log.e("download: extract failed", t);
        }
        final List<MediaUrls.Url> all = urls;
        if (all.size() <= 1) {
            out.add(new Item(L.t(LABEL), () -> download(all, null)));
            return out;
        }
        if (current >= 0 && current < all.size()) {
            final int n = current;
            String kind = all.get(n).video ? L.t("видео") : L.t("фото");
            out.add(new Item(L.t(LABEL) + L.t(" это ") + kind + " (" + (n + 1) + L.t(" из ") + all.size() + ")",
                    () -> download(all, n)));
            out.add(new Item(L.t(LABEL) + L.t(" все (") + all.size() + ")", () -> download(all, null)));
            return out;
        }
        out.add(new Item(L.t(LABEL) + L.t(" все (") + all.size() + ")", () -> download(all, null)));
        for (int i = 0; i < all.size(); i++) {
            final int n = i;
            String kind = all.get(i).video ? L.t("видео") : L.t("фото");
            out.add(new Item(L.ru() ? LABEL + " " + (i + 1) + "-е " + kind : L.t(LABEL) + " " + kind + " " + (i + 1), () -> download(all, n)));
        }
        return out;
    }

    /** Всё из поста (для родного пункта DOWNLOAD). */
    static void start(final Object media) {
        // Обход графа объектов может занять десятки миллисекунд -- не на UI-потоке.
        new Thread(() -> download(MediaUrls.extract(media), null), "igmod-extract").start();
    }

    /** Ставит в DownloadManager все файлы {@code urls} или только номер {@code only}. */
    static void download(final List<MediaUrls.Url> urls, final Integer only) {
        new Thread(() -> {
            try {
                if (urls.isEmpty()) {
                    ModuleEntry.Log.e("download: no URLs", null);
                    toast(L.t("Не нашёл ссылку на файл"));
                    return;
                }
                Context ctx = appContext();
                DownloadManager dm = (DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE);
                String stamp = String.valueOf(System.currentTimeMillis());
                int count = 0;
                for (int i = 0; i < urls.size(); i++) {
                    if (only != null && only != i) {
                        continue;
                    }
                    MediaUrls.Url u = urls.get(i);
                    String base = "ig_" + stamp + (urls.size() > 1 ? "_" + (i + 1) : "");
                    if (u.manifest != null) {
                        toast(L.t("Скачиваю видео…"));
                        DashDownloader.save(ctx, u.manifest, base);
                        toast(L.t("Видео сохранено"));
                        continue;
                    }
                    String name = base + extension(u.url);
                    String dir = u.video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES;
                    DownloadManager.Request r = new DownloadManager.Request(Uri.parse(u.url))
                            .setTitle(name)
                            .setNotificationVisibility(
                                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                            .setDestinationInExternalPublicDir(dir, "Instagram/" + name);
                    dm.enqueue(r);
                    count++;
                    ModuleEntry.Log.i("download: " + (u.video ? "video " : "image ") + u.area
                            + " -> " + dir + "/Instagram/" + name + " " + shorten(u.url));
                }
                if (count > 0) {
                    toast(count == 1 ? L.t("Скачиваю…") : L.t("Скачиваю ") + count + L.t(" файл(ов)…"));
                }
            } catch (Throwable t) {
                ModuleEntry.Log.e("download failed", t);
                toast(L.t("Ошибка скачивания: ") + t.getClass().getSimpleName());
            }
        }, "igmod-download").start();
    }

    private static String extension(String url) {
        String path = url.indexOf('?') > 0 ? url.substring(0, url.indexOf('?')) : url;
        int dot = path.lastIndexOf('.');
        return dot > path.lastIndexOf('/') ? path.substring(dot) : ".jpg";
    }

    private static String shorten(String url) {
        int q = url.indexOf('?');
        return q > 0 ? url.substring(0, q) : url;
    }

    private static Context appContext() {
        return (Context) XposedHelpers.callStaticMethod(
                XposedHelpers.findClass("android.app.ActivityThread", null), "currentApplication");
    }

    private static void toast(final String msg) {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                Toast.makeText(appContext(), msg, Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {
            }
        });
    }
}
