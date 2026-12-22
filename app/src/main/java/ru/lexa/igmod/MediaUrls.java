package ru.lexa.igmod;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pulls downloadable CDN URLs out of an Instagram {@code Media} object.
 *
 * Field names of the media model ({@code X.06cl} in 453) are obfuscated and
 * change every release, so instead of reading {@code image_versions2} /
 * {@code video_versions} by name we walk the object graph and collect every
 * string that looks like an Instagram CDN media URL. Each URL is scored by the
 * width x height ints sitting next to it (that is how image candidates and
 * video versions are shaped), and the biggest one wins.
 *
 * Carousel children are {@code Media} objects themselves; they are not walked
 * into but returned separately, so a carousel yields one file per slide.
 */
final class MediaUrls {

    private MediaUrls() {
    }

    static final String MEDIA_CLASS = V.c("com.instagram.feed.media.Media");
    static final String USER_CLASS = V.c("com.instagram.user.model.User");

    private static final int MAX_DEPTH = 7;
    private static final int MAX_OBJECTS = 6000;
    /** Media -> модель поста -> список carousel_media -> слайд. */
    private static final int CHILD_DEPTH = 3;

    /** Class-name fragments we never walk into: other people's avatars, sprites, previews. */
    private static final String[] SKIP = {
            "User", "Sprite", "Additional", "Comment", "Friendship", "Profile",
            "Location", "Sticker", "Product", "Music", "Facepile",
            // Media держит ссылку на сессию, а через неё -- на MediaCache со всеми
            // загруженными постами. Туда заходить нельзя.
            "Cache", "Session", "Store",
    };

    /** Models whose names lost their meaning in newer versions, with the name SKIP was written for. */
    private static final String[][] RENAMED = {
            {USER_CLASS, "User"},
            {V.c("com.instagram.user.model.UserCache"), "UserCache"},
            {V.c("com.instagram.feed.media.MediaCache"), "MediaCache"},
    };

    static boolean skipped(String name, String[] skipNames) {
        for (String[] r : RENAMED) {
            if (r[0].equals(name)) {
                name = r[1];
                break;
            }
        }
        for (String s : skipNames) {
            if (name.contains(s)) {
                return true;
            }
        }
        return false;
    }

    static final class Url {
        final String url;
        final long area;
        final boolean video;
        /** DASH-манифест вместо прямой ссылки (url == null), см. {@link DashDownloader}. */
        final String manifest;

        Url(String url, long area, boolean video) {
            this(url, area, video, null);
        }

        Url(String url, long area, boolean video, String manifest) {
            this.url = url;
            this.area = area;
            this.video = video;
            this.manifest = manifest;
        }
    }

    /** Best file per item: one entry for a single post, one per slide for a carousel. */
    static List<Url> extract(Object media) {
        List<Url> out = new ArrayList<>();
        Walk root = new Walk(media);
        root.walk(media, 0);
        // Слайды карусели лежат прямо в модели поста (carousel_media), поэтому
        // берём только неглубоко вложенные Media; глубже -- репосты, связанные
        // публикации и т.п. У карусели есть и своя картинка (обложка = первый
        // слайд), так что при наличии слайдов качаем слайды. Видео-пост и сторис
        // с видео -- всегда один свой файл.
        Url own = root.best();
        if (own != null && (own.video || root.children.isEmpty())) {
            out.add(own);
        } else {
            for (Object child : root.children) {
                Walk w = new Walk(child);
                w.walk(child, 0);
                Url best = w.best();
                if (best != null) {
                    out.add(best);
                }
            }
            if (out.isEmpty() && own != null) {
                out.add(own);
            }
        }
        return out;
    }

