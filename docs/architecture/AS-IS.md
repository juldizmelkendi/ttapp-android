# AS-IS (v1.9.1) — краткая карта

Полный тирдаун: docs/ALMANAC.md (часть I). Здесь — сводка.

## Модули
- BotEngine.kt (root, 2024) — god-class, ~21 кластер ответственности.
- MainActivity.kt (ui, 1298) — god-activity.
- FullTrackFinder.kt (network, 921) — 7 источников [scope: изоляция, не расширение].
- LanSyncClient.kt (sync, 469) — LAN-протокол.
- BotForegroundService.kt (service, 350) — per-user FIFO, at-least-once.
- QueueStore.kt (core, 297) — QueueItem 38 полей, LWW-merge.
- Прочие: AppUpdater, UserStore, BotState, VideoTextRecognizer (ML Kit OCR),
  TrackRecorder, SecurePrefs, BotConfig, UiFeedback, ShazamNative, lib.rs.

## Ключевые находки
- God-классы; wildcard-импорты; BotEngine в корне.
- Thread.sleep в троттлинге; «тихие» отказы; нет Result/ErrorCatalog.
- Приём не мгновенный; нет per-item статуса/зачистки; typing без heartbeat.
- AUDD-токен в BuildConfig (публичный APK); cleartext глобально; UDP-discovery без auth.
- continue-on-error у cargo-ndk; debug-подпись; нет тестов/lint/SAST/STE.
- APK ~52 МБ (ML Kit bundled).

## Контракты
- QueueItem: 38 полей, camelCase, паритет с Windows.
- QueueStatus: QUEUED/WORKING/DONE/ERROR.
- LAN API: 17845 (X-Sync-Token), 17846 (UDP discovery); ping/queue/sync/config/blobs/command.
