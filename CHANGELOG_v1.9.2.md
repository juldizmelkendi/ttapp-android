## v1.9.2 — Безопасность, стабильность и декомпозиция (Альманах F1, F2, F9, F10, F16, F17)

- **F17 (`BootReceiver`)**: добавлен `RECEIVE_BOOT_COMPLETED` и `service/BootReceiver.kt` для автозапуска бота после перезагрузки телефона при включённом `autoStart`.
- **F16 (`takeBotFromPc`)**: телефон больше не запускает polling, если ПК не подтвердил остановку (`bot_stop`), — защита от Telegram `409 Conflict`.
- **F10 (UDP-discovery)**: `lanDiscoverBtn` больше не подставляет существующий токен для нового/неподтверждённого `deviceId` (только если `first.deviceId == existing.deviceId`).
- **F9 (`network_security_config.xml`)**: строгий HTTPS добавлен для всех внешних доменов (`tiktok.com`, `tiktokcdn.com`, `byteoversea.com`, `ibyteimg.com`, `muscdn.com`, `ttwstatic.com`, `itunes.apple.com` и ранее добавленных API).
- **OCR / F2 (`VideoTextRecognizer`)**: подключён общий `TikTokCookieJar.shared` и заголовок `Referer: https://www.tiktok.com/` для TikTok CDN (фикс `HTTP 403` при скачивании видео для OCR); убраны wildcard-импорты.
- **F1 (`RateLimiter`)**: лимитер темпа и адаптивный backoff (`30с -> 60с -> 120с -> 240с -> 300с`) вынесены из `BotEngine.kt` в `ingest/limiter/RateLimiter.kt` + `RateLimiterTest.kt`.
- **F1 (`ButtonsBuilder`)**: построение inline-клавиатур трека, обратной связи и очереди вынесено из `BotEngine.kt` в `telegram/render/ButtonsBuilder.kt` + `ButtonsBuilderTest.kt`.
- **F1 (`CobaltSource`)**: сборка запроса, парсинг ответа и oEmbed payload для Cobalt API вынесены в `ingest/sources/CobaltSource.kt` + `CobaltSourceTest.kt`.
- **F1 (`StatusTextBuilder`)**: форматирование аптайма, статуса и экрана ошибок Telegram вынесено в `telegram/render/StatusTextBuilder.kt` + `StatusTextBuilderTest.kt`.
- **F1 (`ShortUrlResolver`)**: раскрытие и кэширование коротких ссылок TikTok (`vt./vm.`, `/t/`) вынесены из `BotEngine.kt` в `ingest/resolver/ShortUrlResolver.kt` + `ShortUrlResolverTest.kt`.
- **`BotEngine.kt`**: сокращён с `1473` до `1352` строк (−121 строк), включая сводку очереди и пустую клавиатуру в `StatusTextBuilder`/`ButtonsBuilder`.
- **Tests (`AppUpdater`)**: `isNewerVersion` открыт как `internal` и покрыт `AppUpdaterVersionTest.kt`.
- **Docs (ASD-STE100 & AS-IS)**: обновлён `docs/architecture/AS-IS.md` под `v1.9.2`; добавлены `BootReceiver.md`, `RateLimiter.md`, `ButtonsBuilder.md`, `CobaltSource.md`, `StatusTextBuilder.md`, `ShortUrlResolver.md`, `VideoTextRecognizer.md`.
