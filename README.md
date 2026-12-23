<div align="center">
  <img src="docs/icon.png" width="96" alt="Naurgram icon">
  <h1>Naurgram</h1>
  <p>An Xposed module that adds privacy switches, downloads and a cleaner UI to Instagram for Android.</p>
  <p><a href="#по-русски">По-русски</a></p>
</div>

> [!WARNING]
> Unofficial project, not affiliated with Meta or Instagram. Modified clients break Instagram's Terms of Use, and **your account may be restricted or banned**. Use a spare account.

This repository contains only the module's own source code. It does not include Instagram, its code or a patched APK.

<img src="docs/settings.png" width="280" alt="Mod settings inside Instagram">

*Settings screen from an early build in Russian; the current list is longer and available in English.*

## Features

Most features have a switch: long-press the **≡** button on your own profile.

**Privacy**
- View stories and live streams without appearing in the viewer list
- No "Seen", no "typing…", no online status
- View-once photos and videos: not marked as opened, can be saved
- Unsent messages stay in the chat, with a log
- Hidden chats behind a PIN
- Usage analytics are not sent

**Media**
- Download posts, reels, stories and message media
- Full-size profile pictures
- Photo uploads at JPEG quality 100, video uploads at a higher bitrate

**Comfort**
- Quick share: long-press Share to get your frequent and pinned contacts
- Hold a reel to pause, hold its edge for 2x speed
- Stories do not advance on their own, feed videos do not autoplay
- Copy captions, comments, bios and usernames
- Exact timestamps, "follows you" label, chat export to a text file
- Themes: Naurgram violet, true black AMOLED or the original colors
- 8 app icons of our own: Naurgram, Retro, Night, Neon, Sunset, Gold, Light, Pixel
- Optional: hide feed ads
- Storage cleanup, time spent in the app

Please respect other people. Do not save or share someone's private photos and messages without their consent.

## Compatibility

| | |
|---|---|
| Instagram | **460.0.0.45.74** or **453.0.0.55.79** |
| Android | 9+ (tested on 12 and 16) |
| Framework | LSPatch, no root needed |
| Module UI language | English, Russian |