    /** Finds a {@code Media} in {@code obj}'s fields, or one level deeper. */
    static Object findMedia(Object obj) {
        if (obj == null) {
            return null;
        }
        if (isMedia(obj)) {
            return obj;
        }
        List<Object> next = new ArrayList<>();
        for (Field f : fields(obj.getClass())) {
            Object v = get(f, obj);
            if (v == null) {
                continue;
            }
            if (isMedia(v)) {
                return v;
            }
            String n = v.getClass().getName();
            if (n.startsWith("X.") || n.startsWith("com.instagram.")) {
                next.add(v);
            }
        }
        for (Object v : next) {
            for (Field f : fields(v.getClass())) {
                Object w = get(f, v);
                if (w != null && isMedia(w)) {
                    return w;
                }
            }
        }
        return null;
    }

    /**
     * Обход в ширину от {@code root}: первый объект, для которого {@code match}
     * истинно. Нужен для Litho-строк ленты: пост там спрятан в дереве компонентов.
     */
    static Object findNearest(Object root, java.util.function.Predicate<Object> match, int maxDepth) {
        return findNearest(root, match, maxDepth, SKIP);
    }

    /** То же, но с собственным списком классов, в которые не заходим. */
    static Object findNearest(Object root, java.util.function.Predicate<Object> match, int maxDepth,
                              String[] skipNames) {
        IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
        List<Object> level = new ArrayList<>();
        level.add(root);
        for (int depth = 0; depth <= maxDepth && !level.isEmpty(); depth++) {
            List<Object> next = new ArrayList<>();
            for (Object o : level) {
                if (o == null || seen.put(o, Boolean.TRUE) != null || seen.size() > MAX_OBJECTS) {
                    continue;
                }
                if (match.test(o)) {
                    return o;
                }
                if (o instanceof Collection) {
                    int i = 0;
                    for (Object e : (Collection<?>) o) {
                        if (i++ > 50) {
                            break;
                        }
                        next.add(e);
                    }
                    continue;
                }
                if (o instanceof Object[]) {
                    Object[] arr = (Object[]) o;
                    for (int i = 0; i < arr.length && i < 50; i++) {
                        next.add(arr[i]);
                    }
                    continue;
                }
                String name = o.getClass().getName();
                if (!(name.startsWith("X.") || name.startsWith("com.instagram.")
                        || name.startsWith("com.facebook.litho."))) {
                    continue;
                }
                if (skipped(name, skipNames)) {
                    continue;
                }
                for (Field f : fields(o.getClass())) {
                    if (f.getType().isPrimitive()) {
                        continue;
                    }
                    Object v = get(f, o);
                    if (v != null && !(v instanceof String) && !(v instanceof Number)
                            && !(v instanceof android.view.View && depth > 0)) {
                        next.add(v);
                    }
                }
            }
            level = next;
        }
        return null;
    }


    /** Путь CDN у аватарок: t51.<число>-19 (у постов -15, у сторис -15/-16). */
    private static final java.util.regex.Pattern PROFILE_PIC =
            java.util.regex.Pattern.compile("/t51\\.\\d+-19/");

    /**
     * Самая большая аватарка пользователя. Ссылки аватарок -- CDN-пути
     * "t51.<число>-19"; полноразмерная лежит в hd_profile_pic_url_info рядом с
     * шириной и высотой, обычная (150 px) -- просто строкой. Обходим только
     * этого пользователя: в его полях бывают другие (взаимные подписчики и т.п.).
     */
    static Url profilePic(Object user) {
        Url hd = hdProfilePic(user);
        if (hd != null) {
            return hd;
        }
        IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
        List<Object> level = new ArrayList<>();
        level.add(user);
        Url best = null;
        for (int depth = 0; depth <= 4 && !level.isEmpty(); depth++) {
            List<Object> next = new ArrayList<>();
            for (Object o : level) {
                if (o == null || seen.put(o, Boolean.TRUE) != null || seen.size() > MAX_OBJECTS) {
                    continue;
                }
                if (o instanceof Collection) {
                    next.addAll((Collection<?>) o);
                    continue;
                }
                String name = o.getClass().getName();
                if (!(name.startsWith("X.") || name.startsWith("com.instagram."))
                        || (o != user && USER_CLASS.equals(name))
                        || name.contains("Session") || name.contains("Cache")) {
                    continue;
                }
                for (Field f : fields(o.getClass())) {
                    if (f.getType().isPrimitive()) {
                        continue;
                    }
                    Object v = get(f, o);
                    if (v instanceof String) {
                        String s = (String) v;
                        if (isMediaUrl(s) && PROFILE_PIC.matcher(s).find()) {
                            long a = area(o);
                            if (a == 0) {
                                a = sizeInUrl(s);
                            }
                            if (best == null || a > best.area) {
                                best = new Url(s, a, false);
                            }
                        }
                    } else if (v != null && !(v instanceof Number) && !(v instanceof Boolean)) {
                        next.add(v);
                    }
                }
            }
            level = next;
        }
        return best;
    }

