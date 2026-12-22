package ru.lexa.igmod;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.Base64;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.json.JSONObject;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Быстрая отправка и закреплённые контакты.
 *
 * 1. Удерживаете «Поделиться» (самолётик) -- меню из 4 контактов: сначала
 *    закреплённые, потом кому чаще пересылаете, потом верх родного списка Instagram.
 *    Выбрали -- пост уходит этому контакту.
 * 2. В родном окне «Поделиться» закреплённые стоят первыми.
 *
 * Отправка идёт через окно «Поделиться» (DirectShareSheetFragment): его
 * GGU(DirectShareTarget, текст, int, int, int) -- кнопка «Отправить» у строки
 * получателя. Открываем окно обычным нажатием на самолётик, на onResume вызываем
 * GGU с выбранным получателем и закрываем окно.
 *
 * Список получателей окно отдаёт адаптеру X.0K0n.A0l(List основной, ...); у
 * адаптера в A05 -- строка поиска. Без поиска ставим закреплённых в начало
 * (кого нет в списке -- восстанавливаем из сохранённого) и запоминаем порядок
 * Instagram как «частые».
 *
 * Получатель хранится целиком (DirectShareTarget -- Parcelable) в
 * SharedPreferences "igmod_quickshare".
 */
final class QuickShare {

    private QuickShare() {
    }

    private static final String SHEET = "instagram.features.direct.fragment.sharesheet.DirectShareSheetFragment";
    private static final String TARGET = "com.instagram.model.direct.DirectShareTarget";
    private static final String ADAPTER = V.c("X.0K0n");
    private static final Set<String> SHARE_DESCRIPTIONS = new HashSet<>(Arrays.asList(
            "Поделиться", "Отправить", "Share", "Send"));
    private static final String[] SHARE_PREFIXES = {"Отправить публикацию", "Send post", "Поделиться.", "Share."};
    private static final int SHOWN = 4;
    /** Больше на дуге не помещается. */
    private static final int MAX_FAN = 8;
    private static final int RANKED = 24;
    /** Версия подписей: 2 -- название группы из A0K/A0L, фото группы A03. */
    private static final int LABELS_VERSION = 3;

    /** Поля PendingRecipient: имя и ник. */
    private static final String FULL_NAME = V.f("PendingRecipient", "A0C");
    private static final String USERNAME = V.f("PendingRecipient", "A0F");

    private static Method send;
    private static Class<?> targetClass;
    private static ClassLoader loader;
    private static volatile Object pending;
    private static volatile String pendingName;
    private static volatile long pendingAt;
    private static volatile String pendingId;
    private static volatile String pendingPic;
    private static WeakReference<View> sheetView;
    private static Method fillMethod;
    private static WeakReference<Object> lastAdapter;
    private static Object[] lastArgs;
    private static int shareId = -1;

