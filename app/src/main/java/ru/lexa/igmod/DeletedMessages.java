package ru.lexa.igmod;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.json.JSONObject;
import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Удалённые сообщения в директе: если собеседник отозвал сообщение, оно
 * остаётся в чате с пометкой 🗑 и записывается в журнал (настройки мода ->
 * «Удалённые сообщения»).
 *
 * Instagram 453 убирает сообщение из чата одним методом хранилища директа
 * X.00NP.Grx(DirectThreadKey, Integer, id, clientContext, boolean): находит запись
 * чата (A0U), в ней сообщение (04z2.A0I(id)), удаляет его из памяти и с диска.
 * Метод находим по строке "Client context should not be null if messageId is null.",
 * вспомогательные -- по вызовам из него:
 *   запись чата -- (DirectThreadKey) -> X в том же классе;
 *   сообщение   -- (String) -> Y в классе записи;
 *   «моё ли»    -- Y.(User) -> boolean (сравнивает отправителя);
 *   текущий пользователь -- static (UserSession) -> User.
 * Своё сообщение удаляется как обычно; чужое -- не удаляем.
 */
final class DeletedMessages {

    private DeletedMessages() {
    }

    private static final String ANCHOR = "Client context should not be null if messageId is null.";
    private static final String DTK = "com.instagram.model.direct.DirectThreadKey";
    private static final String SESSION = "com.instagram.common.session.UserSession";
    private static final String MARK = "🗑 ";
    static final String LOG_FILE = "igmod_deleted.jsonl";

    // Общие с экспортом переписки (HiddenChats).
    static Method entryLookup;
    static Method messageLookup;
    static Method isSender;
    static Method userOf;
    static Field storeSession;
    /** Хранилище директа (X.00NP) -- запоминаем при любом удалении или сборке списка чатов. */
    static volatile Object store;

    static boolean install(DexKitBridge bridge, ClassLoader loader) {
        try {
            for (MethodData md : bridge.findMethod(FindMethod.create().matcher(
                    MethodMatcher.create().usingStrings(ANCHOR)))) {
                if (!md.isMethod()) {
                    continue;
                }
                Method remove = md.getMethodInstance(loader);
                Class<?>[] p = remove.getParameterTypes();
                if (p.length != 5 || !p[0].getName().equals(DTK) || p[1] != Integer.class
                        || p[2] != String.class || p[3] != String.class) {
                    continue;
                }
                if (resolve(md, remove, loader)) {
                    hook(remove);
                    ModuleEntry.Log.i("deleted: hooked " + remove);
                    return true;
                }
            }
            ModuleEntry.Log.e("deleted: remove method not found", null);
        } catch (Throwable t) {
            ModuleEntry.Log.e("deleted: setup failed", t);
        }
        return false;
    }

