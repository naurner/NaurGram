package ru.lexa.igmod;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Настройки мода: переключатель на каждую функцию. Хранятся в SharedPreferences
 * самого Instagram ("igmod_settings"), по умолчанию всё включено.
 *
 * Хуки ставятся при запуске всегда, а включённость функции проверяется в момент
 * срабатывания -- поэтому переключатели действуют сразу, без перезапуска.
 *
 * Открываются долгим нажатием на кнопку меню ≡ в своём профиле. У неё нет id,
 * только описание «Параметры» (оно же у ⋮ в сторис -- там тоже откроется,
 * не страшно). Окно -- шторка снизу в стиле листов Instagram, с иконками
 * самого Instagram, под тёмную и светлую тему.
 */
final class ModSettings {

    private ModSettings() {
    }

    static final String FILE = "igmod_settings";
    static final String GHOST_STORY = "ghost_story";
    static final String DOWNLOAD = "download";
    static final String DOWNLOAD_BUTTON = "download_button";
    static final String COPY_TEXT = "copy_text";
    static final String NO_SEEN = "no_seen";
    static final String NO_TYPING = "no_typing";
    static final String AVATAR = "avatar";
    static final String UPLOAD_PHOTO = "upload_photo";
    static final String UPLOAD_VIDEO = "upload_video";
    static final String VIEW_ONCE = "view_once";
    static final String FOLLOWS_YOU = "follows_you";
    static final String STORY_NO_ADVANCE = "story_no_advance";
    static final String NO_AUTOPLAY = "no_autoplay";
    static final String GHOST_LIVE = "ghost_live";
    static final String NO_ANALYTICS = "no_analytics";
    static final String DEV_OPTIONS = "dev_options";
    static final String EXACT_TIME = "exact_time";
    static final String KEEP_DELETED = "keep_deleted";
    static final String AD_TAP_GUARD = "ad_tap_guard";
    static final String HIDE_ADS = "hide_ads";
    static final String NICK_COPY = "nick_copy";
    static final String GHOST_ONLINE = "ghost_online";
    static final String QUICK_SHARE = "quick_share";
    static final String REELS_HOLD = "reels_hold";
    static final String HIDDEN_CHATS = "hidden_chats";
    static final String NO_LOCATION_PROMPT = "no_location_prompt";
    private static final String HIDDEN_LIST = "action:hidden";
    static final String AMOLED = "amoled";
    static final String USAGE_HEADER = "usage_header";
    /** Не переключатели, а пункты: открывают журнал удалённых сообщений и время в приложении. */
    private static final String DELETED_LOG = "action:deleted";
    private static final String USAGE_STATS = "action:usage";
    private static final String SHARE_PINS = "action:pins";
    private static final String STORAGE = "action:storage";
    private static final String PUSH = "action:push";
    private static final String THEME = "action:theme";
    private static final String ICON = "action:icon";
    private static final String THEME_KEY = "theme";

    /** Выключены, пока их не включат: меняют поведение самого Instagram. */
    private static final java.util.Set<String> OFF_BY_DEFAULT =
            new java.util.HashSet<>(java.util.Arrays.asList(DEV_OPTIONS, HIDE_ADS));

    /** Строка настроек: ключ, иконка Instagram, название, пояснение. */
    private static final class Row {
        final String key;
        final String icon;
        final String title;
        final String subtitle;

        Row(String key, String icon, String title, String subtitle) {
            this.key = key;
            this.icon = icon;
            this.title = title;
            this.subtitle = subtitle;
        }
    }

