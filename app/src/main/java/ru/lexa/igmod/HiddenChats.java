package ru.lexa.igmod;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import org.json.JSONObject;
import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Скрытые чаты и экспорт переписки.
 *
 * В открытом чате долгое нажатие на имя собеседника в шапке -- меню «Скрыть
 * чат» / «Экспорт переписки». Скрытые чаты пропадают из списка директа и
 * открываются из настроек мода по PIN-коду.
 *
 * Открытый чат: фрагмент переписки получает DirectThreadKey в аргументах --
 * ловим его в Fragment.performResume. Список директа собирает
 * X.00NP.A0V (строка "DirectThreadStoreImpl.getSortedCopyOfThreadSummaries"),
 * из результата убираем строки скрытых чатов. Список обновляем через
 * notifyFolderChange (метод (enum)->void класса со строкой
 * "DirectThreadStoreImpl.notifyFolderChange").
 *
 * Экспорт берёт сообщения, загруженные в память (прокрутите чат вверх, чтобы
 * выгрузить больше), и сохраняет текстовый файл в «Загрузки».
 */
final class HiddenChats {

    private HiddenChats() {
    }

    private static final String DTK = "com.instagram.model.direct.DirectThreadKey";
    private static final String PREFS = "igmod_hidden_chats";

    private static volatile Object currentKey;
    private static volatile java.lang.ref.WeakReference<Object> currentOwner;
    private static volatile Object folderStore;
    private static Method folderRefresh;

    static boolean install(DexKitBridge bridge, ClassLoader loader) {
        try {
            installThreadTracker(loader);
            boolean inbox = installInboxFilter(bridge, loader);
            installRefresh(bridge, loader);
            installHeaderMenu();
            return inbox;
        } catch (Throwable t) {
            ModuleEntry.Log.e("hidden: setup failed", t);
            return false;
        }
    }

    // ---------- какой чат открыт ----------

