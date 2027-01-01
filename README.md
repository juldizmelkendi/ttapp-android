# TikTok MP3 Bot (Kotlin / Android)

Готовый Android-проект на Kotlin с фоновым сервисом (`ForegroundService`), вкладками **Основное / Очередь / Продвинутое**, белым/чёрным списком, автозапуском, выбором папки через SAF, дедупликацией по SHA-256, понятными ошибками с кодом `#XXXX`, меню в Telegram вместо команд и поиском полных версий треков.

## Как получить готовый APK через GitHub
1. Залей проект в репозиторий GitHub.
2. Открой вкладку **Actions** → **Build Android APK** → дождись зелёной сборки.
3. Готовый APK: вкладка **Releases** (при новой версии с `CHANGELOG_vX.md` тег и релиз создаются автоматически) или **Artifacts** последней сборки.

## Секреты GitHub (Settings → Secrets and variables → Actions)
Добавляются как **New repository secret**, имена — точно такие:

| Secret | Что это | Обязателен |
| --- | --- | --- |
| `AUDD_DEFAULT_TOKEN` | Токен AudD для распознавания треков (audd.io → Dashboard → API token) | Да, если нужен AudD |
| `COBALT_API_URL` | URL вашего Cobalt API, например `https://cobalt.example.com` | Да, для полных треков с YouTube/SoundCloud |
| `COBALT_API_KEY` | API-ключ Cobalt (если на инстансе включена авторизация) | Нет |

После добавления/изменения секретов пересобери APK: **Actions → Build Android APK → Run workflow** (или сделай любой push в `main`). Секреты попадают в APK только во время сборки.

Те же значения можно ввести вручную в приложении: вкладка **Продвинутое** → поля **AudD токен**, **Cobalt API URL**, **Cobalt API ключ**. Значения из приложения имеют приоритет над встроенными.

### Где взять Cobalt
- Свой инстанс: `docker run -d --name cobalt -p 9000:9000 -e API_URL=https://ваш-домен/ ghcr.io/imputnet/cobalt:latest` (подробнее: https://github.com/imputnet/cobalt/blob/main/docs/run-an-instance.md). Для публичного доступа включи авторизацию по `Api-Key` и укажи ключ в `COBALT_API_KEY`.
- Либо публичный инстанс Cobalt, если он пускает без ключа; URL указывается без `/` в конце (можно и с ним — бот обрежет).
- Авторизация: заголовок `Authorization: Api-Key <ключ>` (не `Bearer`).

## Запись звука (резерв)
Вкладка **Продвинутое** → карточка **Запись звука (резерв)**. Кнопка «● Записать» пишет звук с микрофона в `.m4a` (AAC) в память приложения, «■ Стоп» завершает запись, «Поделиться» отправляет файл в другое приложение (например, в Telegram). Это запасной вариант, если полную версию трека не нашли в сети: включи трек на колонке/другом устройстве и запиши.

## Как собрать локально
Открой папку в **Android Studio** → **Build → Build Bundle(s) / APK(s) → Build APK(s)**. Для Cobalt/AudD можно задать переменные окружения `AUDD_DEFAULT_TOKEN`, `COBALT_API_URL`, `COBALT_API_KEY` перед сборкой.