    private static final String[] SECTION_TITLES = {"Оформление", "Приватность", "Скачивание и просмотр", "Реклама", "Публикация", "Для опытных"};
    private static final Row[][] SECTIONS = {
            {
                    new Row(THEME, "instagram_moon_pano_outline_24", "Тема", ""),
                    new Row(ICON, "instagram_app_instagram_pano_outline_24", "Иконка приложения", ""),
            },
            {
                    new Row(GHOST_STORY, "instagram_story_off_pano_outline_24",
                            "Незаметный просмотр сторис", "Автор не увидит вас среди зрителей"),
                    new Row(NO_SEEN, "instagram_eye_off_pano_outline_24",
                            "Не читать сообщения", "Собеседник не увидит «Просмотрено»"),
                    new Row(NO_TYPING, "instagram_keyboard_pano_outline_24",
                            "Не показывать «печатает…»", "Набор текста в чате не виден"),
                    new Row(GHOST_ONLINE, "instagram_circle_x_pano_outline_24",
                            "Невидимка в сети", "Не видно «В сети» и «Был(а) N мин назад». Перезапуск"),
                    new Row(VIEW_ONCE, "instagram_camera_pano_outline_24",
                            "Исчезающие фото и видео", "Не отмечать открытыми, скриншоты и кнопка «Скачать»"),
                    new Row(GHOST_LIVE, "instagram_channels_broadcast_pano_outline_24",
                            "Незаметный просмотр эфиров", "Вас нет в списке зрителей прямого эфира"),
                    new Row(NO_ANALYTICS, "instagram_shield_pano_outline_24",
                            "Без аналитики", "Не отправлять в Meta статистику использования"),
                    new Row(KEEP_DELETED, "instagram_delete_pano_outline_24",
                            "Удалённые сообщения", "Отозванное собеседником остаётся с пометкой 🗑"),
                    new Row(DELETED_LOG, "instagram_history_pano_outline_24",
                            "Журнал удалённых сообщений", "Всё, что отозвали собеседники"),
                    new Row(HIDDEN_CHATS, "instagram_lock_pano_outline_24",
                            "Скрытые чаты", "Удерживайте имя в шапке чата -- «Скрыть чат»"),
                    new Row(HIDDEN_LIST, "instagram_key_pano_outline_24",
                            "Открыть скрытые чаты", "По PIN-коду"),
            },
            {
                    new Row(DOWNLOAD, "instagram_download_pano_outline_24",
                            "Скачивание", "«Скачать» в меню поста, рилса, сторис и сообщения"),
                    new Row(DOWNLOAD_BUTTON, "instagram_photo_list_pano_outline_24",
                            "Кнопка ↓ в ленте", "Рядом с кнопкой «Сохранить»"),
                    new Row(COPY_TEXT, "instagram_copy_pano_outline_24",
                            "Копирование текста", "Подпись поста, комментарии и описание профиля"),
                    new Row(AVATAR, "instagram_user_circle_pano_outline_24",
                            "Аватарка в полном размере", "Удерживайте аватарку, затем нажмите на круг"),
                    new Row(STORY_NO_ADVANCE, "instagram_story_pano_outline_24",
                            "Сторис не листаются сами", "Досмотренная сторис ждёт нажатия"),
                    new Row(REELS_HOLD, "instagram_reels_pano_outline_24",
                            "Зажатие в рилсах: пауза и 2x", "Посередине -- пауза, у края -- 2x. Скорость и субтитры -- в «⋯»"),
                    new Row(NO_AUTOPLAY, "instagram_auto_play_off_outline_24",
                            "Видео в ленте не запускаются сами", "Запуск нажатием"),
                    new Row(FOLLOWS_YOU, "instagram_users_pano_outline_24",
                            "Метка «Подписан(-а) на вас»", "В профиле под описанием"),
                    new Row(EXACT_TIME, "instagram_timer_pano_outline_24",
                            "Точное время", "Нажмите на «N часов назад» -- всплывёт дата"),
                    new Row(QUICK_SHARE, "instagram_direct_pano_outline_24",
                            "Быстрая отправка", "Удерживайте «Поделиться» -- 4 частых контакта"),
                    new Row(SHARE_PINS, "instagram_pin_pano_outline_24",
                            "Закреплённые контакты", "Первые в «Поделиться» и в быстрой отправке"),
                    new Row(NO_LOCATION_PROMPT, "instagram_location_pano_outline_24",
                            "Без запроса геолокации", "Не показывать «Настройка на новом устройстве»"),
                    new Row(NICK_COPY, "instagram_link_pano_outline_24",
                            "Ник и ссылка на профиль", "Удерживайте ник -- скопировать или поделиться"),
                    new Row(USAGE_HEADER, "instagram_timer_pano_outline_24",
                            "Время рядом с Naurgram", "Сколько вы в приложении сегодня -- над лентой"),
                    new Row(USAGE_STATS, "instagram_clock_dotted_pano_outline_24",
                            "Время в приложении", "Сегодня и за неделю"),
            },
            {
                    new Row(AD_TAP_GUARD, "instagram_app_whatsapp_pano_outline_24",
                            "WhatsApp только по кнопке", "Касание рекламы не открывает WhatsApp"),
                    new Row(HIDE_ADS, "instagram_eye_off_pano_outline_24",
                            "Скрыть рекламу в ленте", "Без рекламных постов"),
            },
            {
                    new Row(UPLOAD_PHOTO, "instagram_hd_pano_outline_24",
                            "Фото без лишнего сжатия", "Качество JPEG 100 вместо 75–85"),
                    new Row(UPLOAD_VIDEO, "instagram_reels_pano_outline_24",
                            "Видео в высоком битрейте", "До ~12 Мбит/с вместо 8 у 1080p"),
            },
            {
                    new Row(STORAGE, "instagram_photo_gallery_pano_outline_24",
                            "Память", "Сколько занимает Naurgram, очистка мусора"),
                    new Row(PUSH, "instagram_app_notifications_pano_outline_24",
                            "Уведомления в фоне", "Проверка и настройки системы"),
                    new Row(DEV_OPTIONS, "instagram_settings_pano_outline_24",
                            "Меню разработчика", "Удерживайте «Главную». Перезапуск; может ломать комментарии рилсов"),
            },
    };