    /**
     * В 453 User -- модель Pando: поля живут в нативном хранилище, обход Java-полей
     * видит только аватарку 150 px. Полноразмерную (hd_profile_pic_url_info) отдаёт
     * геттер без параметров, возвращающий ProfilePicUrlInfo (в 453 -- User.A1F()).
     * Ищем его по типу, а у результата -- строковый геттер со ссылкой аватарки.
     */
    private static Url hdProfilePic(Object user) {
        if (user == null || !USER_CLASS.equals(user.getClass().getName())) {
            return null;
        }
        for (java.lang.reflect.Method m : user.getClass().getMethods()) {
            if (m.getParameterTypes().length != 0
                    || !m.getReturnType().getName().endsWith("ProfilePicUrlInfo")) {
                continue;
            }
            try {
                Object info = m.invoke(user);
                if (info == null) {
                    continue;
                }
                String url = null;
                long a = 0, b = 0;
                for (java.lang.reflect.Method g : info.getClass().getMethods()) {
                    if (g.getParameterTypes().length != 0 || g.getDeclaringClass() == Object.class) {
                        continue;
                    }
                    Class<?> t = g.getReturnType();
                    if (t == String.class) {
                        Object v = g.invoke(info);
                        if (v instanceof String && isMediaUrl((String) v)
                                && PROFILE_PIC.matcher((String) v).find()) {
                            url = (String) v;
                        }
                    } else if (t == Integer.class || t == int.class) {
                        Object v = g.invoke(info);
                        if (v instanceof Integer && (Integer) v >= 16 && (Integer) v <= 10000) {
                            int n = (Integer) v;
                            if (n > a) {
                                b = a;
                                a = n;
                            } else if (n > b) {
                                b = n;
                            }
                        }
                    }
                }
                if (url != null) {
                    // Размер неизвестен -- всё равно это самая большая версия.
                    return new Url(url, a * b > 0 ? a * b : Long.MAX_VALUE, false);
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** "s150x150" / "p320x320" из параметров ссылки -> площадь; 0, если размера нет. */
    private static long sizeInUrl(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[sp](\\d{2,4})x(\\d{2,4})").matcher(s);
        return m.find() ? Long.parseLong(m.group(1)) * Long.parseLong(m.group(2)) : 0;
    }

    static boolean isMedia(Object o) {
        return o != null && MEDIA_CLASS.equals(o.getClass().getName());
    }

    private static final class Walk {
        final Object root;
        final IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
        final List<Url> urls = new ArrayList<>();
        final List<Object> children = new ArrayList<>();
        /** Путь полей до текущего объекта (для отладки). */
        String path = "";

        Walk(Object root) {
            this.root = root;
        }

        void walk(Object obj, int depth) {
            if (obj == null || depth > MAX_DEPTH || seen.size() > MAX_OBJECTS
                    || seen.put(obj, Boolean.TRUE) != null) {
                return;
            }
            if (obj instanceof Collection) {
                int i = 0;
                for (Object e : (Collection<?>) obj) {
                    if (i++ > 300) {
                        break;
                    }
                    walk(e, depth + 1);
                }
                return;
            }
            if (obj instanceof Map) {
                for (Object e : ((Map<?, ?>) obj).values()) {
                    walk(e, depth + 1);
                }
                return;
            }
            if (obj instanceof Object[]) {
                for (Object e : (Object[]) obj) {
                    walk(e, depth + 1);
                }
                return;
            }
            if (obj != root && isMedia(obj)) {
                if (MediaDownload.DEBUG) {
                    ModuleEntry.Log.i("debug: nested Media at depth " + depth + " via " + path);
                }
                if (depth <= CHILD_DEPTH && !children.contains(obj)) {
                    children.add(obj);
                }
                return;
            }
            String name = obj.getClass().getName();
            if (!(name.startsWith("X.") || name.startsWith("com.instagram."))) {
                return;
            }
            if (skipped(name, SKIP)) {
                return;
            }
            for (Field f : fields(obj.getClass())) {
                Class<?> t = f.getType();
                if (t.isPrimitive()) {
                    continue;
                }
                Object v = get(f, obj);
                if (v instanceof String) {
                    String s = (String) v;
                    if (isMediaUrl(s)) {
                        urls.add(new Url(s, area(obj), isVideo(s)));
                    } else if (s.startsWith("<?xml") && s.contains("<MPD")) {
                        // Рилсы часто приходят без video_versions, только с DASH-манифестом.
                        // area 0: прямая ссылка на видео, если есть, всё равно выиграет.
                        urls.add(new Url(null, 0, true, s));
                    }
                } else if (v != null && !(v instanceof Number) && !(v instanceof Boolean)) {
                    String saved = path;
                    path = saved + "/" + obj.getClass().getName() + "." + f.getName();
                    walk(v, depth + 1);
                    path = saved;
                }
            }
        }

        /** Video beats image (a video post also carries its cover frame); then by size. */
        Url best() {
            Url best = null;
            for (Url u : urls) {
                if (best == null
                        || (u.video && !best.video)
                        || (u.video == best.video && u.area > best.area)) {
                    best = u;
                }
            }
            return best;
        }
    }

    static boolean isMediaUrl(String s) {
        if (!s.startsWith("https://")) {
            return false;
        }
        if (!(s.contains("cdninstagram.com") || s.contains("fbcdn.net"))) {
            return false;
        }
        String path = s.indexOf('?') > 0 ? s.substring(0, s.indexOf('?')) : s;
        return path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".webp")
                || path.endsWith(".heic") || path.endsWith(".png") || path.endsWith(".mp4");
    }

    static boolean isVideo(String s) {
        String path = s.indexOf('?') > 0 ? s.substring(0, s.indexOf('?')) : s;
        return path.endsWith(".mp4");
    }

    /** width x height from the int fields next to the URL; 0 if there are none. */
    private static long area(Object holder) {
        long a = 0, b = 0;
        for (Field f : fields(holder.getClass())) {
            Object v = get(f, holder);
            if (!(v instanceof Integer)) {
                continue;
            }
            int n = (Integer) v;
            if (n < 16 || n > 10000) {
                continue;
            }
            if (n > a) {
                b = a;
                a = n;
            } else if (n > b) {
                b = n;
            }
        }
        return a * b;
    }

    private static final Map<Class<?>, List<Field>> FIELDS = new ConcurrentHashMap<>();

    private static List<Field> fields(Class<?> c) {
        List<Field> cached = FIELDS.get(c);
        if (cached != null) {
            return cached;
        }
        List<Field> out = new ArrayList<>();
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            String n = k.getName();
            if (n.startsWith("java.") || n.startsWith("android.") || n.startsWith("kotlin.")) {
                break;
            }
            Field[] declared;
            try {
                declared = k.getDeclaredFields();
            } catch (Throwable t) {
                // Поле с типом из более нового Android (напр. OnBackInvokedDispatcher
                // на Android 12) -- NoClassDefFoundError на весь класс. Пропускаем.
                continue;
            }
            for (Field f : declared) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    out.add(f);
                } catch (Throwable ignored) {
                }
            }
        }
        FIELDS.put(c, out);
        return out;
    }

    private static Object get(Field f, Object o) {
        try {
            return f.get(o);
        } catch (Throwable t) {
            return null;
        }
    }
}
