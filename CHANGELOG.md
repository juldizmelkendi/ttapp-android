# Changelog — TikTok MP3 Bot (Android)

## v1.6.0 — 2027-01-01
### Added
- **Полная версия в Telegram (`BotEngine.kt`)**: если найден полный трек (до 50 МБ), в чат отправляется он, а не фрагмент TikTok; подпись `💿 Полная версия (источник)`. Фрагмент — только запасной вариант.
- **Cobalt из GitHub Secrets (`BotConfig.kt`, `app/build.gradle.kts`, workflow)**: `COBALT_API_URL` и `COBALT_API_KEY` попадают в `BuildConfig`; поля в приложении работают как override.
- **Cobalt-фолбэк для SoundCloud и Piped (`FullTrackFinder.kt`)**: при неудаче прямого скачивания кандидат качается через Cobalt.
- **Запись звука (резерв)**: `TrackRecorder.kt` + карточка в «Продвинутом» — запись с микрофона в `.m4a`, кнопки «Записать» / «Стоп» / «Поделиться».
- **CI на pull request** и README с инструкцией по секретам.
### Changed
- Версия 1.6.0 (versionCode 13); подсказки в интерфейсе обновлены.

## v1.5.0 — 2027-01-01
### Added
- **Отклик в Telegram (`BotEngine.kt`)**: статус-сообщение с пошаговым прогрессом для ссылок и кнопок очереди, `sendChatAction` («печатает…»), удаление статуса после ответа.
- **Меню вместо команд**: кнопки «📊 Статус» (обновляемый экран: онлайн, очередь, статистика, активность, uptime), «📥 Очередь», «❓ Помощь» и «⬅️ Меню»; экраны открываются в том же сообщении. Команды `/status`, `/ping`, `/queue`, `/help` убраны, `/start` оставлен. В личке бот отвечает подсказкой и меню на сообщение без ссылки, в группах молчит.
- **Прогресс очереди**: «Скачать все» / «Только последний» показывают `Скачиваю N из M` и итог «✅ Готово».
### Changed
- **tikwm**: адаптивный кулдаун 30с → 60с → 120с → 5 мин вместо 15 минут, сброс после успеха; пробуются оба хоста.
- **Темп**: tikwm ~1.1–1.4с, TikTok web ~1.5–2.5с вместо 3.5–6с; убрана лишняя пауза между ссылками.
- **AudD**: лимит — 5 мин, ошибка ключа — 1 час.
- **Ссылки на звук**: обновляются по `updatedAtMs` (15 мин), а не по `addedAtMs`.
### Fixed
- `replyStatus` сохраняется из настроек (раньше всегда `true`).

## v1.4.6 — 2027-01-01
### Fixed
- **CookieJar для TikTok web → CDN (`BotEngine.kt`)**: добавлен общий `BotEngine.sharedCookieJar`, сохраняющий `tt_chain_token`, `ttwid`, `msToken` со страницы TikTok и передающий их в `probeVideoDetail()`, `previewClient` и потоковый fallback `VideoView` (убирает типовой `HTTP 403` на `tiktok-web` CDN-кандидатах).
- **Приоритет H.264/AVC (`extractTikTokVideoPlayUrls`)**: кандидаты `h265`/`hevc`/`bytevc1` понижены ниже `h264`, чтобы встроенный `VideoView` не падал на аппаратных кодеках.
- **Сброс возраста ссылки (`refreshStreamUrls`)**: теперь обновляется `updatedAtMs`; диалог превью проверяет `maxOf(item.updatedAtMs, item.addedAtMs)`.
- **Фоллбэк и диагностика (`MainActivity.kt`)**: в потоковый fallback передаются `User-Agent`, `Referer` и `Cookie`; добавлена кнопка **«В браузере»** и логирование HTTP-кода ошибки в `downloadPreviewFile()`.

## v1.4.5 (из твоего репо)
- `video probe via plain GET (no Range) + per-candidate reason logging`.
