package ru.lexa.igmod;

import android.content.res.Resources;
import android.view.MotionEvent;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.result.ClassData;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Точное время по нажатию: нажали на «20 часов назад» -- всплывает
 * «6 ноября 2026, 14:32».
 *
 * Все «N назад» в Instagram собирает один статический форматтер
 * (X.03di.A08 в 453): (Resources, стиль, self, Integer, double a, double b, boolean×4)
 * -> String, где для «назад» a -- момент события, b -- сейчас. Класс находим по
 * строкам "%d:%02d:%02d", "MMM d", метод -- по сигнатуре. Запоминаем недавние
 * результаты: текст -> момент.
 *
 * Сам текст надписи не меняем: Instagram рисует его из заранее собранной
 * раскладки, setText на экран не попадает. Поэтому по касанию (TextView.onTouchEvent)
 * ищем в надписи известный «N назад» и показываем дату всплывающей подсказкой.
 * Момент берём у поста вокруг надписи (число в секундах в его полях, согласное с
 * «N назад»), иначе -- последний момент, для которого форматтер выдал этот текст.
 */
final class ExactTime {

    private ExactTime() {
    }

    private static final Map<String, Long> RECENT = new LinkedHashMap<String, Long>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> e) {
            return size() > 300;
        }
    };

    static boolean install(DexKitBridge bridge, ClassLoader loader) {
        try {
            Method formatter = null;
            for (ClassData cd : bridge.findClass(FindClass.create().matcher(
                    ClassMatcher.create().usingStrings("%d:%02d:%02d", "MMM d")))) {
                formatter = findFormatter(cd.getInstance(loader));
                if (formatter != null) {
                    break;
                }
            }
            if (formatter == null) {
                ModuleEntry.Log.e("time: formatter not found", null);
                return false;
            }
            XposedBridge.hookMethod(formatter, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object r = param.getResult();
                    if (!(r instanceof String)) {
                        return;
                    }
                    double a = (Double) param.args[4];
                    double b = (Double) param.args[5];
                    double now = System.currentTimeMillis() / 1000d;
                    if (Math.abs(b - now) > 300 || a <= 0 || a > b) {
                        return; // обратный отсчёт или длительность
                    }
                    synchronized (RECENT) {
                        RECENT.put((String) r, (long) a);
                    }
                }
            });
            XposedHelpers.findAndHookMethod(TextView.class, "onTouchEvent", MotionEvent.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    MotionEvent e = (MotionEvent) param.args[0];
                    if (e.getActionMasked() != MotionEvent.ACTION_UP || e.getEventTime() - e.getDownTime() > 400
                            || !ModSettings.on(ModSettings.EXACT_TIME)) {
                        return;
                    }
                    try {
                        if (onTap((TextView) param.thisObject, e)) {
                            param.setResult(true);
                        }
                    } catch (Throwable t) {
                        ModuleEntry.Log.e("time: tap failed", t);
                    }
                }
            });
            ModuleEntry.Log.i("time: hooked " + formatter);
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("time: setup failed", t);
            return false;
        }
    }

    private static Method findFormatter(Class<?> c) {
        for (Method m : c.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType() != String.class || p.length != 10
                    || p[0] != Resources.class || (p[3] != Integer.class && p[3] != c)
                    || p[4] != double.class || p[5] != double.class) {
                continue;
            }
            return m;
        }
        return null;
    }

    /** Касание надписи: если в ней «N назад» и нажали именно на него -- подсказка с датой. */
    private static boolean onTap(TextView v, MotionEvent e) {
        CharSequence cs = v.getText();
        if (cs == null || cs.length() > 200) {
            return false;
        }
        String text = cs.toString();
        String rel = null;
        Long recent = null;
        synchronized (RECENT) {
            for (Map.Entry<String, Long> en : RECENT.entrySet()) {
                if (text.contains(en.getKey()) && (rel == null || en.getKey().length() > rel.length())) {
                    rel = en.getKey();
                    recent = en.getValue();
                }
            }
        }
        if (rel == null) {
            return onDateTap(v, e, text);
        }
        // В той же надписи бывает «Показать перевод» -- его касание не перехватываем.
        if (v.getLayout() != null) {
            int at = v.getOffsetForPosition(e.getX(), e.getY());
            int start = text.indexOf(rel);
            if (at >= 0 && (at < start || at > start + rel.length())) {
                return false;
            }
        }
        Long ts = fromPost(v, rel);
        long when = ts != null ? ts : recent;
        Toast.makeText(v.getContext(), format(when), Toast.LENGTH_LONG).show();
        ModuleEntry.Log.i("time: shown" + (ts != null ? " (post)" : " (recent)"));
        return true;
    }

    private static final String[] MONTHS = {"января", "февраля", "марта", "апреля", "мая", "июня", "июля",
            "августа", "сентября", "октября", "ноября", "декабря"};
    private static final String[] MONTHS_EN = {"January", "February", "March", "April", "May", "June", "July",
            "August", "September", "October", "November", "December"};
    /** «22 октября», «22 October» или «October 22». */
    private static final java.util.regex.Pattern DATE = java.util.regex.Pattern.compile(
            "\\b(\\d{1,2}) (" + String.join("|", MONTHS) + "|" + String.join("|", MONTHS_EN) + ")"
                    + "|\\b(" + String.join("|", MONTHS_EN) + ") (\\d{1,2})\\b");

    private static int month(String name) {
        int i = java.util.Arrays.asList(MONTHS).indexOf(name);
        return i >= 0 ? i : java.util.Arrays.asList(MONTHS_EN).indexOf(name);
    }

    /** Старые посты подписаны датой («22 октября») -- показываем её с годом и временем. */
    private static boolean onDateTap(TextView v, MotionEvent e, String text) {
        java.util.regex.Matcher m = DATE.matcher(text);
        if (!m.find()) {
            return false;
        }
        if (v.getLayout() != null) {
            int at = v.getOffsetForPosition(e.getX(), e.getY());
            if (at >= 0 && (at < m.start() || at > m.end())) {
                return false;
            }
        }
        boolean monthFirst = m.group(3) != null;
        int day = Integer.parseInt(m.group(monthFirst ? 4 : 1));
        int month = month(m.group(monthFirst ? 3 : 2));
        for (Object root : FeedButton.roots(v)) {
            Object media = MediaUrls.findNearest(root, MediaUrls::isMedia, 6);
            if (media == null) {
                continue;
            }
            long[] found = {0};
            scanDate(media, 0, Collections.newSetFromMap(new IdentityHashMap<>()), day, month, found);
            if (found[0] > 0) {
                Toast.makeText(v.getContext(), format(found[0]), Toast.LENGTH_LONG).show();
                return true;
            }
        }
        return false;
    }

    private static void scanDate(Object o, int depth, Set<Object> seen, int day, int month, long[] found) {
        if (o == null || depth > 2 || !seen.add(o)) {
            return;
        }
        String cn = o.getClass().getName();
        if (!cn.startsWith("X.") && !cn.startsWith("com.instagram.") || cn.equals(MediaUrls.USER_CLASS)) {
            return;
        }
        java.util.Calendar c = java.util.Calendar.getInstance();
        long now = System.currentTimeMillis() / 1000;
        for (Class<?> k = o.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                Object x;
                try {
                    f.setAccessible(true);
                    x = f.get(o);
                } catch (Throwable t) {
                    continue;
                }
                if (x instanceof Long || x instanceof Integer || x instanceof Double) {
                    long t = ((Number) x).longValue();
                    if (t > 1_000_000_000_000_000L) {
                        t /= 1_000_000;
                    } else if (t > 1_000_000_000_000L) {
                        t /= 1000;
                    }
                    if (t < 1_200_000_000L || t > now) {
                        continue;
                    }
                    c.setTimeInMillis(t * 1000);
                    if (c.get(java.util.Calendar.DAY_OF_MONTH) == day && c.get(java.util.Calendar.MONTH) == month
                            && t > found[0]) {
                        found[0] = t;
                    }
                } else if (x != null && !f.getType().isPrimitive() && !(x instanceof String)) {
                    scanDate(x, depth + 1, seen, day, month, found);
                }
            }
        }
    }

    static String format(long seconds) {
        Locale loc = Locale.getDefault().getLanguage().equals("ru") ? new Locale("ru") : Locale.getDefault();
        return new SimpleDateFormat("d MMMM yyyy, HH:mm", loc).format(new Date(seconds * 1000));
    }

    // ---------- момент публикации из поста ----------

    /** Момент публикации поста вокруг надписи, если он согласуется с «N назад». */
    private static Long fromPost(TextView v, String rel) {
        long unit = unitOf(rel);
        if (unit == 0) {
            return null;
        }
        long age = numberOf(rel) * unit;
        long now = System.currentTimeMillis() / 1000;
        for (Object root : FeedButton.roots(v)) {
            Object media = MediaUrls.findNearest(root, MediaUrls::isMedia, 6);
            if (media == null) {
                continue;
            }
            long[] best = {0, Long.MAX_VALUE};
            scan(media, 0, Collections.newSetFromMap(new IdentityHashMap<>()), now, age, unit, best);
            return best[0] > 0 ? best[0] : null;
        }
        return null;
    }

    /** Ищет в графе объектов число-метку времени (с, мс или мкс), ближайшее к now - age. */
    private static void scan(Object o, int depth, Set<Object> seen, long now, long age, long unit, long[] best) {
        if (o == null || depth > 2 || !seen.add(o)) {
            return;
        }
        String cn = o.getClass().getName();
        if (!cn.startsWith("X.") && !cn.startsWith("com.instagram.") || cn.equals(MediaUrls.USER_CLASS)) {
            return;
        }
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                Object x;
                try {
                    f.setAccessible(true);
                    x = f.get(o);
                } catch (Throwable t) {
                    continue;
                }
                if (x instanceof Long || x instanceof Integer || x instanceof Double) {
                    long t = ((Number) x).longValue();
                    if (t > 1_000_000_000_000_000L) {
                        t /= 1_000_000;
                    } else if (t > 1_000_000_000_000L) {
                        t /= 1000;
                    }
                    long d = now - t;
                    long miss = Math.abs(d - age);
                    if (d >= 0 && miss <= unit && miss < best[1]) {
                        best[0] = t;
                        best[1] = miss;
                    }
                } else if (x != null && !f.getType().isPrimitive() && !(x instanceof String)) {
                    scan(x, depth + 1, seen, now, age, unit, best);
                }
            }
        }
    }

    private static long numberOf(String rel) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(rel);
        return m.find() ? Long.parseLong(m.group(1)) : 1;
    }

    private static long unitOf(String rel) {
        String r = rel.toLowerCase();
        if (r.contains("сек") || r.contains("sec")) return 1;
        if (r.contains("мин") || r.contains("min")) return 60;
        if (r.contains("час") || r.contains("ч.") || r.contains("hour")) return 3600;
        if (r.contains("нед") || r.contains("week")) return 7 * 86400;
        if (r.contains("дн") || r.contains("ден") || r.contains("day")) return 86400;
        return 0;
    }
}
