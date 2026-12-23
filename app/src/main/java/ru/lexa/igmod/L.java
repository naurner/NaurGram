package ru.lexa.igmod;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * UI translation. Strings are written in Russian in the code and wrapped in
 * {@link #t}; this file maps them to English. Russian is shown when the app
 * language is Russian, English otherwise. A missing entry falls back to Russian.
 */
final class L {

    private L() {
    }

    private static final Map<String, String> EN = new HashMap<>();

    static boolean ru() {
        return "ru".equals(Locale.getDefault().getLanguage());
    }

    static String t(String s) {
        if (s == null || ru()) {
            return s;
        }
        String en = EN.get(s);
        return en != null ? en : s;
    }

    private static void put(String ru, String en) {
        EN.put(ru, en);
    }

    static {
        put("Чтобы перейти в WhatsApp, нажмите на кнопку", "Tap the button to open WhatsApp");
        put("Загрузка…", "Loading…");
        put("Скачать", "Download");
        put("Не удалось загрузить", "Could not load");
        put("23 ч 59 мин", "23 h 59 min");
        put("[фото, видео или вложение]", "[photo, video or attachment]");
        put("Вернуть чат в директ", "Return chat to inbox");
        put("Скрыть чат", "Hide chat");
        put("Пропадёт из директа, открыть -- по PIN", "Removed from the inbox, opens with a PIN");
        put("Экспорт переписки", "Export chat");
        put("Текстовый файл в «Загрузки»", "Text file in Downloads");
        put("Чат скрыт. Найти его: настройки мода → «Скрытые чаты»", "Chat hidden. Find it in mod settings → Hidden chats");
        put("Чат снова в директе", "Chat is back in the inbox");
        put("Придумайте PIN", "Create a PIN");
        put("Введите PIN", "Enter PIN");
        put("4–8 цифр. Нужен, чтобы открыть скрытые чаты", "4–8 digits. Needed to open hidden chats");
        put("Для скрытых чатов", "For hidden chats");
        put("Нужно от 4 до 8 цифр", "Use 4 to 8 digits");
        put("Неверный PIN", "Wrong PIN");
        put("Скрытые чаты", "Hidden chats");
        put("Пока нет. Откройте чат, удерживайте имя собеседника вверху и выберите «Скрыть чат».", "None yet. Open a chat, hold the name at the top and choose “Hide chat”.");
        put("Пусто", "Empty");
        put(" шт.", " total");
        put("Открыть чат", "Open chat");
        put("Вернуть в директ", "Return to inbox");
        put("Не получилось открыть чат", "Could not open the chat");
        put("Директ ещё не загрузился", "Direct has not loaded yet");
        put("Я", "Me");
        put("Нет загруженных сообщений", "No loaded messages");
        put("Переписка с ", "Chat with ");
        put("Сохранено в «Загрузки»: ", "Saved to Downloads: ");
        put(" сообщ.)", " messages)");
        put("Не получилось сохранить", "Could not save");
        put("Копировать текст", "Copy text");
        put("Текст скопирован", "Text copied");
        put("видео", "video");
        put("фото", "photo");
        put(" это ", " this ");
        put(" из ", " of ");
        put(" все (", " all (");
        put("Не нашёл ссылку на файл", "File link not found");
        put("Скачиваю видео…", "Downloading video…");
        put("Видео сохранено", "Video saved");
        put("Скачиваю…", "Downloading…");
        put("Скачиваю ", "Downloading ");
        put(" файл(ов)…", " file(s)…");
        put("Ошибка скачивания: ", "Download failed: ");
        put("Приватность", "Privacy");
        put("Скачивание и просмотр", "Downloads and viewing");
        put("Реклама", "Ads");
        put("Публикация", "Posting");
        put("Для опытных", "Advanced");
        put("Незаметный просмотр сторис", "View stories anonymously");
        put("Автор не увидит вас среди зрителей", "You will not appear in the viewer list");
        put("Не читать сообщения", "Hide “Seen” in chats");
        put("Собеседник не увидит «Просмотрено»", "The other person will not see “Seen”");
        put("Не показывать «печатает…»", "Hide “typing…”");
        put("Набор текста в чате не виден", "Nobody sees you typing");
        put("Невидимка в сети", "Hide online status");
        put("Не видно «В сети» и «Был(а) N мин назад». Перезапуск", "No “Active now” or “Active N min ago”. Needs restart");
        put("Исчезающие фото и видео", "View-once photos and videos");
        put("Не отмечать открытыми, скриншоты и кнопка «Скачать»", "Not marked as opened, screenshots and a Download button");
        put("Незаметный просмотр эфиров", "Watch lives anonymously");
        put("Вас нет в списке зрителей прямого эфира", "You are not in the live viewer list");
        put("Без аналитики", "No analytics");
        put("Не отправлять в Meta статистику использования", "Do not send usage statistics to Meta");
        put("Удалённые сообщения", "Unsent messages");
        put("Отозванное собеседником остаётся с пометкой 🗑", "Messages others unsend stay, marked 🗑");
        put("Журнал удалённых сообщений", "Unsent messages log");
        put("Всё, что отозвали собеседники", "Everything others have unsent");
        put("Удерживайте имя в шапке чата -- «Скрыть чат»", "Hold the name at the top of a chat to hide it");
        put("Открыть скрытые чаты", "Open hidden chats");
        put("По PIN-коду", "With a PIN");
        put("Скачивание", "Downloads");
        put("«Скачать» в меню поста, рилса, сторис и сообщения", "“Download” in post, reel, story and message menus");
        put("Кнопка ↓ в ленте", "↓ button in feed");
        put("Рядом с кнопкой «Сохранить»", "Next to the Save button");
        put("Копирование текста", "Copy text");
        put("Подпись поста, комментарии и описание профиля", "Post captions, comments and bios");
        put("Аватарка в полном размере", "Full-size profile picture");
        put("Удерживайте аватарку, затем нажмите на круг", "Hold the picture, then tap the circle");
        put("Сторис не листаются сами", "Stories do not auto-advance");
        put("Досмотренная сторис ждёт нажатия", "A finished story waits for a tap");
        put("Зажатие в рилсах: пауза и 2x", "Hold in reels: pause and 2x");
        put("Посередине -- пауза, у края -- 2x. Скорость и субтитры -- в «⋯»", "Middle pauses, edge plays at 2x. Speed and captions are in “⋯”");
        put("Видео в ленте не запускаются сами", "No autoplay in feed");
        put("Запуск нажатием", "Tap to play");
        put("Метка «Подписан(-а) на вас»", "“Follows you” label");
        put("В профиле под описанием", "On profiles, below the bio");
        put("Точное время", "Exact time");
        put("Нажмите на «N часов назад» -- всплывёт дата", "Tap “N hours ago” to see the date");
        put("Быстрая отправка", "Quick share");
        put("Удерживайте «Поделиться» -- 4 частых контакта", "Hold Share for 4 frequent contacts");
        put("Закреплённые контакты", "Pinned contacts");
        put("Первые в «Поделиться» и в быстрой отправке", "First in Share and in quick share");
        put("Без запроса геолокации", "No location prompt");
        put("Не показывать «Настройка на новом устройстве»", "Hide the “new device setup” prompt");
        put("Ник и ссылка на профиль", "Username and profile link");
        put("Удерживайте ник -- скопировать или поделиться", "Hold a username to copy or share it");
        put("Оформление", "Appearance");
        put("Тема", "Theme");
        put("Фиолетовая Naurgram", "Naurgram violet");
        put("Чёрная AMOLED", "AMOLED black");
        put("Как в Instagram", "Same as Instagram");
        put("Включится после перезапуска приложения", "Applied after you restart the app");
        put(". Нужен перезапуск", ". Restart needed");
        put("Иконка приложения", "App icon");
        put("Приложение закроется, это нормально", "The app will close, that is normal");
        put("Стандартная", "Standard");
        put("Ночь", "Night");
        put("Ретро", "Retro");
        put("Неон", "Neon");
        put("Закат", "Sunset");
        put("Золото", "Gold");
        put("Светлая", "Light");
        put("Пиксели", "Pixel");
        put("Не получилось сменить иконку", "Could not change the icon");
        put("Время рядом с Naurgram", "Time next to Naurgram");
        put("Сколько вы в приложении сегодня -- над лентой", "Your time in the app today, above the feed");
        put("Время в приложении", "Time in the app");
        put("Сегодня и за неделю", "Today and this week");
        put("WhatsApp только по кнопке", "WhatsApp only from the button");
        put("Касание рекламы не открывает WhatsApp", "Tapping an ad does not open WhatsApp");
        put("Скрыть рекламу в ленте", "Hide feed ads");
        put("Без рекламных постов", "No sponsored posts");
        put("Фото без лишнего сжатия", "Photos without extra compression");
        put("Качество JPEG 100 вместо 75–85", "JPEG quality 100 instead of 75–85");
        put("Видео в высоком битрейте", "High bitrate video");
        put("До ~12 Мбит/с вместо 8 у 1080p", "Up to ~12 Mbps instead of 8 at 1080p");
        put("Память", "Storage");
        put("Сколько занимает Naurgram, очистка мусора", "Space used by Naurgram, cleanup");
        put("Уведомления в фоне", "Background notifications");
        put("Проверка и настройки системы", "Status and system settings");
        put("Меню разработчика", "Developer menu");
        put("Удерживайте «Главную». Перезапуск; может ломать комментарии рилсов", "Hold Home. Needs restart; may break reel comments");
        put("Настройки мода", "Mod settings");
        put("Изменения действуют сразу", "Most changes apply immediately");
        put("Сегодня -- ", "Today: ");
        put("Пока пусто. Сюда попадут сообщения, которые собеседники удалят.", "Empty for now. Messages that others unsend will appear here.");
        put(" шт. -- то, что отозвали собеседники", " unsent by others");
        put("Очистить журнал", "Clear log");
        put("Скопировать ник", "Copy username");
        put("Скопировать ссылку на профиль", "Copy profile link");
        put("Поделиться ссылкой", "Share link");
        put("Поделиться профилем", "Share profile");
        put("Скопировано: ", "Copied: ");
        put("Копировать", "Copy");
        put("Подписан(-а) на вас", "Follows you");
        put("Уведомления запрещены в системе", "Notifications are blocked in system settings");
        put("Служба уведомлений не запущена", "Notification service is not running");
        put("Работают", "Working");
        put("Работают, но система может усыпить", "Working, but the system may put the app to sleep");
        put("✓ Уведомления разрешены\n", "✓ Notifications allowed\n");
        put("✗ Уведомления запрещены\n", "✗ Notifications blocked\n");
        put("✓ Служба уведомлений запущена\n", "✓ Notification service running\n");
        put("✗ Служба уведомлений не запущена\n", "✗ Notification service not running\n");
        put("✓ Без ограничений батареи\n", "✓ No battery restrictions\n");
        put("✗ Система может усыплять Naurgram\n", "✗ The system may put Naurgram to sleep\n");
        put("\nНа Xiaomi включите «Автозапуск» и в «Контроле активности» -- «Нет ограничений».", "\nOn Xiaomi, turn on Autostart and set Battery saver to “No restrictions”.");
        put("Автозапуск (Xiaomi)", "Autostart (Xiaomi)");
        put("Батарея и разрешения", "Battery and permissions");
        put("Откройте «Поделиться» один раз -- здесь появятся частые контакты", "Open Share once and your frequent contacts will appear here");
        put("Закрепить контакты", "Pin contacts");
        put("Не получилось, отправьте через «Поделиться»", "That did not work, please send it from Share");
        put("Открепить", "Unpin");
        put("Вернётся на своё место", "Moves back to its usual place");
        put("Откреплено", "Unpinned");
        put("Закрепить наверху", "Pin to top");
        put("Первым здесь и в веере по удержанию самолётика", "First here and in the quick share fan");
        put("Закреплено", "Pinned");
        put("Все закреплённые", "All pinned contacts");
        put("Пока никого нет. Откройте «Поделиться» -- контакты оттуда появятся здесь.", "Nobody yet. Open Share and contacts from it will appear here.");
        put("Первые в «Поделиться» и в веере. В «Поделиться» можно просто удержать контакт.", "First in Share and in the fan. You can also hold a contact in Share.");
        put("Отправлено · ", "Sent · ");
        put("Не отправилось", "Not sent");
        put(" и ещё ", " and ");
        put("Скорость и воспроизведение", "Speed and playback");
        put(" КБ", " KB");
        put(" МБ", " MB");
        put(" ГБ", " GB");
        put("Naurgram занимает ", "Naurgram uses ");
        put("Всего: ", "Total: ");
        put("Старые копии настроек Instagram: ", "Old copies of Instagram settings: ");
        put("Очередь аналитики: ", "Analytics queue: ");
        put("Кеш (картинки, видео): ", "Cache (pictures, videos): ");
        put("Что занимает место", "What takes up space");
        put("Удалить старые копии настроек", "Delete old settings copies");
        put("Сейчас, без перезапуска", "Now, without a restart");
        put("Освобождено ", "Freed ");
        put("Очистить всё и перезапустить", "Clear everything and restart");
        put("Ещё аналитика и кеш -- освободится ~", "Analytics and cache too, frees ~");
        put("Понятно", "Got it");
        put("Готово", "Done");
        put("Сегодня", "Today");
        put("\nВ среднем за день — ", "\nDaily average — ");
        put(" ч ", " h ");
        put(" мин", " min");
    }
}