    private static boolean resolve(MethodData md, Method remove, ClassLoader loader) throws Exception {
        Class<?> store = remove.getDeclaringClass();
        Class<?> session = XposedHelpers.findClass(SESSION, loader);
        List<Method> calls = new ArrayList<>();
        for (MethodData m : md.getInvokes()) {
            try {
                if (m.isMethod()) {
                    calls.add(m.getMethodInstance(loader));
                }
            } catch (Throwable ignored) {
            }
        }
        for (Method m : calls) {
            Class<?>[] p = m.getParameterTypes();
            Class<?> r = m.getReturnType();
            if (m.getDeclaringClass() == store && !Modifier.isStatic(m.getModifiers()) && p.length == 1
                    && p[0].getName().equals(DTK) && !r.isPrimitive() && r != String.class) {
                entryLookup = m;
            } else if (Modifier.isStatic(m.getModifiers()) && p.length == 1 && p[0] == session
                    && r.getName().equals(MediaUrls.USER_CLASS)) {
                userOf = m;
            } else if (!Modifier.isStatic(m.getModifiers()) && r == boolean.class && p.length == 1
                    && p[0].getName().equals(MediaUrls.USER_CLASS)) {
                isSender = m;
            }
        }
        if (entryLookup == null || userOf == null || isSender == null) {
            ModuleEntry.Log.e("deleted: helpers entry=" + entryLookup + " user=" + userOf
                    + " sender=" + isSender, null);
            return false;
        }
        Class<?> message = isSender.getDeclaringClass();
        for (Method m : calls) {
            Class<?>[] p = m.getParameterTypes();
            if (m.getDeclaringClass() == entryLookup.getReturnType() && p.length == 1 && p[0] == String.class
                    && message.isAssignableFrom(m.getReturnType())) {
                messageLookup = m;
            }
        }
        for (Field f : store.getDeclaredFields()) {
            if (f.getType() == session && !Modifier.isStatic(f.getModifiers())) {
                storeSession = f;
            }
        }
        if (messageLookup == null || storeSession == null) {
            ModuleEntry.Log.e("deleted: message=" + messageLookup + " session=" + storeSession, null);
            return false;
        }
        for (Method m : new Method[]{entryLookup, messageLookup, isSender, userOf}) {
            m.setAccessible(true);
        }
        storeSession.setAccessible(true);
        return true;
    }