    private static void installThreadTracker(ClassLoader loader) {
        XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                resumed = new java.lang.ref.WeakReference<>((Activity) param.thisObject);
            }
        });
        Class<?> fragment = XposedHelpers.findClass("androidx.fragment.app.Fragment", loader);
        XposedHelpers.findAndHookMethod(fragment, "performResume", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Object key = keyOf(XposedHelpers.callMethod(param.thisObject, "getArguments"));
                if (key == null && param.thisObject.getClass().getName().startsWith("X.")) {
                    // Экран переписки держит ключ чата в своих полях, а не в аргументах.
                    key = findKey(param.thisObject, 1, java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
                }
                if (key != null) {
                    currentKey = key;
                    currentOwner = new java.lang.ref.WeakReference<>(param.thisObject);
                }
            }
        });
        XposedHelpers.findAndHookMethod(fragment, "performPause", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                java.lang.ref.WeakReference<Object> owner = currentOwner;
                if (owner != null && owner.get() == param.thisObject) {
                    currentKey = null;
                }
            }
        });
    }

    private static Object keyOf(Object args) {
        return findKey(args, 0, java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
    }

    /** DirectThreadKey в аргументах фрагмента: прямо, во вложенном Bundle или в полях (до 3 уровней). */
    private static Object findKey(Object o, int depth, java.util.Set<Object> seen) {
        if (o == null || depth > 3 || seen.size() > 600 || !seen.add(o)) {
            return null;
        }
        if (o.getClass().getName().equals(DTK)) {
            return o;
        }
        if (o instanceof Bundle) {
            Bundle b = (Bundle) o;
            try {
                for (String k : b.keySet()) {
                    Object r = findKey(b.get(k), depth + 1, seen);
                    if (r != null) {
                        return r;
                    }
                }
            } catch (Throwable ignored) {
            }
            return null;
        }
        String cn = o.getClass().getName();
        if (!cn.startsWith("X.") && !cn.startsWith("com.instagram.")) {
            return null;
        }
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive() || f.getType() == String.class) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object r = findKey(f.get(o), depth + 1, seen);
                    if (r != null) {
                        return r;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    /** Id чата: первая непустая строка DirectThreadKey. */
    static String threadId(Object key) {
        if (key == null) {
            return null;
        }
        for (Field f : key.getClass().getDeclaredFields()) {
            if (f.getType() == String.class && !Modifier.isStatic(f.getModifiers())) {
                try {
                    f.setAccessible(true);
                    Object v = f.get(key);
                    if (v instanceof String && !((String) v).isEmpty()) {
                        return (String) v;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    // ---------- список директа ----------

    private static boolean installInboxFilter(DexKitBridge bridge, ClassLoader loader) throws Exception {
        int n = 0;
        for (MethodData md : bridge.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                .usingStrings("DirectThreadStoreImpl.getSortedCopyOfThreadSummaries")))) {
            if (!md.isMethod()) {
                continue;
            }
            Method m = md.getMethodInstance(loader);
            if (!List.class.isAssignableFrom(m.getReturnType()) || Modifier.isStatic(m.getModifiers())) {
                continue;
            }
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    DeletedMessages.store = param.thisObject;
                    Object r = param.getResult();
                    if (!(r instanceof List) || hidden().isEmpty()) {
                        return;
                    }
                    List<?> list = (List<?>) r;
                    ArrayList<Object> kept = new ArrayList<>(list.size());
                    for (Object row : list) {
                        String id = rowThreadId(row);
                        if (id == null || !isHidden(id)) {
                            kept.add(row);
                        }
                    }
                    if (kept.size() != list.size()) {
                        param.setResult(kept);
                    }
                }
            });
            n++;
        }
        ModuleEntry.Log.i("hidden: inbox hooks " + n);
        return n > 0;
    }

    private static final Map<Class<?>, Object> ROW_ACCESS = new java.util.HashMap<>();

    /** Id чата строки списка: поле или метод без аргументов с типом DirectThreadKey. */
    private static String rowThreadId(Object row) {
        Object how;
        synchronized (ROW_ACCESS) {
            how = ROW_ACCESS.get(row.getClass());
            if (how == null && !ROW_ACCESS.containsKey(row.getClass())) {
                how = findKeyAccess(row.getClass());
                ROW_ACCESS.put(row.getClass(), how);
            }
        }
        try {
            if (how instanceof Field) {
                return threadId(((Field) how).get(row));
            }
            if (how instanceof Method) {
                return threadId(((Method) how).invoke(row));
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object findKeyAccess(Class<?> c) {
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && f.getType().getName().equals(DTK)) {
                    f.setAccessible(true);
                    return f;
                }
            }
        }
        for (Method m : c.getMethods()) {
            if (m.getParameterTypes().length == 0 && m.getReturnType().getName().equals(DTK)) {
                return m;
            }
        }
        return null;
    }

    private static void installRefresh(DexKitBridge bridge, ClassLoader loader) throws Exception {
        for (MethodData md : bridge.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                .usingStrings("DirectThreadStoreImpl.notifyFolderChange")))) {
            Class<?> type = md.getMethodInstance(loader).getDeclaringClass();
            for (Method m : type.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (!Modifier.isStatic(m.getModifiers()) && m.getReturnType() == void.class
                        && p.length == 1 && p[0].isEnum()) {
                    m.setAccessible(true);
                    folderRefresh = m;
                }
            }
            XposedBridge.hookAllConstructors(type, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    folderStore = param.thisObject;
                }
            });
            return;
        }
    }

    private static void refreshInbox() {
        try {
            if (folderRefresh != null && folderStore != null) {
                for (Object folder : folderRefresh.getParameterTypes()[0].getEnumConstants()) {
                    folderRefresh.invoke(folderStore, folder);
                }
            }
        } catch (Throwable t) {
            ModuleEntry.Log.e("hidden: refresh failed", t);
        }
    }

    // ---------- меню в шапке чата ----------

    private static int headerTitleId;

    private static void installHeaderMenu() {
        XposedHelpers.findAndHookMethod(View.class, "onAttachedToWindow", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                View v = (View) param.thisObject;
                if (!(v instanceof TextView) || v.getId() == View.NO_ID) {
                    return;
                }
                if (headerTitleId == 0) {
                    headerTitleId = v.getResources().getIdentifier("header_title", "id", Branding.ORIGINAL);
                }
                if (v.getId() == headerTitleId) {
                    v.setOnLongClickListener(HiddenChats::onHeaderLongClick);
                }
            }
        });
    }

    private static boolean onHeaderLongClick(View v) {
        final Object key = currentKey;
        final String id = threadId(key);
        Activity act = activityOf(v.getContext());
        if (id == null || act == null) {
            ModuleEntry.Log.i("hidden: header long-press, chat unknown (key=" + (key != null) + ", ctx="
                    + v.getContext().getClass().getSimpleName() + ")");
            return false;
        }
        final Activity a = act;
        final String title = ((TextView) v).getText().toString().trim();
        final boolean hidden = isHidden(id);
        Ui.Sheet s = new Ui.Sheet(a).title(title, null);
        if (hidden) {
            s.item("instagram_eye_pano_outline_24", L.t("Вернуть чат в директ"), () -> setHidden(a, id, title, false));
        } else {
            s.item("instagram_eye_off_pano_outline_24", L.t("Скрыть чат"), L.t("Пропадёт из директа, открыть -- по PIN"),
                    false, () -> withPin(a, true, () -> {
                        setHidden(a, id, title, true);
                        a.onBackPressed();
                    }));
        }
        s.item("instagram_download_pano_outline_24", L.t("Экспорт переписки"), L.t("Текстовый файл в «Загрузки»"), false,
                () -> export(a, key, title));
        s.show();
        return true;
    }

    static Activity activityOf(Context c) {
        while (c instanceof android.content.ContextWrapper) {
            if (c instanceof Activity) {
                return (Activity) c;
            }
            c = ((android.content.ContextWrapper) c).getBaseContext();
        }
        // У экранов Instagram свой контекст, не ведущий к Activity -- берём открытую.
        java.lang.ref.WeakReference<Activity> r = resumed;
        return r != null ? r.get() : null;
    }

    private static volatile java.lang.ref.WeakReference<Activity> resumed;

    // ---------- хранение и PIN ----------

    private static SharedPreferences prefs() {
        Context app = (Context) XposedHelpers.callStaticMethod(
                XposedHelpers.findClass("android.app.ActivityThread", null), "currentApplication");
        return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Скрытые чаты: id -> название. */
    static Map<String, String> hidden() {
        Map<String, String> out = new TreeMap<>();
        try {
            JSONObject o = new JSONObject(prefs().getString("chats", "{}"));
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                out.put(k, o.getString(k));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static boolean isHidden(String id) {
        return ModSettings.on(ModSettings.HIDDEN_CHATS) && hidden().containsKey(id);
    }

    private static void setHidden(Context ctx, String id, String title, boolean hide) {
        try {
            JSONObject o = new JSONObject(prefs().getString("chats", "{}"));
            if (hide) {
                o.put(id, title);
            } else {
                o.remove(id);
            }
            prefs().edit().putString("chats", o.toString()).apply();
        } catch (Throwable t) {
            ModuleEntry.Log.e("hidden: save failed", t);
        }
        refreshInbox();
        Toast.makeText(ctx, hide ? L.t("Чат скрыт. Найти его: настройки мода → «Скрытые чаты»")
                : L.t("Чат снова в директе"), Toast.LENGTH_LONG).show();
    }

    private static String hash(String pin) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(("naurgram:" + pin).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Throwable t) {
            return pin;
        }
    }

    /** Спрашивает PIN (или задаёт новый, если его ещё нет) и выполняет действие. */
    private static void withPin(final Context ctx, boolean allowCreate, final Runnable then) {
        final String saved = prefs().getString("pin", null);
        if (saved == null && !allowCreate) {
            return;
        }
        Ui.pin(ctx, saved == null ? L.t("Придумайте PIN") : L.t("Введите PIN"),
                saved == null ? L.t("4–8 цифр. Нужен, чтобы открыть скрытые чаты") : L.t("Для скрытых чатов"),
                pin -> {
                    if (saved == null) {
                        if (pin.length() < 4 || pin.length() > 8) {
                            Toast.makeText(ctx, L.t("Нужно от 4 до 8 цифр"), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        prefs().edit().putString("pin", hash(pin)).apply();
                        then.run();
                    } else if (saved.equals(hash(pin))) {
                        then.run();
                    } else {
                        Toast.makeText(ctx, L.t("Неверный PIN"), Toast.LENGTH_SHORT).show();
                    }
                });
    }

    /** Список скрытых чатов из настроек мода (после PIN). */
    static void showHidden(final Context ctx) {
        if (prefs().getString("pin", null) == null) {
            Ui.message(ctx, L.t("Скрытые чаты"),
                    L.t("Пока нет. Откройте чат, удерживайте имя собеседника вверху и выберите «Скрыть чат»."));
            return;
        }
        withPin(ctx, false, () -> {
            final Map<String, String> chats = hidden();
            final List<String> ids = new ArrayList<>(chats.keySet());
            String[] names = new String[ids.size()];
            for (int i = 0; i < names.length; i++) {
                names[i] = chats.get(ids.get(i));
            }
            if (names.length == 0) {
                Ui.message(ctx, L.t("Скрытые чаты"), L.t("Пусто"));
                return;
            }
            Ui.Sheet b = new Ui.Sheet(ctx).title(L.t("Скрытые чаты"), names.length + L.t(" шт."));
            for (int i = 0; i < names.length; i++) {
                final int k = i;
                b.item("instagram_lock_pano_outline_24", names[i], () -> new Ui.Sheet(ctx).title(names[k], null)
                        .item("instagram_app_messenger_outline_24", L.t("Открыть чат"), () -> open(ctx, ids.get(k)))
                        .item("instagram_eye_pano_outline_24", L.t("Вернуть в директ"),
                                () -> setHidden(ctx, ids.get(k), names[k], false))
                        .show());
            }
            b.show();
        });
    }

    private static void open(Context ctx, String threadId) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.instagram.com/direct/t/" + threadId + "/"))
                    .setPackage(ctx.getPackageName());
            ctx.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(ctx, L.t("Не получилось открыть чат"), Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- экспорт ----------

    private static void export(Context ctx, Object key, String title) {
        try {
            Object store = DeletedMessages.store;
            if (store == null || DeletedMessages.entryLookup == null) {
                Toast.makeText(ctx, L.t("Директ ещё не загрузился"), Toast.LENGTH_SHORT).show();
                return;
            }
            Object entry = DeletedMessages.entryLookup.invoke(store, key);
            Object me = DeletedMessages.userOf.invoke(null, DeletedMessages.storeSession.get(store));
            Class<?> msgClass = DeletedMessages.isSender.getDeclaringClass();
            Map<Long, String> lines = new TreeMap<>();
            Map<Object, Boolean> seen = new IdentityHashMap<>();
            SimpleDateFormat f = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault());
            for (Class<?> c = entry.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field fl : c.getDeclaredFields()) {
                    if (Modifier.isStatic(fl.getModifiers()) || !List.class.isAssignableFrom(fl.getType())) {
                        continue;
                    }
                    fl.setAccessible(true);
                    Object v = fl.get(entry);
                    if (!(v instanceof List)) {
                        continue;
                    }
                    for (Object m : new ArrayList<>((List<?>) v)) {
                        if (!msgClass.isInstance(m) || seen.put(m, true) != null) {
                            continue;
                        }
                        long t = timeOf(m);
                        Object[] body = new Object[3];
                        DeletedMessages.findBody(m, 0, Collections.newSetFromMap(new IdentityHashMap<>()), body);
                        boolean mine = me != null && (Boolean) DeletedMessages.isSender.invoke(m, me);
                        String text = body[2] != null ? (String) body[2] : L.t("[фото, видео или вложение]");
                        long k = t * 1000 + lines.size();
                        lines.put(k, (t > 0 ? f.format(new Date(t)) : "?") + "  " + (mine ? L.t("Я") : title) + ": " + text);
                    }
                }
            }
            if (lines.isEmpty()) {
                Toast.makeText(ctx, L.t("Нет загруженных сообщений"), Toast.LENGTH_SHORT).show();
                return;
            }
            StringBuilder sb = new StringBuilder(L.t("Переписка с ") + title + "\n\n");
            for (String l : lines.values()) {
                sb.append(l).append('\n');
            }
            String name = "chat_" + title.replaceAll("[^\\p{L}\\p{N}._-]", "_") + "_"
                    + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date()) + ".txt";
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
            Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            try (OutputStream out = ctx.getContentResolver().openOutputStream(uri)) {
                out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
            Toast.makeText(ctx, L.t("Сохранено в «Загрузки»: ") + name + " (" + lines.size() + L.t(" сообщ.)"),
                    Toast.LENGTH_LONG).show();
            ModuleEntry.Log.i("hidden: exported " + lines.size() + " messages");
        } catch (Throwable t) {
            ModuleEntry.Log.e("hidden: export failed", t);
            Toast.makeText(ctx, L.t("Не получилось сохранить"), Toast.LENGTH_SHORT).show();
        }
    }

    /** Время сообщения в мс: long-поле похожее на метку времени (мкс или мс). */
    private static long timeOf(Object m) {
        for (Class<?> c = m.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType() != long.class && f.getType() != Long.class || Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object v = f.get(m);
                    if (!(v instanceof Long)) {
                        continue;
                    }
                    long x = (Long) v;
                    if (x > 1_300_000_000_000_000L && x < 2_500_000_000_000_000L) {
                        return x / 1000;
                    }
                    if (x > 1_300_000_000_000L && x < 2_500_000_000_000L) {
                        return x;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return 0;
    }
}