Some hooks find their targets at runtime with [DexKit](https://github.com/LuckyPray/DexKit), others use obfuscated class names listed per version in [`V.java`](app/src/main/java/ru/lexa/igmod/V.java). On other versions, expect some features to be off or broken.

## Build

You need JDK 21+, the Android SDK (platform 36) and Gradle 8.13+.

```sh
gradle :installer:assembleDebug
```

This builds both the module (`app/build/outputs/apk/debug/app-debug.apk`) and the installer that contains it (`installer/build/outputs/apk/debug/installer-debug.apk`). LSPatch is downloaded during the build and checked against a fixed SHA-256. GitHub Actions also builds both on every push.

## Install

**On the phone, no computer needed**

1. Download `naurgram-installer-*.apk` from [Releases](https://github.com/naurner/NaurGram/releases/latest) and open it. Allow installs from your browser if Android asks.
2. Choose how to install it (see the table) and tap **Install Naurgram**. If you do not have Instagram 460 or 453, the app opens APKMirror instead: download the full bundle (`.apkm`) of version **460.0.0.45.74** for arm64-v8a, come back and tap **Choose a downloaded file**.
3. Allow the installer to install apps when it asks, and confirm Android's prompts.
4. Log in, open your profile and long-press **≡** to see the mod settings.

| | Next to Instagram (recommended) | Instead of Instagram |
|---|---|---|
| Regular Instagram | stays, with its account and drafts | has to be removed, unsent drafts are lost |
| Instagram built into the phone | works | not possible |
| Links and sharing | may open in the regular Instagram | open in Naurgram |
| Login through the Facebook app | may not work, use your password | not tested |
| Google Play | does not touch Naurgram | turn off automatic updates for Instagram |

Why remove anything at all? Android identifies an app by its internal name and signature. A modified app cannot have Meta's signature, so it cannot share the name with the original. "Next to Instagram" gives the copy its own name, `com.lexa.naurgram.app`.

To update the mod, install a newer installer and tap **Update**; you stay logged in. If Android refuses to install the newer installer, uninstall the old one first: it stores nothing you need.

What the installer does: it takes your own copy of Instagram, checks that it is signed by Meta, adds the module with [LSPatch](https://github.com/JingMatrix/LSPatch) on the phone and hands the result to Android. It has no internet permission. Instagram itself is not included, because that is Meta's code. You need a 64-bit ARM phone and about 800 MB of free space.

<details>
<summary><b>On a computer instead</b></summary>

1. Download `naurgram-module-*.apk` and `make-apks.py` from [Releases](https://github.com/naurner/NaurGram/releases/latest).
2. Get Instagram **460.0.0.45.74** (or 453.0.0.55.79) as `.apks`, `.xapk` or `.apkm`, matching your phone's CPU (usually arm64-v8a).
3. Download the command-line `.jar` from [LSPatch](https://github.com/JingMatrix/LSPatch/releases). You also need Python 3.8+ and Java 21+.
4. Put everything in one folder and run, with your own file names:

   ```sh
   python make-apks.py instagram.apks naurgram-module.apk lspatch.jar
   ```

   This creates `naurgram.apks`. Do not share this file.
5. This way makes only the "instead of Instagram" variant. Uninstall the official Instagram on the phone, copy `naurgram.apks` there and install it with [SAI (Split APKs Installer)](https://github.com/Aefyr/SAI). Or unzip it and use USB: `adb install-multiple *.apk` (in PowerShell: `adb install-multiple (Get-ChildItem *.apk).FullName`).

</details>

## Contributing

Pull requests are welcome. Good places to start:

- improve the English texts or add another language in [`L.java`](app/src/main/java/ru/lexa/igmod/L.java)
- replace hard-coded `X.…` class names with DexKit lookups
- port hooks to newer Instagram versions: add a name table to [`V.java`](app/src/main/java/ru/lexa/igmod/V.java)

Do not attach Instagram APKs or decompiled Instagram code to issues or pull requests.

## Credits

- [InstaEclipse](https://github.com/Xposed-Modules-Repo/ps.reso.instaeclipse) by ReSo7200: ideas for several hooks
- [DexKit](https://github.com/LuckyPray/DexKit), [LSPatch](https://github.com/JingMatrix/LSPatch), Xposed API

## License

[GPL-3.0](LICENSE)

---

## По-русски

Naurgram: Xposed-модуль для Instagram. Незаметный просмотр сторис, директ без «Просмотрено» и «печатает…», скачивание, быстрая отправка, скрытые чаты, фиолетовая и чёрная темы, 8 своих иконок и другое. Интерфейс на русском и английском.

- Работает с версиями Instagram **460.0.0.45.74** и **453.0.0.55.79**, рут не нужен.
- Настройки: удерживайте кнопку **≡** в своём профиле.
- Готового Instagram здесь нет: установщик встраивает мод в вашу собственную копию прямо на телефоне.
- Нужен телефон с 64-битным процессором ARM и около 800 МБ свободного места.
- Моды нарушают правила Instagram, **аккаунт могут ограничить или заблокировать**. Используйте запасной.
- Не сохраняйте и не распространяйте чужие личные фото и переписку без согласия.

### Установка

1. Скачайте `naurgram-installer-*.apk` из [Releases](https://github.com/naurner/NaurGram/releases/latest) и откройте его. Компьютер не нужен.
2. Выберите способ установки (см. таблицу) и нажмите **Установить Naurgram**. Если Instagram 460 или 453 у вас нет, приложение откроет APKMirror: скачайте полный набор (`.apkm`) версии **460.0.0.45.74** для arm64-v8a, вернитесь и нажмите **Выбрать скачанный файл**.
3. Разрешите установщику ставить приложения, когда он попросит, и подтвердите запросы Android.
4. Войдите в аккаунт, откройте профиль и удерживайте кнопку **≡**.

| | Рядом с Instagram (советуем) | Вместо Instagram |
|---|---|---|
| Обычный Instagram | остаётся вместе с аккаунтом и черновиками | надо удалить, неотправленные черновики пропадут |
| Instagram встроен в телефон | подходит | не получится |
| Ссылки и «Поделиться» | могут открываться в обычном Instagram | открываются в Naurgram |
| Вход через приложение Facebook | может не сработать, входите по паролю | не проверяли |
| Google Play | Naurgram не трогает | отключите автообновление Instagram |

Зачем вообще что-то удалять? Android различает приложения по внутреннему имени и подписи. У изменённого приложения не может быть подписи Meta, поэтому жить под одним именем с оригиналом оно не может. В варианте «Рядом» у копии своё имя, `com.lexa.naurgram.app`.

Чтобы обновить мод, установите новый установщик и нажмите **Обновить**, входить заново не придётся. Если новый установщик не ставится поверх старого, сначала удалите старый.