    private static void hook(Method remove) {
        XposedBridge.hookMethod(remove, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                store = param.thisObject;
                if (!ModSettings.on(ModSettings.KEEP_DELETED) || !(param.args[2] instanceof String)) {
                    return;
                }
                try {
                    Object entry = entryLookup.invoke(param.thisObject, param.args[0]);
                    Object msg = entry == null ? null : messageLookup.invoke(entry, param.args[2]);
                    if (msg == null) {
                        return;
                    }
                    Object me = userOf.invoke(null, storeSession.get(param.thisObject));
                    if (me == null || (Boolean) isSender.invoke(msg, me)) {
                        return; // своё -- удаляем как обычно
                    }
                    param.setResult(null);
                    keep(entry, msg, (String) param.args[2]);
                } catch (Throwable t) {
                    ModuleEntry.Log.e("deleted: check failed", t);
                }
            }
        });
    }

    private static final Set<String> SEEN = Collections.synchronizedSet(new java.util.HashSet<String>());

    private static void keep(Object entry, Object msg, String id) {
        if (!SEEN.add(id)) {
            return;
        }
        Object[] body = new Object[3]; // объект, поле, текст
        findBody(msg, 0, Collections.newSetFromMap(new IdentityHashMap<>()), body);
        String text = (String) body[2];
        String sender = senderName(entry, msg);
        if (body[0] != null && !text.startsWith(MARK)) {
            try {
                ((Field) body[1]).set(body[0], MARK + text);
            } catch (Throwable ignored) {
            }
        }
        ModuleEntry.Log.i("deleted: kept message from " + sender + (text != null ? " (text)" : " (media)"));
        if (MediaDownload.DEBUG) {
            dump(msg);
        }
        try {
            JSONObject o = new JSONObject();
            o.put("time", System.currentTimeMillis() / 1000);
            o.put("from", sender);
            o.put("text", text != null ? text : L.t("[фото, видео или вложение]"));
            Context app = (Context) XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("android.app.ActivityThread", null), "currentApplication");
            try (FileOutputStream out = new FileOutputStream(new File(app.getFilesDir(), LOG_FILE), true)) {
                out.write((o.toString() + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable t) {
            ModuleEntry.Log.e("deleted: log write failed", t);
        }
    }

    /** Отправитель: участник чата, для которого «моё ли» отвечает «да». */
    private static String senderName(Object entry, Object msg) {
        List<Object> users = new ArrayList<>();
        collectUsers(entry, 0, Collections.newSetFromMap(new IdentityHashMap<>()), users);
        for (Object u : users) {
            try {
                if ((Boolean) isSender.invoke(msg, u)) {
                    String name = username(u);
                    if (name != null) {
                        return name;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return "?";
    }

    private static void collectUsers(Object o, int depth, Set<Object> seen, List<Object> out) {
        if (o == null || depth > 3 || !seen.add(o) || out.size() > 50) {
            return;
        }
        if (o instanceof Iterable) {
            int n = 0;
            for (Object x : (Iterable<?>) o) {
                if (n++ > 50) {
                    break;
                }
                collectUsers(x, depth + 1, seen, out);
            }
            return;
        }
        String cn = o.getClass().getName();
        if (cn.equals(MediaUrls.USER_CLASS)) {
            out.add(o);
            return;
        }
        if (!cn.startsWith("X.") && !cn.startsWith("com.instagram.")) {
            return;
        }
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive() || f.getType() == String.class) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    collectUsers(f.get(o), depth + 1, seen, out);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Имя пользователя: getUsername(), если есть, иначе строковые поля вида логина. */
    private static String username(Object user) {
        try {
            return (String) user.getClass().getMethod("getUsername").invoke(user);
        } catch (Throwable ignored) {
        }
        for (Method m : user.getClass().getMethods()) {
            if (m.getParameterTypes().length == 0 && m.getReturnType() == String.class
                    && m.getName().toLowerCase().contains("username")) {
                try {
                    return (String) m.invoke(user);
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    /** Текст сообщения: самая длинная «человеческая» строка в его графе объектов. */
    static void findBody(Object o, int depth, Set<Object> seen, Object[] best) {
        if (o == null || depth > 2 || !seen.add(o)) {
            return;
        }
        String cn = o.getClass().getName();
        if (!cn.startsWith("X.") && !cn.startsWith("com.instagram.") || cn.equals(MediaUrls.USER_CLASS)) {
            return;
        }
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) {
                    continue;
                }
                Object v;
                try {
                    f.setAccessible(true);
                    v = f.get(o);
                } catch (Throwable e) {
                    continue;
                }
                if (v instanceof String) {
                    String s = (String) v;
                    if (looksLikeText(s) && (best[2] == null || s.length() > ((String) best[2]).length())) {
                        best[0] = o;
                        best[1] = f;
                        best[2] = s;
                    }
                } else if (v != null) {
                    findBody(v, depth + 1, seen, best);
                }
            }
        }
    }

    private static boolean looksLikeText(String s) {
        // Служебные строки вложений: длинные, без пробелов, из букв-цифр (id, токены, base64).
        if (s.indexOf(' ') < 0 && s.length() > 8 && s.matches("[A-Za-z0-9_+/=.:-]+")) {
            return false;
        }
        if (s.length() < 1 || s.startsWith("mid.") || s.contains("://") || s.matches("[0-9_.:-]+")
                || s.matches("[a-z0-9_]+") || s.matches("[A-Z0-9_]+")) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetter(s.charAt(i)) || Character.getType(s.charAt(i)) == Character.OTHER_SYMBOL) {
                return true;
            }
        }
        return false;
    }

    private static void dump(Object msg) {
        for (Class<?> c = msg.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType() == String.class && !Modifier.isStatic(f.getModifiers())) {
                    try {
                        f.setAccessible(true);
                        ModuleEntry.Log.i("deleted: " + c.getName() + "." + f.getName() + " = " + f.get(msg));
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    /** Записи журнала, новые сверху. */
    static List<JSONObject> read(Context ctx) {
        List<JSONObject> out = new ArrayList<>();
        try {
            File f = new File(ctx.getFilesDir(), LOG_FILE);
            if (!f.exists()) {
                return out;
            }
            for (String line : new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    StandardCharsets.UTF_8).split("\n")) {
                if (!line.isEmpty()) {
                    out.add(0, new JSONObject(line));
                }
            }
        } catch (Throwable t) {
            ModuleEntry.Log.e("deleted: log read failed", t);
        }
        return out;
    }

    static void clear(Context ctx) {
        new File(ctx.getFilesDir(), LOG_FILE).delete();
    }
}
