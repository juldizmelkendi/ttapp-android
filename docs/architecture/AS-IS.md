# AS-IS (v1.9.5) — краткая карта

Полный тирдаун: docs/ALMANAC.md (часть I). Здесь — актуальная сводка на `v1.9.5`.

## Модули
- `BotEngine.kt` (root, 1357, `allow_sending_without_reply` во всех 6 reply-вызовах) — оркестратор очереди, Telegram-хендлеров и фолбэков (сокращён с 2024 → 1473 → 1357).
- `MainActivity.kt` (ui, 1297) — основной экран настроек, очереди и LAN-синхронизации.
- `FullTrackFinder.kt` (network, 921) — 7 источников [scope: изоляция, не расширение].
- `LanSyncClient.kt` (sync, 471) — LAN-протокол (`takeBotFromPc` ждёт подтверждение `bot_stop`).
- `BotForegroundService.kt` (service, 350) — per-user FIFO, at-least-once.
- `BootReceiver.kt` (service) — автозапуск после перезагрузки при `autoStart = true`.
- `QueueStore.kt` (core, 297) — `QueueItem` 38 полей, LWW-merge.
- Вынесенные пакеты:
  - `core/common/` — `ErrorCatalog`, `Format`, `ScanException` (+ тесты).
  - `ingest/limiter/` — `TikTokRateLimiter` (`RateLimiterTest`).
  - `ingest/probe/` — `VideoUrlProbe`.
  - `ingest/resolver/` — `TikTokCookieJar`, `ShortUrlResolver` (`ShortUrlResolverTest`).
  - `ingest/sources/` — `TikwmSource`, `TikTokWebSource`, `CobaltSource` (`error.code` на `4xx/5xx`, `SourceParsersTest`, `CobaltSourceTest`).
  - `media/` — `Downloader`, `FileSaver` (+ тесты).
  - `recognize/` — `AudioSampler`, `DurationLookup`, `RecognitionEngines`, `RecognitionMatching`, `RecognitionSelector` (+ тесты).
  - `telegram/` — `TelegramApi`, `TypingHeartbeat`, `MessageCleanup`, `MenuBuilder`, `ButtonsBuilder`, `StatusTextBuilder` (+ тесты).
- Прочие: `AppUpdater`, `UserStore`, `BotState`, `VideoTextRecognizer` (ML Kit OCR + `TikTokCookieJar`/`Referer`), `TrackRecorder`, `SecurePrefs`, `BotConfig`, `UiFeedback`, `ShazamNative`, `lib.rs`.

## Закрытые находки (`v1.9.1`–`v1.9.3`)
- **F9**: явный `cleartextTrafficPermitted="false"` для всех внешних доменов в `network_security_config.xml`.
- **F10**: UDP-discovery не подставляет существующий токен для нового/неподтверждённого `deviceId`.
- **F11**: `continue-on-error` снят с `cargo-ndk` в CI.
- **F16**: телефон не запускает polling, если `bot_stop` на ПК не подтверждён (защита от `409 Conflict`).
- **F17**: добавлен `RECEIVE_BOOT_COMPLETED` и `BootReceiver`.
- **OCR / F2**: `VideoTextRecognizer` использует `TikTokCookieJar.shared` и `Referer` для TikTok CDN; убраны wildcard-импорты.
- **Тесты**: 16 JVM-тест-файлов в `app/src/test/`.
- **STE-доки**: 8 модулей в `docs/en/modules/`.

## Закрытые находки (`v1.9.4`)
- `RecognitionMatching.isOriginalSoundTitle`: локализованная метка оригинала (29 фраз, целые слова).
- `RecognitionSelector`: единый выбор Shazam/AudD для сканирования и очереди, JVM-тесты.
- `F3`: `Thread.sleep` убран из `BotEngine` (пауза retry — `TikTokRateLimiter.backoff`).
- `F12`: `signingConfigs.release` из env; CI собирает `assembleRelease` и публикует подписанный APK при наличии `RELEASE_KEYSTORE_BASE64`.
- `F15`: `security-crypto:1.1.0` (стабильная).

## Закрытые находки (`v1.9.5`)
- `F5` (intake): `enqueuePending` ставит ссылку в очередь без сети; сеть и распознавание — в `processQueueItem` (`hydrateItem`).

## Открытые находки
- God-файлы: `BotEngine.kt` (~1360), `MainActivity.kt` (1319), `activity_main.xml` (1580).
- `F8`: `DEFAULT_AUDD_TOKEN` в BuildConfig (ключ из Secret в публичном APK).
- `F14`: bundled ML Kit ~52 МБ.
- `TypingHeartbeat`: `Thread.sleep(200)` в цикле heartbeat (фоновый поток).

## Контракты
- `QueueItem`: 39 полей (v1.9.5: `needsScan`), camelCase, паритет с Windows (Rust читает неизвестное поле как default).
- `QueueStatus`: `QUEUED` / `WORKING` / `DONE` / `ERROR`.
- LAN API: `17845` (`X-Sync-Token`), `17846` (UDP discovery); `ping`/`queue`/`sync`/`config`/`blobs`/`command`.
