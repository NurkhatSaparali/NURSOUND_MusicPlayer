# 🎵 NURSOUND Music Player

Бесплатный музыкальный плеер без рекламы и подписок для **Android** и **iPhone (iOS)** — объединяет **YouTube Music** и **Spotify** в одном месте *(на базе open-source [SimpMusic](https://github.com/maxrave-dev/SimpMusic), лицензия GNU GPLv3)*.

---

## Выберите ваш телефон для скачивания

| Платформа | Прямая ссылка | Как устанавливать |
|---|---|---|
| **🤖 Android** *(Samsung, Xiaomi, Pixel, Poco и др., Android 8.0+)* | **[📥 Скачать NURSOUND-v2.9.4-universal.apk (55 МБ)](https://github.com/NurkhatSaparali/NURSOUND_MusicPlayer/raw/apk-releases/NURSOUND-v2.9.4-universal.apk)** | Скачать `.apk` прямо на телефон → нажать «Установить» |
| **🍎 iPhone (iOS 16+)** | **[📥 Скачать iOS .IPA (v2.9.0, 33 МБ)](https://github.com/maxrave-dev/SimpMusic/releases/download/v2.9.0/SimpMusic-2.9.0-c2162d5-unsigned.ipa)** + источник SideStore/AltStore ниже | Через бесплатный **SideStore** / **AltStore** / **Sideloadly** *(см. инструкцию ниже)* |

> ⚠️ **Важно:** файл `.apk` подходит **только для Android**, на iPhone он не откроется. Для **iPhone** нужен файл `.ipa` (или источник SideStore/AltStore из раздела ниже).

---

## 🤖 Подробная инструкция для Android

1. Нажмите на ссылку: **[Скачать NURSOUND-v2.9.4-universal.apk (единый универсальный файл)](https://github.com/NurkhatSaparali/NURSOUND_MusicPlayer/raw/apk-releases/NURSOUND-v2.9.4-universal.apk)** *(подходит для любых процессоров: `arm64-v8a`, `armeabi-v7a`, `x86_64`, проверен на эмуляторе Android 14)*.
2. Откройте скачанный файл в «Загрузках» и нажмите **«Установить»**.
   - Если Android спросит разрешение на установку неизвестных приложений из браузера — включите тумблер **«Разрешить»**.
   - Если у вас уже стояла старая версия NURSOUND — новая просто установится поверх, **все плейлисты и лайки сохранятся**.
3. **Чтобы музыка никогда не останавливалась с выключенным экраном** *(особенно важно для Samsung One UI / Xiaomi HyperOS)*:
   - Откройте **Настройки телефона → Приложения → NURSOUND → Батарея → Не ограничено**.

---

## 🍎 Подробная инструкция для iPhone (iOS 16+)

Apple не разрешает ставить приложения напрямую из браузера без App Store, поэтому на iPhone установка идёт через бесплатный **SideStore** (компьютер нужен **только один раз** для установки самого SideStore — дальше обновления идут по Wi-Fi прямо с телефона):

### Способ 1: SideStore / AltStore *(рекомендуется)*
1. Установите **[SideStore](https://sidestore.io/)** (или [AltStore](https://altstore.io/)) на свой iPhone.
2. Откройте **SideStore → Sources → `+`** и вставьте ссылку на источник:
   ```text
   https://raw.githubusercontent.com/NurkhatSaparali/NURSOUND_MusicPlayer/main/altstore-source.json
   ```
3. Нажмите **Get / Установить**.

### Способ 2: Вручную через `.ipa` *(Sideloadly / Feather / TrollStore / ESign)*
1. Скачайте готовый **[iOS `.ipa` файл (v2.9.0, 33 МБ)](https://github.com/maxrave-dev/SimpMusic/releases/download/v2.9.0/SimpMusic-2.9.0-c2162d5-unsigned.ipa)**.
2. Установите скачанный `.ipa` через **Sideloadly** (с ПК/Mac), **SideStore**, **Feather** или **TrollStore**.

---

## ✨ Возможности NURSOUND

- 🎧 **Фоновое воспроизведение** при выключенном экране, управление с экрана блокировки, наушников и Android Auto
- 🔀 **Объединение YouTube + Spotify вместе** *(Android v2.9.1)*: нажмите **`+`** вверху приложения → **«Импорт Spotify и YouTube»** — войдите в свой Spotify *(подтянутся все плейлисты, включая приватные и «Любимые треки»)* или вставьте любую ссылку Spotify / YouTube, и сохраните треки в новый или **уже существующий** плейлист без дубликатов
- 🌍 **Русский и английский интерфейс** (плюс ещё 26 языков)
- 📝 **Синхронные тексты песен** (Spotify / Apple Music / LRCLIB), **10-полосный эквалайзер** + AutoEq, офлайн-скачивание, SponsorBlock
- 🔒 **FOSS-сборка** — без рекламы, подписок и трекеров

---

## 📜 Лицензия

NURSOUND основан на open-source проекте **[SimpMusic](https://github.com/maxrave-dev/SimpMusic)** и распространяется под лицензией **[GNU General Public License v3.0](LICENSE)**.
