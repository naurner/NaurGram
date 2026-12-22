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

*Settings screen from an early build; the current list is longer.*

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
- True black AMOLED theme
- Optional: hide feed ads
- Storage cleanup, time spent in the app

Please respect other people. Do not save or share someone's private photos and messages without their consent.

## Compatibility

| | |
|---|---|
| Instagram | **453.0.0.55.79** only |
| Android | 9+ (tested on 12 and 16) |
| Framework | LSPatch, no root needed |
| Module UI language | Russian |

Some hooks find their targets at runtime with [DexKit](https://github.com/LuckyPray/DexKit), others use obfuscated class names from version 453. On other versions, expect some features to be off or broken.

## Build

You need JDK 17+, the Android SDK (platform 36) and Gradle 8.13+.

```sh
gradle :app:assembleDebug
```

The module is written to `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions also builds it on every push; look for the `naurgram-module` artifact.

## Install

1. Get Instagram 453.0.0.55.79 yourself.
2. Patch it with [LSPatch](https://github.com/JingMatrix/LSPatch), embedding the module APK.
3. Uninstall the official Instagram, because the signatures differ, then install the patched APK.

## Contributing

Pull requests are welcome. Good places to start:

- translate the module UI: strings are currently hard-coded in Russian
- replace hard-coded `X.…` class names with DexKit lookups
- port hooks to newer Instagram versions

Do not attach Instagram APKs or decompiled Instagram code to issues or pull requests.

## Credits

- [InstaEclipse](https://github.com/Xposed-Modules-Repo/ps.reso.instaeclipse) by ReSo7200: ideas for several hooks
- [DexKit](https://github.com/LuckyPray/DexKit), [LSPatch](https://github.com/JingMatrix/LSPatch), Xposed API

## License

[GPL-3.0](LICENSE)

---

## По-русски

Naurgram: Xposed-модуль для Instagram. Незаметный просмотр сторис, директ без «Просмотрено» и «печатает…», скачивание, быстрая отправка, скрытые чаты, чёрная тема и другое. Интерфейс на русском.

- Работает с версией Instagram **453.0.0.55.79**, рут не нужен.
- Настройки: удерживайте кнопку **≡** в своём профиле.
- Готового Instagram здесь нет, только код модуля. Модуль встраивается в ваш APK через LSPatch.
- Моды нарушают правила Instagram, **аккаунт могут ограничить или заблокировать**. Используйте запасной.
- Не сохраняйте и не распространяйте чужие личные фото и переписку без согласия.