    static boolean install(ClassLoader cl) {
        loader = cl;
        try {
            Class<?> sheet = XposedHelpers.findClass(SHEET, cl);
            targetClass = XposedHelpers.findClass(TARGET, cl);
            for (Method m : sheet.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getName().equals(V.m("DirectShareSheetFragment", "GGU")) && p.length == 5 && p[0] == targetClass && p[1] == String.class) {
                    send = m;
                }
            }
            if (send == null) {
                ModuleEntry.Log.e("quickshare: send method not found", null);
                return false;
            }
            send.setAccessible(true);
            XposedBridge.hookMethod(send, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    remember(param.args[0]);
                }
            });
            XposedHelpers.findAndHookMethod(sheet, "onPause", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    sheetView = null;
                }
            });
            XposedHelpers.findAndHookMethod(sheet, "onResume", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Object v = XposedHelpers.callMethod(param.thisObject, "getView");
                        sheetView = v instanceof View ? new WeakReference<>((View) v) : null;
                        ModuleEntry.Log.i("quickshare: sheet resumed, view=" + (v != null ? v.getClass().getSimpleName() : "null"));
                        if (v instanceof View) {
                            scheduleCapture((View) v, 1200);
                            scheduleCapture((View) v, 3500);
                        }
                    } catch (Throwable ignored) {
                    }
                    final Object target = pending;
                    if (target == null) {
                        return;
                    }
                    pending = null;
                    if (android.os.SystemClock.uptimeMillis() - pendingAt > 5000) {
                        return; // окно открыли сами, много позже
                    }
                    final WeakReference<Object> frag = new WeakReference<>(param.thisObject);
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> sendNow(frag.get(), target), 700);
                }
            });
            XC_MethodHook attach = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    View v = (View) param.thisObject;
                    if (isShareButton(v) && !insideComposer(v)) {
                        v.setOnLongClickListener(QuickShare::onLongPress);
                    }
                }
            };
            XposedHelpers.findAndHookMethod(View.class, "onAttachedToWindow", attach);
            // Подпись у кнопки в ленте ставится после прикрепления к окну.
            XposedHelpers.findAndHookMethod(View.class, "setContentDescription", CharSequence.class, attach);
            hookAdapter(cl);
            hookBinder(cl);
            hookActivityTouch();
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("quickshare: setup failed", t);
            return false;
        }
    }

    private static boolean isShareButton(View v) {
        CharSequence cd = v.getContentDescription();
        if (cd != null) {
            String d = cd.toString();
            if (SHARE_DESCRIPTIONS.contains(d)) {
                return true;
            }
            for (String p : SHARE_PREFIXES) {
                if (d.startsWith(p)) {
                    return true;
                }
            }
        }
        if (v.getId() != View.NO_ID) {
            if (shareId == -1) {
                shareId = v.getResources().getIdentifier("row_feed_button_share", "id", Branding.ORIGINAL);
            }
            return v.getId() == shareId;
        }
        return false;
    }

    /** Кнопка «Отправить» в поле сообщения директа -- не наша (там родное удержание). */
    private static boolean insideComposer(View v) {
        for (Object p = v; p instanceof View; p = ((View) p).getParent()) {
            View x = (View) p;
            if (x.getId() != View.NO_ID) {
                try {
                    String n = x.getResources().getResourceEntryName(x.getId());
                    if (n.contains("composer") || n.contains("thread")) {
                        return true;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return false;
    }

    // ---------- закреплённые в окне «Поделиться» ----------

    private static void hookAdapter(ClassLoader cl) {
        try {
            Class<?> adapter = XposedHelpers.findClass(ADAPTER, cl);
            Method fill = null;
            for (Method m : adapter.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getName().equals(V.m("X.0K0n", "A0l")) && p.length == 7 && p[0] == List.class && p[6] == boolean.class) {
                    fill = m;
                }
            }
            if (fill == null) {
                ModuleEntry.Log.e("quickshare: adapter fill not found", null);
                return;
            }
            fill.setAccessible(true);
            fillMethod = fill;
            XposedBridge.hookMethod(fill, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!(param.args[0] instanceof List) || !ModSettings.on(ModSettings.QUICK_SHARE)) {
                        return;
                    }
                    Object q = null;
                    try {
                        q = XposedHelpers.getObjectField(param.thisObject, "A05");
                    } catch (Throwable ignored) {
                    }
                    if (q instanceof String && !((String) q).isEmpty()) {
                        try {
                            record((List<?>) param.args[0]); // найденные поиском -- тоже знаем в лицо
                        } catch (Throwable ignored) {
                        }
                        return; // идёт поиск -- порядок не трогаем
                    }
                    lastAdapter = new WeakReference<>(param.thisObject);
                    lastArgs = param.args.clone();
                    try {
                        param.args[0] = arrange((List<?>) param.args[0]);
                    } catch (Throwable t) {
                        ModuleEntry.Log.e("quickshare: arrange failed", t);
                    }
                }
            });
        } catch (Throwable t) {
            ModuleEntry.Log.e("quickshare: adapter hook failed", t);
        }
    }

    /** Запоминает незнакомых получателей из списка (без места в рейтинге). */
    private static void record(List<?> in) throws Exception {
        JSONObject all = load();
        boolean changed = false;
        int n = 0;
        for (Object o : in) {
            if (n++ >= RANKED || !targetClass.isInstance(o)) {
                continue;
            }
            String id = idOf(o);
            if (id == null || all.has(id)) {
                continue;
            }
            JSONObject e = new JSONObject();
            e.put("id", id);
            e.put("blob", save(o));
            String name = nameOf(o);
            e.put("name", name != null ? name : "?");
            labels(e, o);
            String pic = picOf(o);
            if (pic != null) {
                e.put("pic", pic);
            }
            all.put(id, e);
            changed = true;
        }
        if (changed) {
            prefs().edit().putString("targets", all.toString()).apply();
        }
    }

    /** Перестроить открытое окно «Поделиться» (после закрепления). */
    private static void refill() {
        try {
            Object ad = lastAdapter != null ? lastAdapter.get() : null;
            if (ad != null && lastArgs != null && fillMethod != null) {
                fillMethod.invoke(ad, lastArgs.clone());
            }
        } catch (Throwable t) {
            ModuleEntry.Log.e("quickshare: refill failed", t);
        }
    }

    /** Запоминает порядок Instagram и ставит закреплённых в начало. */
    private static List<Object> arrange(List<?> in) throws Exception {
        List<Object> out = new ArrayList<>(in);
        if (out.isEmpty()) {
            return out;
        }
        JSONObject all = load();
        boolean changed = false;
        // порядок Instagram -- «частые» по его мнению
        Set<String> ranked = new HashSet<>();
        int rank = 0;
        for (Object o : out) {
            if (rank >= RANKED) {
                break;
            }
            if (!targetClass.isInstance(o)) {
                continue;
            }
            String id = idOf(o);
            if (id == null) {
                continue;
            }
            ranked.add(id);
            JSONObject e = all.optJSONObject(id);
            if (e == null) {
                e = new JSONObject();
                e.put("id", id);
                e.put("blob", save(o));
                all.put(id, e);
                changed = true;
            }
            String pic = picOf(o);
            if (pic != null && !pic.equals(e.optString("pic"))) {
                if (isGroup(o) && e.has("pic")) {
                    Avatars.forget(id); // была аватарка участника, теперь фото группы (или наоборот)
                }
                e.put("pic", pic);
                changed = true;
            }
            String name = nameOf(o);
            if (name != null && !name.equals(e.optString("name"))) {
                e.put("name", name);
                changed = true;
            }
            if (!e.has("labels") || e.optInt("lv") != LABELS_VERSION || (isGroup(o) && !e.has("group"))) {
                labels(e, o);
                changed = true;
            }
            if (e.optInt("rank", -1) != rank) {
                e.put("rank", rank);
                changed = true;
            }
            rank++;
        }
        for (java.util.Iterator<String> it = all.keys(); it.hasNext(); ) {
            JSONObject e = all.getJSONObject(it.next());
            if (!ranked.contains(e.optString("id")) && e.has("rank")) {
                e.remove("rank");
                changed = true;
            }
        }
        if (changed) {
            prefs().edit().putString("targets", all.toString()).apply();
        }
        // закреплённые -- в начало, в порядке закрепления
        List<JSONObject> pins = new ArrayList<>();
        for (java.util.Iterator<String> it = all.keys(); it.hasNext(); ) {
            JSONObject e = all.getJSONObject(it.next());
            if (e.optBoolean("pinned")) {
                pins.add(e);
            }
        }
        pins.sort((a, b) -> Long.compare(a.optLong("pinnedAt"), b.optLong("pinnedAt")));
        List<Object> head = new ArrayList<>();
        for (JSONObject p : pins) {
            Object found = null;
            for (Object o : out) {
                if (targetClass.isInstance(o) && p.optString("id").equals(idOf(o))) {
                    found = o;
                    break;
                }
            }
            if (found != null) {
                out.remove(found);
            } else {
                found = restore(p.optString("blob"));
            }
            if (found != null) {
                head.add(found);
            }
        }
        out.addAll(0, head);
        return out;
    }

    // ---------- меню быстрой отправки ----------

    private static ShareFan fan;
    private static WeakReference<Activity> fanActivity;

    private static boolean onLongPress(final View button) {
        if (!ModSettings.on(ModSettings.QUICK_SHARE)) {
            return false;
        }
        final Activity a = HiddenChats.activityOf(button.getContext()) instanceof Activity
                ? (Activity) HiddenChats.activityOf(button.getContext()) : null;
        if (a == null) {
            return false;
        }
        final List<JSONObject> top = top();
        for (JSONObject o : top) {
            ModuleEntry.Log.i("quickshare: fan " + o.optString("name") + " group=" + o.optBoolean("group")
                    + " pic2=" + !o.optString("pic2").isEmpty() + " vpic=" + o.optBoolean("vpic")
                    + " cached=" + (Avatars.cached(o.optString("id") + "#v") != null));
        }
        if (top.isEmpty()) {
            Toast.makeText(a, L.t("Откройте «Поделиться» один раз -- здесь появятся частые контакты"),
                    Toast.LENGTH_LONG).show();
            return true;
        }
        for (JSONObject o : top) {
            if (o.optString("pic").isEmpty()) {
                Object t = restore(o.optString("blob"));
                String pic = t != null ? picOf(t) : null;
                if (pic != null) {
                    try {
                        o.put("pic", pic);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        int[] loc = new int[2];
        button.getLocationOnScreen(loc);
        float x = loc[0] + button.getWidth() / 2f;
        float y = loc[1] + button.getHeight() / 2f;
        List<JSONObject> items = new ArrayList<>(top);
        try {
            items.add(new JSONObject().put("id", ShareFan.PINS_ID).put("name", L.t("Закрепить контакты")));
        } catch (Throwable ignored) {
        }
        fan = ShareFan.show(a, items, x, y, o -> {
            if (ShareFan.PINS_ID.equals(o.optString("id"))) {
                choosePins(a);
                return;
            }
            Object target = restore(o.optString("blob"));
            if (target == null) {
                Toast.makeText(a, L.t("Не получилось, отправьте через «Поделиться»"), Toast.LENGTH_SHORT).show();
                return;
            }
            // Окно «Поделиться» откроется, отправит и закроется невидимо (Stealth).
            pending = target;
            pendingName = ShareFan.shortName(o);
            pendingId = o.optString("id");
            pendingPic = o.optString("pic");
            pendingAt = android.os.SystemClock.uptimeMillis();
            Stealth.begin(a);
            button.performClick(); // родное окно «Поделиться» -> onResume -> отправка
        });
        fanActivity = new WeakReference<>(a);
        // Кнопка и лента больше не получают этот жест.
        long now = android.os.SystemClock.uptimeMillis();
        MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, x, y, 0);
        a.getWindow().superDispatchTouchEvent(cancel);
        cancel.recycle();
        return true;
    }

    /** Пока веер открыт, все касания окна -- ему. */
    private static void hookActivityTouch() {
        XposedHelpers.findAndHookMethod(Activity.class, "dispatchTouchEvent", MotionEvent.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        ShareFan f = fan;
                        if (f == null) {
                            sheetTouch((Activity) param.thisObject, (MotionEvent) param.args[0], param);
                            return;
                        }
                        if (f.isClosing() || fanActivity == null || fanActivity.get() != param.thisObject) {
                            fan = null;
                            return;
                        }
                        f.touch((MotionEvent) param.args[0]);
                        param.setResult(true);
                    }
                });
        XposedHelpers.findAndHookMethod(Activity.class, "onPause", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                ShareFan f = fan;
                if (f != null && fanActivity != null && fanActivity.get() == param.thisObject) {
                    f.close();
                    fan = null;
                }
            }
        });
    }

    // ---------- закрепление удержанием контакта в «Поделиться» ----------

    private static Runnable sheetPending;
    private static boolean sheetSwallow;
    private static float sheetDownX;
    private static float sheetDownY;

    private static void sheetTouch(final Activity a, MotionEvent e, XC_MethodHook.MethodHookParam param) {
        final View sv = sheetView != null ? sheetView.get() : null;
        if (sv == null || !sv.isAttachedToWindow() || !ModSettings.on(ModSettings.QUICK_SHARE)) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN && sheetView != null && missLogs++ < 5) {
                ModuleEntry.Log.i("quickshare: sheet view gone (" + (sv == null ? "null" : "detached") + ")");
            }
            return;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                sheetSwallow = false;
                cancelSheet(sv);
                final JSONObject hit = contactAt(sv, e.getRawX(), e.getRawY());
                if (hit == null) {
                    return;
                }
                sheetDownX = e.getRawX();
                sheetDownY = e.getRawY();
                final long downTime = e.getDownTime();
                final float x = e.getX();
                final float y = e.getY();
                sheetPending = () -> {
                    sheetPending = null;
                    sheetSwallow = true;
                    MotionEvent c = MotionEvent.obtain(downTime, android.os.SystemClock.uptimeMillis(),
                            MotionEvent.ACTION_CANCEL, x, y, 0);
                    a.getWindow().superDispatchTouchEvent(c);
                    c.recycle();
                    sv.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                    pinSheet(a, hit);
                };
                sv.postDelayed(sheetPending, 450);
                return;
            case MotionEvent.ACTION_MOVE:
                float slop = 12 * a.getResources().getDisplayMetrics().density;
                if (Math.abs(e.getRawX() - sheetDownX) > slop || Math.abs(e.getRawY() - sheetDownY) > slop) {
                    cancelSheet(sv);
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                cancelSheet(sv);
                scheduleCapture(sv, 900); // после прокрутки видны другие группы
                break;
            default:
                break;
        }
        if (sheetSwallow) {
            param.setResult(true);
        }
    }

    private static void cancelSheet(View sv) {
        if (sheetPending != null) {
            sv.removeCallbacks(sheetPending);
            sheetPending = null;
        }
    }

    /** Контакт под пальцем: ищем подпись с известным именем рядом с точкой касания. */
    private static JSONObject contactAt(View root, float x, float y) {
        JSONObject all = load();
        boolean refreshed = false;
        java.util.Map<String, JSONObject> byText = new java.util.HashMap<>();
        for (java.util.Iterator<String> it = all.keys(); it.hasNext(); ) {
            JSONObject e = all.optJSONObject(it.next());
            if (e == null) {
                continue;
            }
            if (!e.has("labels") || e.optInt("lv") != LABELS_VERSION) {
                Object t = restore(e.optString("blob"));
                if (t != null) {
                    labels(e, t);
                    fixGroup(e, t);
                    refreshed = true;
                }
            }
            org.json.JSONArray ls = e.optJSONArray("labels");
            for (int i = 0; ls != null && i < ls.length(); i++) {
                putLabel(byText, ls.optString(i), e);
            }
            String n = e.optString("name");
            int k = n.indexOf(" (@");
            if (k > 0) {
                putLabel(byText, n.substring(0, k), e);
                putLabel(byText, n.substring(k + 3, n.length() - 1), e);
            } else {
                putLabel(byText, n.startsWith("@") ? n.substring(1) : n, e);
            }
        }
        if (refreshed) {
            prefs().edit().putString("targets", all.toString()).apply();
        }
        float dp = root.getResources().getDisplayMetrics().density;
        JSONObject[] best = {null};
        float[] bestD = {Float.MAX_VALUE};
        findLabels(root, byText, x, y, dp, best, bestD);
        if (best[0] == null && missLogs++ < 5) {
            StringBuilder sb = new StringBuilder();
            nearTexts(root, x, y, dp, sb);
            ModuleEntry.Log.i("quickshare: no contact under finger, texts: " + sb);
        }
        return best[0];
    }

    /** Подпись без невидимых символов: NBSP и место под галочку, направляющие метки, лишние пробелы. */
    static String norm(String t) {
        return t == null ? "" : t.replaceAll("[\\p{Z}\\s\\p{Cf}\\uFFFC]+", " ").trim();
    }

    private static void putLabel(java.util.Map<String, JSONObject> m, String label, JSONObject e) {
        String k = norm(label);
        if (k.length() > 0 && k.matches("(?s).*[\\p{L}\\p{N}].*")) {
            m.put(k, e);
        }
    }

    /** Точное совпадение; если Instagram обрезал подпись («Аня, Петя, Ва…») -- по началу. */
    private static JSONObject lookup(java.util.Map<String, JSONObject> m, String text) {
        String t = norm(text);
        JSONObject e = m.get(t);
        if (e != null || t.isEmpty()) {
            return e;
        }
        String head = null;
        if (t.endsWith("…")) {
            head = t.substring(0, t.length() - 1).trim();
        } else if (t.endsWith("...")) {
            head = t.substring(0, t.length() - 3).trim();
        }
        if (head == null || head.length() < 3) {
            return null;
        }
        for (java.util.Map.Entry<String, JSONObject> en : m.entrySet()) {
            if (en.getKey().startsWith(head)) {
                return en.getValue();
            }
        }
        return null;
    }

    private static int missLogs;

    private static void nearTexts(View v, float x, float y, float dp, StringBuilder sb) {
        if (v.getVisibility() != View.VISIBLE) {
            return;
        }
        if (v instanceof android.widget.TextView) {
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            if (Math.abs(loc[1] + v.getHeight() / 2f - y) < 150 * dp) {
                CharSequence t = ((android.widget.TextView) v).getText();
                StringBuilder esc = new StringBuilder();
                for (int i = 0; t != null && i < t.length() && i < 60; i++) {
                    char ch = t.charAt(i);
                    esc.append(ch >= 0x20 && ch < 0x7f || Character.isLetter(ch) ? String.valueOf(ch)
                            : "<" + Integer.toHexString(ch) + ">");
                }
                sb.append('[').append(esc).append("] ");
            }
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                nearTexts(g.getChildAt(i), x, y, dp, sb);
            }
        }
    }

    private static void findLabels(View v, java.util.Map<String, JSONObject> byText, float x, float y, float dp,
                                   JSONObject[] best, float[] bestD) {
        if (v.getVisibility() != View.VISIBLE) {
            return;
        }
        if (v instanceof android.widget.TextView) {
            CharSequence t = ((android.widget.TextView) v).getText();
            JSONObject e = t != null ? lookup(byText, t.toString()) : null;
            if (e != null) {
                int[] loc = new int[2];
                v.getLocationOnScreen(loc);
                float cx = loc[0] + v.getWidth() / 2f;
                float cy = loc[1] + v.getHeight() / 2f;
                float dx = Math.abs(x - cx);
                float dy = y - cy;
                boolean grid = dx < 64 * dp && dy > -130 * dp && dy < 30 * dp; // аватарка над подписью
                boolean row = Math.abs(dy) < 32 * dp; // строка списка
                float d = (float) Math.hypot(dx, dy);
                if ((grid || row) && d < bestD[0]) {
                    bestD[0] = d;
                    best[0] = e;
                }
            }
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                findLabels(g.getChildAt(i), byText, x, y, dp, best, bestD);
            }
        }
    }

    // ---------- аватарки групп: как их рисует сам Instagram ----------

    /*
     * Фото группы в DirectShareTarget нет (A03 заполняется только из JSON-кэша),
     * окно «Поделиться» берёт его из треда. Поэтому снимаем готовую аватарку
     * с экрана: фото группы или пару участников -- ровно как у Instagram.
     */
    private static void scheduleCapture(final View root, long delay) {
        if (!ModSettings.on(ModSettings.QUICK_SHARE)) {
            return;
        }
        root.postDelayed(() -> {
            try {
                if (root.isAttachedToWindow()) {
                    captureGroups(root);
                }
            } catch (Throwable t) {
                ModuleEntry.Log.e("quickshare: capture failed", t);
            }
        }, delay);
    }

    /** Ячейка окна «Поделиться» (её держатель X.0O4E) -> привязанный к ней чат. */
    private static final java.util.Map<Object, Object> BOUND = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static void hookBinder(ClassLoader cl) {
        try {
            Class<?> binder = XposedHelpers.findClass(V.c("X.0PmN"), cl);
            final Class<?> holder = XposedHelpers.findClass(V.c("X.0O4E"), cl);
            int n = XposedBridge.hookAllMethods(binder, "A04", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object h = null;
                    Object t = null;
                    for (Object a : param.args) {
                        if (holder.isInstance(a)) {
                            h = a;
                        } else if (targetClass.isInstance(a)) {
                            t = a;
                        }
                    }
                    if (h != null && t != null) {
                        BOUND.put(h, t);
                    }
                }
            }).size();
            ModuleEntry.Log.i("quickshare: cell binder hooks " + n);
        } catch (Throwable t) {
            ModuleEntry.Log.e("quickshare: cell binder hook failed", t);
        }
    }

    private static void captureGroups(View root) throws Exception {
        if (BOUND.isEmpty()) {
            return;
        }
        JSONObject all = load();
        List<Object> holders = new ArrayList<>();
        collectHolders(root, holders);
        int seen = 0;
        int n = 0;
        boolean changed = false;
        for (Object h : holders) {
            Object t = BOUND.get(h);
            String id = t != null ? idOf(t) : null;
            JSONObject e = id != null ? all.optJSONObject(id) : null;
            Object av = XposedHelpers.getObjectField(h, "A07");
            if (e == null || !(av instanceof View)) {
                continue;
            }
            seen++;
            Bitmap b = snapshot((View) av);
            if (b == null) {
                continue;
            }
            if (captureLogs < 2) {
                ModuleEntry.Log.i("quickshare: capture " + e.optString("name") + " id=" + id + " group=" + e.optBoolean("group"));
            }
            Avatars.store(root.getContext(), id + "#v", b);
            n++;
            if (!e.optBoolean("vpic")) {
                e.put("vpic", true);
                changed = true;
            }
        }
        if (changed) {
            prefs().edit().putString("targets", all.toString()).apply();
        }
        if (captureLogs++ < 6) {
            ModuleEntry.Log.i("quickshare: capture cells=" + holders.size() + " known=" + seen + " stored=" + n);
        }
    }

    private static void collectHolders(View v, List<Object> out) {
        if (v.getVisibility() != View.VISIBLE) {
            return;
        }
        Object tag = v.getTag();
        if (tag != null && BOUND.containsKey(tag) && !out.contains(tag)) {
            out.add(tag);
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                collectHolders(g.getChildAt(i), out);
            }
        }
    }

    private static int captureLogs;

    /** Картинка блока; null, если она ещё не загрузилась (пусто или одна заливка). */
    private static Bitmap snapshot(View v) {
        int w = v.getWidth();
        int h = v.getHeight();
        if (w <= 0 || h <= 0) {
            return null;
        }
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            v.draw(new android.graphics.Canvas(b));
        } catch (Throwable t) {
            return null; // аппаратная картинка не рисуется на программном холсте
        }
        java.util.Set<Integer> colors = new HashSet<>();
        for (int y = 1; y < 10; y++) {
            for (int x = 1; x < 10; x++) {
                int c = b.getPixel(w * x / 10, h * y / 10);
                if (Color.alpha(c) > 200) {
                    colors.add(c & 0xF0F0F0);
                }
            }
        }
        if (colors.size() < 12) {
            return null;
        }
        int side = Math.min(w, h);
        Bitmap sq = Bitmap.createBitmap(b, (w - side) / 2, (h - side) / 2, side, side);
        return side > 200 ? Bitmap.createScaledBitmap(sq, 200, 200, true) : sq;
    }

    /** Шторка контакта: закрепить / открепить. */
    private static void pinSheet(final Activity a, final JSONObject c) {
        final String id = c.optString("id");
        final String name = ShareFan.shortName(c);
        String full = c.optString("name");
        int k = full.indexOf(" (@");
        String sub = k > 0 ? full.substring(k + 2, full.length() - 1) : null;
        final boolean pinned = c.optBoolean("pinned");
        Ui.Sheet s = new Ui.Sheet(a).person(id, c.optString("pic"), name, sub);
        if (pinned) {
            s.item("instagram_unpin_pano_outline_24", L.t("Открепить"), L.t("Вернётся на своё место"), false, () -> {
                setPinned(id, false);
                refill();
                Stealth.pill(a, L.t("Откреплено"), id, c.optString("pic"));
            });
        } else {
            s.item("instagram_pin_pano_outline_24", L.t("Закрепить наверху"),
                    L.t("Первым здесь и в веере по удержанию самолётика"), false, () -> {
                        setPinned(id, true);
                        refill();
                        Stealth.pill(a, L.t("Закреплено"), id, c.optString("pic"));
                    });
        }
        s.item("instagram_pin_pano_filled_24", L.t("Все закреплённые"), null, false, () -> choosePins(a));
        s.show();
    }

    /** Список всех известных контактов с переключателем закрепления. */
    static void choosePins(final Context ctx) {
        final List<JSONObject> all = sorted();
        all.removeIf(o -> ShareFan.shortName(o).isEmpty() || ShareFan.shortName(o).equals("?"));
        if (all.size() > 60) {
            all.subList(60, all.size()).clear();
        }
        if (all.isEmpty()) {
            Ui.message(ctx, L.t("Закреплённые контакты"),
                    L.t("Пока никого нет. Откройте «Поделиться» -- контакты оттуда появятся здесь."));
            return;
        }
        Ui.Sheet s = new Ui.Sheet(ctx).title(L.t("Закреплённые контакты"),
                L.t("Первые в «Поделиться» и в веере. В «Поделиться» можно просто удержать контакт."));
        for (final JSONObject c : all) {
            s.view(pinRow(ctx, c));
        }
        s.show();
    }

    private static View pinRow(final Context ctx, final JSONObject c) {
        final String id = c.optString("id");
        String full = c.optString("name", "?");
        int k = full.indexOf(" (@");
        String name = ShareFan.shortName(c);
        String sub = k > 0 ? full.substring(k + 2, full.length() - 1) : null;
        android.widget.LinearLayout line = new android.widget.LinearLayout(ctx);
        line.setGravity(android.view.Gravity.CENTER_VERTICAL);
        line.setPadding(Ui.px(ctx, 20), Ui.px(ctx, 8), Ui.px(ctx, 20), Ui.px(ctx, 8));
        line.setBackground(Ui.ripple(ctx, 0));
        line.addView(Ui.avatar(ctx, 44, c.optBoolean("vpic") ? id + "#v" : id, c.optString("pic"), name),
                new android.widget.LinearLayout.LayoutParams(Ui.px(ctx, 44), Ui.px(ctx, 44)));
        android.widget.LinearLayout texts = new android.widget.LinearLayout(ctx);
        texts.setOrientation(android.widget.LinearLayout.VERTICAL);
        texts.setPadding(Ui.px(ctx, 12), 0, Ui.px(ctx, 8), 0);
        android.widget.TextView n = Ui.text(ctx, name, Ui.primary(ctx), 15, true);
        n.setSingleLine(true);
        n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(n);
        if (sub != null) {
            texts.addView(Ui.text(ctx, sub, Ui.secondary(ctx), 13, false));
        }
        line.addView(texts, new android.widget.LinearLayout.LayoutParams(0, -2, 1f));
        final android.widget.ImageView pin = new android.widget.ImageView(ctx);
        final boolean[] on = {c.optBoolean("pinned")};
        final Runnable paint = () -> pin.setImageDrawable(Ui.icon(ctx,
                on[0] ? "instagram_pin_pano_filled_24" : "instagram_pin_pano_outline_24",
                on[0] ? Ui.ACCENT : Ui.secondary(ctx)));
        paint.run();
        line.addView(pin, new android.widget.LinearLayout.LayoutParams(Ui.px(ctx, 24), Ui.px(ctx, 24)));
        line.setOnClickListener(v -> {
            on[0] = !on[0];
            setPinned(id, on[0]);
            paint.run();
            pin.animate().scaleX(1.25f).scaleY(1.25f).setDuration(90)
                    .withEndAction(() -> pin.animate().scaleX(1f).scaleY(1f).setDuration(90).start()).start();
            refill();
        });
        return line;
    }

    private static void sendNow(Object fragment, Object target) {
        if (fragment == null) {
            return;
        }
        Object act = null;
        try {
            act = XposedHelpers.callMethod(fragment, "getActivity");
            send.invoke(fragment, target, "", 0, 0, 0);
            ModuleEntry.Log.i("quickshare: sent");
            if (act instanceof Activity) {
                ((Activity) act).onBackPressed(); // закрыть окно «Поделиться»
                Stealth.end((Activity) act, L.t("Отправлено · ") + pendingName, pendingId, pendingPic);
            }
        } catch (Throwable t) {
            ModuleEntry.Log.e("quickshare: send failed", t);
            if (act instanceof Activity) {
                Stealth.end((Activity) act, L.t("Не отправилось"), null, null);
            }
        }
    }

    // ---------- получатель ----------

    private static String idOf(Object target) {
        try {
            return (String) XposedHelpers.callMethod(target, "A0B");
        } catch (Throwable t) {
            return null;
        }
    }

    /** Имя: у одного человека -- имя или ник (PendingRecipient.CLE), у группы -- название. */
    static String nameOf(Object target) {
        try {
            List<?> r = (List<?>) XposedHelpers.getObjectField(target, "A0R");
            if (r != null && r.size() == 1) {
                String full = (String) XposedHelpers.getObjectField(r.get(0), FULL_NAME);
                String user = (String) XposedHelpers.getObjectField(r.get(0), USERNAME);
                boolean named = full != null && full.matches("(?s).*[\\p{L}\\p{N}].*");
                if (named && user != null && !user.isEmpty()) {
                    return full.trim() + " (@" + user + ")";
                }
                if (named) {
                    return full.trim();
                }
                if (user != null && !user.isEmpty()) {
                    return "@" + user;
                }
            }
        } catch (Throwable ignored) {
        }
        // Название чата -- A0K (display_name) / A0L (full_name). A0J -- это подстрочник (context_line).
        String title = title(target);
        return title != null ? title : groupName(target);
    }

    /** Название чата, как его хранит Instagram (display_name / full_name). */
    private static String title(Object target) {
        for (String f : new String[]{"A0K", "A0L"}) {
            try {
                Object n = XposedHelpers.getObjectField(target, f);
                if (n instanceof String && ((String) n).matches("(?s).*[\\p{L}\\p{N}].*")) {
                    return ((String) n).trim();
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** Подпись группы без названия так, как её пишет сам Instagram: «Имя Фамилия, ник, ...». */
    private static List<String> memberLists(Object target) {
        List<String> out = new ArrayList<>();
        try {
            List<?> r = (List<?>) XposedHelpers.getObjectField(target, "A0R");
            StringBuilder full = new StringBuilder();
            StringBuilder users = new StringBuilder();
            for (Object p : r) {
                String u = (String) XposedHelpers.getObjectField(p, USERNAME);
                String n = (String) XposedHelpers.getObjectField(p, FULL_NAME);
                if (n == null || n.isEmpty()) {
                    n = u;
                }
                if (full.length() > 0) {
                    full.append(", ");
                    users.append(", ");
                }
                full.append(n);
                users.append(u);
            }
            out.add(full.toString());
            out.add(users.toString());
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** Фото группы (thread_picture_url), если оно задано. */
    private static String groupPic(Object target) {
        try {
            Object url = XposedHelpers.getObjectField(target, "A03");
            return url != null ? (String) XposedHelpers.callMethod(url, "getUrl") : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Группа без названия: «Аня, Петя и ещё 2», как подписывает сам Instagram. */
    private static String groupName(Object target) {
        try {
            List<?> r = (List<?>) XposedHelpers.getObjectField(target, "A0R");
            if (r == null || r.size() < 2) {
                return null;
            }
            List<String> names = new ArrayList<>();
            for (Object p : r) {
                String full = (String) XposedHelpers.getObjectField(p, FULL_NAME);
                String user = (String) XposedHelpers.getObjectField(p, USERNAME);
                String n = full != null && full.matches("(?s).*[\\p{L}\\p{N}].*")
                        ? full.trim().split("\\s+")[0] : user;
                if (n != null && !n.isEmpty()) {
                    names.add(n);
                }
            }
            if (names.isEmpty()) {
                return null;
            }
            String out = names.get(0) + (names.size() > 1 ? ", " + names.get(1) : "");
            return names.size() > 2 ? out + L.t(" и ещё ") + (names.size() - 2) : out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean isGroup(Object target) {
        try {
            List<?> r = (List<?>) XposedHelpers.getObjectField(target, "A0R");
            return r != null && r.size() > 1;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Аватарка второго участника группы -- для двойной иконки. */
    private static String secondPic(Object target) {
        try {
            List<?> r = (List<?>) XposedHelpers.getObjectField(target, "A0R");
            if (r == null || r.size() < 2) {
                return null;
            }
            Object url = XposedHelpers.getObjectField(r.get(1), "A04");
            return url != null ? (String) XposedHelpers.callMethod(url, "getUrl") : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Как контакт подписан в окне «Поделиться»: имя как есть, ник, название группы. */
    private static void labels(JSONObject e, Object target) {
        try {
            org.json.JSONArray a = new org.json.JSONArray();
            List<?> r = (List<?>) XposedHelpers.getObjectField(target, "A0R");
            if (r != null && r.size() == 1) {
                String full = (String) XposedHelpers.getObjectField(r.get(0), FULL_NAME);
                String user = (String) XposedHelpers.getObjectField(r.get(0), USERNAME);
                if (full != null && !full.trim().isEmpty()) {
                    a.put(full.trim());
                }
                if (user != null && !user.isEmpty()) {
                    a.put(user);
                }
            }
            String t = title(target);
            if (t != null) {
                a.put(t);
            }
            if (!isGroup(target)) {
                e.remove("group"); // старые записи: человек ошибочно числился группой
                e.remove("pic2");
            } else {
                e.put("group", true);
                for (String s : memberLists(target)) {
                    a.put(s);
                }
                String gn = groupName(target);
                if (gn != null) {
                    a.put(gn);
                }
                String p2 = groupPic(target) == null ? secondPic(target) : null;
                if (p2 != null) {
                    e.put("pic2", p2);
                } else {
                    e.remove("pic2"); // есть своё фото группы -- одна аватарка
                }
            }
            e.put("lv", LABELS_VERSION);
            e.put("labels", a);
        } catch (Throwable ignored) {
        }
    }

    /** Старая запись группы: имя и аватарка по новым правилам. */
    private static void fixGroup(JSONObject e, Object t) {
        if (!isGroup(t)) {
            return;
        }
        try {
            String n = nameOf(t);
            if (n != null) {
                e.put("name", n);
            }
            String pic = picOf(t);
            if (pic != null && !pic.equals(e.optString("pic"))) {
                Avatars.forget(e.optString("id"));
                e.put("pic", pic);
            }
        } catch (Throwable ignored) {
        }
    }

    /** Ссылка на аватарку: у одного человека -- его, у группы -- её фото или первого участника. */
    static String picOf(Object target) {
        if (isGroup(target)) {
            String g = groupPic(target);
            if (g != null) {
                return g;
            }
        }
        try {
            List<?> r = (List<?>) XposedHelpers.getObjectField(target, "A0R");
            Object url = null;
            if (r != null && !r.isEmpty()) {
                url = XposedHelpers.getObjectField(r.get(0), "A04");
            }
            if (url == null) {
                url = XposedHelpers.callMethod(target, "A00");
            }
            return url != null ? (String) XposedHelpers.callMethod(url, "getUrl") : null;
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------- хранение ----------

    private static SharedPreferences prefs() {
        Context app = (Context) XposedHelpers.callStaticMethod(
                XposedHelpers.findClass("android.app.ActivityThread", null), "currentApplication");
        return app.getSharedPreferences("igmod_quickshare", Context.MODE_PRIVATE);
    }

    private static JSONObject load() {
        try {
            return new JSONObject(prefs().getString("targets", "{}"));
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    /** Отправили через окно «Поделиться» -- +1 к счётчику получателя. */
    private static void remember(Object target) {
        try {
            String id = idOf(target);
            if (id == null) {
                return;
            }
            JSONObject all = load();
            JSONObject o = all.optJSONObject(id);
            if (o == null) {
                o = new JSONObject();
            }
            String name = nameOf(target);
            o.put("id", id);
            o.put("name", name != null ? name : o.optString("name", "?"));
            labels(o, target);
            o.put("count", o.optInt("count") + 1);
            o.put("last", System.currentTimeMillis());
            o.put("blob", save(target));
            String pic = picOf(target);
            if (pic != null) {
                o.put("pic", pic);
            }
            all.put(id, o);
            prefs().edit().putString("targets", all.toString()).apply();
        } catch (Throwable t) {
            ModuleEntry.Log.e("quickshare: remember failed", t);
        }
    }

    private static void setPinned(String id, boolean pin) {
        try {
            JSONObject all = load();
            JSONObject o = all.optJSONObject(id);
            if (o != null) {
                o.put("pinned", pin);
                o.put("pinnedAt", System.currentTimeMillis());
                prefs().edit().putString("targets", all.toString()).apply();
            }
        } catch (Throwable ignored) {
        }
    }

    /** Все известные: закреплённые, по числу отправок, по порядку Instagram. */
    private static List<JSONObject> sorted() {
        List<JSONObject> out = new ArrayList<>();
        JSONObject all = load();
        boolean refreshed = false;
        for (java.util.Iterator<String> it = all.keys(); it.hasNext(); ) {
            JSONObject e = all.optJSONObject(it.next());
            if (e == null) {
                continue;
            }
            if (e.optInt("lv") != LABELS_VERSION && e.has("blob")) {
                Object t = restore(e.optString("blob"));
                if (t != null) {
                    labels(e, t);
                    fixGroup(e, t);
                    refreshed = true;
                }
            }
            String n = e.optString("name");
            if (!n.contains("@") && (n.isEmpty() || n.matches("\\d+") || !n.matches("(?s).*[\\p{L}].*"))) { // старые записи: имя -- из сохранённого получателя
                Object t = restore(e.optString("blob"));
                String fixed = t != null ? nameOf(t) : null;
                try {
                    e.put("name", fixed != null ? fixed : "?");
                    if (t != null && isGroup(t) && !e.has("group")) {
                        labels(e, t);
                    }
                } catch (Throwable ignored) {
                }
            }
            out.add(e);
        }
        if (refreshed) {
            prefs().edit().putString("targets", all.toString()).apply();
        }
        out.sort((a, b) -> {
            if (a.optBoolean("pinned") != b.optBoolean("pinned")) {
                return a.optBoolean("pinned") ? -1 : 1;
            }
            int c = Integer.compare(b.optInt("count"), a.optInt("count"));
            if (c != 0) {
                return c;
            }
            c = Integer.compare(a.optInt("rank", 999), b.optInt("rank", 999));
            return c != 0 ? c : Long.compare(b.optLong("last"), a.optLong("last"));
        });
        return out;
    }

    /** До 4 контактов (или все закреплённые, если их больше). */
    static List<JSONObject> top() {
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject o : sorted()) {
            String n = ShareFan.shortName(o);
            if (!n.isEmpty() && !n.equals("?")) { // без имени -- не показываем
                out.add(o);
            }
        }
        int pinned = 0;
        for (JSONObject o : out) {
            if (o.optBoolean("pinned")) {
                pinned++;
            }
        }
        return new ArrayList<>(out.subList(0, Math.min(out.size(), Math.min(MAX_FAN, Math.max(SHOWN, pinned)))));
    }

    private static String save(Object target) {
        Parcel p = Parcel.obtain();
        try {
            p.writeParcelable((Parcelable) target, 0);
            return Base64.encodeToString(p.marshall(), Base64.NO_WRAP);
        } finally {
            p.recycle();
        }
    }

    private static Object restore(String blob) {
        if (blob == null || blob.isEmpty()) {
            return null;
        }
        Parcel p = Parcel.obtain();
        try {
            byte[] b = Base64.decode(blob, Base64.NO_WRAP);
            p.unmarshall(b, 0, b.length);
            p.setDataPosition(0);
            return p.readParcelable(loader);
        } catch (Throwable t) {
            ModuleEntry.Log.e("quickshare: restore failed", t);
            return null;
        } finally {
            p.recycle();
        }
    }
}