    private static final String[] ENTRY_DESCRIPTIONS = {"Параметры", "Options"};
    private static final int ACCENT = 0xFF4A5DF9;

    private static SharedPreferences prefs;

    private static SharedPreferences prefs() {
        if (prefs == null) {
            Context app = (Context) XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("android.app.ActivityThread", null), "currentApplication");
            if (app == null) {
                return null;
            }
            prefs = app.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        }
        return prefs;
    }

    /**
     * При Application.attach currentApplication() ещё null, а меню разработчика
     * решает, ставить ли хук, именно тогда -- даём настройкам контекст заранее.
     */
    static void init(Context ctx) {
        if (prefs == null && ctx != null) {
            prefs = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        }
    }

    /** Включена ли функция. Если настройки ещё недоступны -- считаем включённой. */
    static boolean on(String key) {
        try {
            SharedPreferences p = prefs();
            boolean def = !OFF_BY_DEFAULT.contains(key);
            return p == null ? def : p.getBoolean(key, def);
        } catch (Throwable t) {
            return true;
        }
    }

    /** Выбранная тема; null, пока настройки недоступны. До 0.4 был переключатель AMOLED. */
    static String theme() {
        try {
            SharedPreferences p = prefs();
            return p == null ? null
                    : p.getString(THEME_KEY, p.getBoolean(AMOLED, true) ? Theme.AMOLED : Theme.INSTAGRAM);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String themeName(String theme) {
        return L.t(Theme.NAURGRAM.equals(theme) ? "Фиолетовая Naurgram"
                : Theme.AMOLED.equals(theme) ? "Чёрная AMOLED" : "Как в Instagram");
    }

    private static void chooseTheme(Context ctx, TextView subtitle) {
        Ui.Sheet sh = new Ui.Sheet(ctx).title(L.t("Тема"), L.t("Включится после перезапуска приложения"));
        String now = theme();
        for (String t : new String[]{Theme.INSTAGRAM, Theme.AMOLED, Theme.NAURGRAM}) {
            sh.item(t.equals(now) ? "instagram_check_pano_outline_24" : null, themeName(t), () -> {
                SharedPreferences p = prefs();
                if (p == null || t.equals(theme())) {
                    return;
                }
                p.edit().putString(THEME_KEY, t).apply();
                subtitle.setText(themeName(t) + L.t(". Нужен перезапуск"));
            });
        }
        sh.show();
    }

    static boolean install() {
        try {
            XposedHelpers.findAndHookMethod(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    final View v = (View) param.thisObject;
                    if (v instanceof ImageView) {
                        // Описание могут поставить уже после attach -- проверяем после кадра.
                        v.post(() -> maybeEntry(v));
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            ModuleEntry.Log.e("settings: hook failed", t);
            return false;
        }
    }

    private static void maybeEntry(View v) {
        CharSequence d = v.getContentDescription();
        if (d == null) {
            return;
        }
        for (String s : ENTRY_DESCRIPTIONS) {
            if (s.contentEquals(d)) {
                v.setOnLongClickListener(x -> {
                    show(x.getContext());
                    return true;
                });
                return;
            }
        }
    }

    static void show(Context ctx) {
        try {
            buildSheet(ctx).show();
        } catch (Throwable t) {
            ModuleEntry.Log.e("settings: sheet failed", t);
        }
    }

    private static Dialog buildSheet(Context ctx) {
        SharedPreferences p = prefs();
        Resources res = ctx.getResources();
        float d = res.getDisplayMetrics().density;
        boolean night = (res.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        int bg = night ? 0xFF1C1F24 : 0xFFFFFFFF;
        int primary = night ? 0xFFF5F5F5 : 0xFF0C1014;
        int secondary = night ? 0xFFA8A8A8 : 0xFF737373;
        int divider = night ? 0x1FFFFFFF : 0x1F000000;

        Dialog dialog = new Dialog(ctx);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(bg);
        float r = 20 * d;
        shape.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        root.setBackground(shape);
        root.setPadding(0, px(d, 10), 0, px(d, 24));

        // Ручка шторки.
        View handle = new View(ctx);
        GradientDrawable hs = new GradientDrawable();
        hs.setColor(secondary);
        hs.setCornerRadius(2 * d);
        handle.setBackground(hs);
        handle.setAlpha(0.5f);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(px(d, 40), px(d, 4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = px(d, 14);
        root.addView(handle, hlp);

        TextView title = text(ctx, L.t("Настройки мода"), primary, 20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(title);
        TextView sub = text(ctx, L.t("Изменения действуют сразу"), secondary, 13);
        sub.setGravity(Gravity.CENTER_HORIZONTAL);
        sub.setPadding(0, px(d, 2), 0, px(d, 4));
        root.addView(sub);

        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int si = 0; si < SECTIONS.length; si++) {
            View line = new View(ctx);
            line.setBackgroundColor(divider);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(d)));
            llp.topMargin = px(d, 10);
            list.addView(line, llp);

            TextView header = text(ctx, L.t(SECTION_TITLES[si]), secondary, 14);
            header.setTypeface(Typeface.DEFAULT_BOLD);
            header.setPadding(px(d, 20), px(d, 14), px(d, 20), px(d, 4));
            list.addView(header);
            for (Row row : SECTIONS[si]) {
                if (row.key.equals(ICON) && !Icons.available(ctx)) {
                    continue;
                }
                list.addView(rowView(ctx, row, p, d, primary, secondary));
            }
        }
        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -2));

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setWindowAnimations(android.R.style.Animation_InputMethod);
            w.setDimAmount(0.5f);
        }
        return dialog;
    }

    private static View rowView(Context ctx, final Row row, final SharedPreferences p, float d,
                                int primary, int secondary) {
        LinearLayout line = new LinearLayout(ctx);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(px(d, 20), px(d, 12), px(d, 16), px(d, 12));
        TypedValue tv = new TypedValue();
        if (ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) {
            line.setBackgroundResource(tv.resourceId);
        }

        ImageView icon = new ImageView(ctx);
        int id = ctx.getResources().getIdentifier(row.icon, "drawable", Branding.ORIGINAL);
        if (id != 0) {
            Drawable dr = ctx.getDrawable(id);
            if (dr != null) {
                dr = dr.mutate();
                dr.setTint(primary);
                icon.setImageDrawable(dr);
            }
        }
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(px(d, 24), px(d, 24));
        ilp.rightMargin = px(d, 16);
        line.addView(icon, ilp);

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(ctx, L.t(row.title), primary, 16));
        TextView s = text(ctx, L.t(row.subtitle), secondary, 13);
        s.setPadding(0, px(d, 2), 0, 0);
        texts.addView(s);
        line.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

        if (row.key.equals(DELETED_LOG)) {
            line.setOnClickListener(v -> showDeleted(ctx, primary, secondary));
            return line;
        }
        if (row.key.equals(THEME)) {
            s.setText(themeName(theme()));
            line.setOnClickListener(v -> chooseTheme(ctx, s));
            return line;
        }
        if (row.key.equals(ICON)) {
            s.setText(Icons.currentName(ctx));
            line.setOnClickListener(v -> Icons.choose(ctx, () -> s.setText(Icons.currentName(ctx))));
            return line;
        }
        if (row.key.equals(HIDDEN_LIST)) {
            line.setOnClickListener(v -> HiddenChats.showHidden(ctx));
            return line;
        }
        if (row.key.equals(SHARE_PINS)) {
            line.setOnClickListener(v -> QuickShare.choosePins(ctx));
            return line;
        }
        if (row.key.equals(STORAGE)) {
            s.setText(Storage.summary(ctx));
            line.setOnClickListener(v -> Storage.show(ctx));
            return line;
        }
        if (row.key.equals(PUSH)) {
            s.setText(PushHealth.summary(ctx));
            line.setOnClickListener(v -> PushHealth.show(ctx));
            return line;
        }
        if (row.key.equals(USAGE_STATS)) {
            s.setText(L.t("Сегодня -- ") + Usage.human(Usage.today(ctx)));
            line.setOnClickListener(v -> Ui.message(ctx, L.t("Время в приложении"), Usage.week(ctx)));
            return line;
        }

        final Switch sw = new Switch(ctx);
        sw.setChecked(on(row.key));
        // Свои дорожка и кружок: системные делают дорожку полупрозрачной и тусклой.
        int[][] states = {{android.R.attr.state_checked}, {}};
        GradientDrawable track = new GradientDrawable();
        track.setShape(GradientDrawable.RECTANGLE);
        track.setCornerRadius(px(d, 14));
        track.setSize(px(d, 48), px(d, 28));
        track.setColor(new ColorStateList(states, new int[]{ACCENT, 0xFF8E8E8E}));
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setSize(px(d, 28), px(d, 28));
        thumb.setColor(0xFFFFFFFF);
        thumb.setStroke(px(d, 3), 0x00000000);
        sw.setTrackDrawable(track);
        sw.setThumbDrawable(thumb);
        sw.setThumbTintList(null);
        sw.setTrackTintList(null);
        sw.setOnCheckedChangeListener((b, checked) -> {
            if (p != null) {
                p.edit().putBoolean(row.key, checked).apply();
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.leftMargin = px(d, 12);
        line.addView(sw, slp);
        line.setOnClickListener(v -> sw.toggle());
        return line;
    }

    /** Журнал удалённых сообщений: отправитель, время, текст; новые сверху. */
    private static void showDeleted(final Context ctx, int primary, int secondary) {
        java.util.List<org.json.JSONObject> items = DeletedMessages.read(ctx);
        float d = ctx.getResources().getDisplayMetrics().density;
        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(px(d, 20), px(d, 8), px(d, 20), px(d, 8));
        if (items.isEmpty()) {
            list.addView(text(ctx, L.t("Пока пусто. Сюда попадут сообщения, которые собеседники удалят."),
                    secondary, 15));
        }
        for (org.json.JSONObject o : items) {
            TextView head = text(ctx, o.optString("from", "?") + " · "
                    + ExactTime.format(o.optLong("time")), secondary, 13);
            head.setPadding(0, px(d, 10), 0, 0);
            list.addView(head);
            TextView body = text(ctx, o.optString("text"), primary, 16);
            body.setTextIsSelectable(true);
            list.addView(body);
        }
        Ui.Sheet sh = new Ui.Sheet(ctx).title(L.t("Удалённые сообщения"),
                items.isEmpty() ? null : items.size() + L.t(" шт. -- то, что отозвали собеседники"));
        sh.view(list);
        if (!items.isEmpty()) {
            sh.item("instagram_delete_pano_outline_24", L.t("Очистить журнал"), null, true,
                    () -> DeletedMessages.clear(ctx));
        }
        sh.show();
    }

    private static TextView text(Context ctx, String s, int color, int sp) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(sp);
        return t;
    }

    private static int px(float density, int dp) {
        return Math.round(dp * density);
    }
}
