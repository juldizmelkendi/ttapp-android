## v1.9.4 — Возврат распознавания треков (локализованный «оригинальный звук»)

По боевым логам v1.9.3: OCR работал, но Shazam/AudD не применяли найденный трек.

- **Причина**: TikTok пишет метку оригинала на языке региона («оригинальный звук», «оригінальний аудіозапис», «son original» и др.), а код искал только английское `original sound`. Из-за этого метка считалась названием трека, а проверка совпадения с TikTok (`titlesMatch`) молча отклоняла любой найденный Shazam/AudD трек.
- **Фикс**: добавлен `RecognitionMatching.isOriginalSoundTitle` (29 локализованных вариантов, проверка по целым словам). Используется для `musicOriginal`, выбора названия ролика и проверки совпадения с TikTok при сканировании и при обработке очереди.
- **Выбор результата**: при обработке очереди generic-тег (`white noise` и т.п.) больше не может победить, если второй движок ничего не нашёл.
- **Старые пункты очереди**: локализованная метка оригинала в уже сохранённом `title` теперь тоже считается оригинальным звуком: бот не ищет полную версию по названию «оригинальный звук» и ставит `TikTok Audio`.
- **Сканирование**: если Shazam не нашёл трек, принимается подтверждённый AudD (раньше AudD использовался только как проверка Shazam). Убрано условие `ShazamNative.isAvailable()` вокруг всего блока — AudD работает и без нативной библиотеки.
- **Диагностика**: в лог пишется причина отказа («Shazam/AudD: совпадений нет», «Shazam … не совпал с TikTok …», «Shazam и AudD не совпали …») вместо молчаливого пропуска.
- **Тесты**: добавлены проверки `isOriginalSoundTitle` в `RecognitionMatchingTest` и `RecognitionSelectorTest`.
- **Альманах §15**: выбор результата Shazam/AudD вынесен в чистой модуль `recognize/RecognitionSelector.kt`; сканирование и очередь используют одну логику. `sendAudioFile` вынесен из `BotEngine` в `telegram/api/TelegramApi.kt`.
- **F3**: пауза retry в `fetchTikwmHost` идёт через `TikTokRateLimiter.backoff` (инъектируемый sleep); `Thread.sleep` в `BotEngine` больше нет.
- **F12**: `signingConfigs.release` из env (`RELEASE_KEYSTORE_PATH`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`). CI собирает `assembleRelease` (проверка R8) и публикует подписанный APK, если задан секрет `RELEASE_KEYSTORE_BASE64`; иначе — debug APK.
- **F15**: `androidx.security:security-crypto` обновлён с `1.1.0-alpha06` до стабильной `1.1.0`.
