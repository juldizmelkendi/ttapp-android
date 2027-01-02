# Альманах ttapp-android
## Полный тирдаун · декомпозиция · канон разработки
### Базовая версия: v1.9.1 (versionCode 18), HEAD eecd679. Язык: русский.

Это единый самодостаточный документ. Он объединяет: (1) полный тирдаун реального
кода, (2) предельную декомпозицию «один файл — одна часть модуля», (3) канон
очереди и UX, (4) контекстную документацию и ASD-STE100, (5) DevSecOps, (6) план
исполнения. Документ опирается на фактический разбор v1.9.1, а не на общие слова.

> **Язык.** Рабочий язык — русский. Модульные .md пишутся на русском по
> адаптированным правилам ASD-STE100; английская версия — для формального
> STE-гейта (часть IV). Дух подхода — в §20, не «плашка».

### Оглавление
- Часть 0. Канон: §1 принципы, §2 границы.
- Часть I. Тирдаун AS-IS: §3 инвентаризация, §4 разбор модулей, §5 контракты,
  §6 конкурентность, §7 ошибки, §8 безопасность, §9 CI, §10 UX-разрывы, §11 размер,
  §12 реестр находок.
- Часть II. Декомпозиция TO-BE: §13 целевые пакеты, §14 микро-дерево и ассеты,
  §15 маппинг BotEngine, §16 маппинг MainActivity, §17 изоляция FullTrackFinder,
  §18 контракты и DI.
- Часть III. Очередь и UX: §19 архитектура очереди и канон UX.
- Часть IV. Документация и ASD-STE100: §20 дух, §21 стандарт и язык, §22 правила,
  §23 глоссарий, §24 шаблон и примеры, §25 STE в CI, §26 docs-as-code.
- Часть V. DevSecOps: §27 CI, §28 подпись, §29 секреты, §30 сеть, §31 размер, §32 процессы.
- Часть VI. Исполнение: §33 дорожная карта, §34 верификация/откат, §35 метрики,
  §36 риски, §37 тесты, §38 front/back, §39 наблюдаемость.
- Приложения A–E.

---

# Часть 0. Канон

## §1. Принципы (каноны разработки)
1. **Предельная декомпозиция.** Один файл в папке = одна часть модуля = одна
   ответственность. Целевой размер 30–80 строк. Патч ошибки = **один файл,
   ±15–20 строк**, а не правка «тыщи строк».
2. **Тонкие оркестраторы.** Оркестратор только связывает кирпичи; логики в нём нет.
3. **Отдельная папка ассетов.** `assets/` (анимации, шрифты, звуки) отдельно от кода
   и от `res/`; дизайн-токены в `res/values`, без хардкода.
4. **Документ рядом с модулем.** У каждого модуля один контекстный .md (§24) и тест.
   Документ патчится вместе с кодом маленьким диффом.
5. **ASD-STE100 как дисциплина, не плашка.** Один термин — одно значение; одна
   мысль — одно предложение; ясность = безопасность (§20–26).
6. **Поведение-сохраняющий рефакторинг.** Strangler fig, маленькие PR, зелёный CI.
7. **Контракты стабильны.** QueueItem/Config/LAN API версионированы, обратная
   совместимость (camelCase, default-поля).
8. **Очередь мгновенна и наглядна.** Приём без сети; per-item статус у ссылки;
   анимация + «печатает…»; зачистка сообщений юзера (§19).
9. **DevSecOps в CI.** Lint/tests/SAST/STE/подпись — обязательные гейты.
10. **Всё проверяемо.** Критерии приёмки в каждом разделе; метрики до/после (§35).

## §2. Границы (scope)
- Канон охватывает инженерию всего приложения: ingestion TikTok, распознавание,
  очередь, LAN-синхронизация, превью, обновлятор, UI, CI, безопасность, документация.
- `FullTrackFinder.kt` (поиск/загрузка полных треков с нелицензионных агрегаторов)
  **инвентаризуется и изолируется за интерфейс**, но расширение его источников и
  эффективности скачивания **не выполняется**. То же — использование `TrackRecorder`
  для записи чужого лицензионного контента. Остальной канон от этого не зависит.

---

# Часть I. Тирдаун AS-IS (факты v1.9.1)

## §3. Инвентаризация
Пакеты после сплита v1.9.1: `core / network / sync / service / ui`; `BotEngine` и
`ShazamNative` остались в корне. Импорты — wildcard (`import ...core.*` и т.д.).

| Модуль | Пакет | Строк | Роль |
|---|---|---|---|
| BotEngine.kt | root | 2024 | god-class: ~21 кластер ответственности |
| MainActivity.kt | ui | 1298 | god-activity: UI+логика+превью+LAN+обновлятор |
| FullTrackFinder.kt | network | 921 | 7 источников полных треков [scope] |
| LanSyncClient.kt | sync | 469 | LAN-протокол, discovery, blob-передача |
| BotForegroundService.kt | service | 350 | per-user FIFO, long-polling, foreground |
| QueueStore.kt | core | 297 | QueueItem (38 полей), LWW-merge, tombstones |
| QueueAdapter.kt | ui | 267 | RecyclerView очереди |
| AppUpdater.kt | network | 177 | GitHub Releases: check/download/install |
| UserStore.kt | core | 166 | пользователи/статистика |
| BotState.kt | core | 153 | состояние/счётчики/лог (StateFlow) |
| VideoTextRecognizer.kt | network | 118 | ML Kit OCR кадров |
| UserAdapter.kt | ui | 118 | RecyclerView пользователей |
| BotConfig.kt | core | 107 | конфиг + access control |
| TrackRecorder.kt | ui | 85 | запись с микрофона (AAC) |
| SecurePrefs.kt | core | 74 | EncryptedSharedPreferences + миграция |
| UiFeedback.kt | core | 63 | press-эффекты |
| ShazamNative.kt | root | 35 | JNI-обёртка |
| shazam_native/lib.rs | — | 280 | FFT-сигнатура Shazam |
| activity_main.xml | layout | 1580 | god-layout |
| item_queue_card.xml | layout | 216 | карточка очереди |
| item_user_card.xml | layout | 134 | карточка юзера |

**Нет:** папки `assets/`, тестов (0), `docs/`, `ste.yaml`, релизной подписи,
lint/SAST/STE-гейтов. CI — один `build-apk.yml` с `continue-on-error` у cargo-ndk.

## §4. Разбор модулей (ответственности и проблемы)

### BotEngine.kt (2024) — god-class
Кластеры ответственности (все в одном классе):
1. Cookie-jar TikTok (companion: `cookieStore`, `sharedCookieJar`, `cookieHeaderFor`).
2. HTTP-клиент OkHttp (cookieJar, таймауты 20/60с).
3. Троттлинг: `paceTikTok`, `paceTikwm` (**Thread.sleep**), адаптивный кулдаун tikwm
   (`tikwmStrikes`, `tikwmCooldownUntilMs`, backoff 30→300с), `resolveCache`.
4. Резолв ссылок: `resolveTikTokUrl` (vt./vm./t/ → канонический).
5. Ошибки: `ScanException`, `humanizeError`, `humanFromRaw` (string-matching).
6. Telegram API: `tgPost`, `tgTyping`, `tgEditStatus`, `tgDeleteMessage`, `tgSendAudioFile`.
7. Меню/клавиатуры: `buildMenu*`, `buildStatus*`, `buildHelp*`, `buildErrors*`,
   `buildQueueKeyboard`, `buildButtons`, `appendFeedbackRow`, `showMenuScreen`.
8. Сводка очереди: `sendOrUpdateQueueSummary`, `summaryPrefs`, `finishQueueBatch`.
9. Сэмплирование аудио: `readPrefixBytes`, `readSampleWindow` (MP3 frame-sync).
10. Матчинг распознавания: `isLikelyGenericMatch`, `titlesMatch`, `normTitle`,
    `fetchOfficialDurationSec` (iTunes).
11. Сохранение: `saveFileCopyToFolder`, `saveCopyToFolder` (SAF, SHA-256 dedup).
12. Скачивание: `downloadToTempFile`, `downloadBytes`, `downloadPrefixBytes`.
13. Источники TikTok: `parseTikwmData`, `fetchTikwmHost`, `fetchViaTikTokWeb`,
    `extractTikTokVideoPlayUrls` (H264-first), `fetchViaCobalt`, `fetchTikTokAudio` (цепочка).
14. Видео-проба: `probeVideoDetail` (GET без Range), `isVideoUrlPlayable`,
    `isTikTokCdnUrl`, `videoCandidatesFrom`.
15. Распознавание: `recognizeWithShazamNative`, `recognizeWithAudd` (+circuit-breaker).
16. `scanToQueue` (оркестрация: fetch→probe→double-recognition→OCR→enqueue).
17. `refreshStreamUrls`.
18. `fullTrackStage`, `retryFullTrack` (LAN-handoff / FullTrackFinder).
19. `processQueueItem` (большая оркестрация: refresh→download→multi-window
    recognition→fulltrack→send→save→status).
20. `processCallback` (меню/очередь/feedback).
21. `processMessage` (intake: extract ссылок incl. `text_link` entities, dedup,
    access control, ack-сообщение, scan-цикл, удаление ack в finally).

### MainActivity.kt (1298) — god-activity
Вкладки BASIC/QUEUE/ADVANCED; wiring ~40 кнопок; превью-диалог (`openPreviewDialog`,
`downloadPreviewFile`, `hasMp4Header`, streaming-fallback с headers/cookies);
LAN-wiring; обновлятор; запись; users/access UI; фильтры очереди; load/save конфига;
лог; `pullItemFromPc`; `openAudioFileSafely`; `openTelegramForItem`.

### FullTrackFinder.kt (921) [scope]
`SOURCE_ORDER = [zaycev, soundcloud, archive, musify, piped, invidious, cobalt]`;
параллельный `Executors.newFixedThreadPool`; per-source статус (`statusBySource`);
`searchProvider`/`downloadProvider` dispatch; `matches` (artist/title/duration,
remix-фильтр); `downloadWithCobaltFallback`. Изолируется за интерфейс (§17).

### LanSyncClient.kt (469)
`LanPeer` (host/port=17845/token/name/deviceId); `isPrivateLanHost`;
`parsePairingUri` (tiktokmp3://pair, требует private LAN); HTTP API (§5);
`X-Sync-Token`; UDP-discovery 17846 (без токенов, **без аутентификации ответа**);
`pullBlobToFile` (Range-resume + SHA-256); `pushLocalFullTracks` (≤2);
`handoffBotToPc`/`takeBotFromPc` (защита от Telegram 409).

### BotForegroundService.kt (350)
per-user FIFO (`ArrayDeque` + `Mutex` + отдельный воркер на юзера); at-least-once
offset-коммит по минимальному in-flight; `processedIds` (cap 400); long-polling
`getUpdates` timeout 20; foreground `dataSync`; `onTimeout` обработан; notification
observer; **нет BOOT_COMPLETED** (autoStart не после ребута).

### QueueStore.kt (297)
`QueueItem` 38 полей (§5); `QueueStatus` = QUEUED/WORKING/DONE/ERROR (**всего 4**);
SharedPreferences JSON; tombstones 7 дней; cap 200; LWW-merge по `updatedAtMs`
(тай — `deletedAtMs`); сохраняет device-local `fileUri`/`fullTrackPath`; StateFlow.

### Прочие
- **AppUpdater**: checkLatest/downloadApk/installApk; **debug-подпись** → установка
  поверх невозможна (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`).
- **VideoTextRecognizer**: качает видео в temp (≤24 МБ), `MediaMetadataRetriever`
  по локальному файлу (фикс v1.9.1 `setDataSource failed`), ML Kit OCR (latin),
  `Tasks.await` 15с (блокирующий), кадры 1с/середина/3⁄4. **Bundled-модель → APK ~52 МБ.**
- **SecurePrefs**: EncryptedSharedPreferences (`security-crypto:1.1.0-alpha06`),
  миграция legacy-токенов.
- **BotConfig**: секреты (botToken/auddToken/cobaltApiKey) в SecurePrefs; остальное
  в plain prefs; `DEFAULT_AUDD_TOKEN` из BuildConfig (**утечка в публичном APK**);
  `isAllowed` (ALL/WHITELIST/BLACKLIST).
- **ShazamNative/lib.rs**: `decode_mp3_to_mono_16k` → `generate_shazam_sig` → JNI
  `Java_..._generateSignature`.

## §5. Контракты (фактические)
- **QueueItem** (38 полей, camelCase, паритет с Windows): id, jobId, chatId, userId,
  messageId, tiktokUrl, title, artist, album, durationSec, coverUrl, audioUrl,
  videoUrl, status, errorNote, addedAtMs, normUrl, sha256, localPath, updatedAtMs,
  deletedAtMs, originDevice, downloadedAtMs, fileUri, sentMessageId,
  officialDurationSec, fullTrackStatus, fullTrackSource, fullTrackSha256,
  fullTrackPath, fullTrackDurationSec, fullTrackNote, recognized, musicOriginal,
  fullTrackAttempts, videoTextHint, recognitionFeedback.
- **QueueStatus**: QUEUED/WORKING/DONE/ERROR. Богатых per-item состояний нет.
- **LAN API** (порт 17845, `X-Sync-Token`): `GET /api/v1/ping`,
  `POST /queue/sync` (items→items, LWW), `POST /config` (без секретов),
  `GET /blobs`, `POST /blobs` (X-Blob-Sha256/Name), `GET /blobs/{sha}` (Range+SHA-256),
  `POST /command` (action/itemId). Discovery UDP 17846, probe `TIKTOK_MP3_DISCOVER_V1`.
- **BotConfig**: botToken, saveTreeUri, autoStart, queueMode, autoProcess,
  accessMode, accessList, recognizeTracks, findFullTrack, auddToken, replyStatus,
  updateRepo, cobaltApiUrl, cobaltApiKey, invidiousApiUrl.

## §6. Конкурентность (фактическая)
- per-user FIFO + dedicated worker ( хорошо: юзеры не блокируют друг друга).
- at-least-once offset + processedIds (хорошо: без повторных отправок).
- **Thread.sleep** в paceTikTok/paceTikwm/backoff — блокирует IO-потоки.
- `Tasks.await` в OCR (блокирующий, 15с).
- `@Volatile auddCooldownUntilMs`, AtomicLong/AtomicInteger для tikwm-backoff.

## §7. Модель ошибок (фактическая)
- `ScanException(message, human)` + `humanFromRaw` (string-matching по ключевым словам).
- Множество `runCatching{}.getOrNull()` — «тихие» отказы.
- Generic `RuntimeException`; нет типизированного `Result`/`ErrorCatalog`.
- Коды #XXXX = jobId (не тип ошибки).

## §8. Безопасность (находки)
1. `DEFAULT_AUDD_TOKEN` в BuildConfig → извлекаем из публичного APK (код признаёт).
2. `network_security_config`: `base-config cleartextTrafficPermitted="true"`
   **глобально** — cleartext разрешён любому домену, не только LAN.
3. UDP-discovery без аутентификации ответа → подставной ПК; токен уходит на
   непроверенный хост при «Подключить».
4. `security-crypto:1.1.0-alpha06` — alpha-зависимость.
5. `takeBotFromPc` запускает бота на телефоне даже при неудачном `bot_stop` → риск 409.
6. Нет BOOT_COMPLETED → autoStart не работает после ребута.
7. `REQUEST_INSTALL_PACKAGES` + debug-подпись → обновлятор не ставит поверх.
8. Секреты в EncryptedSharedPreferences (хорошо), но alpha.

## §9. CI (фактический)
- Один `build-apk.yml`; `continue-on-error: true` у cargo-ndk (строка 32).
- `gradle assembleDebug` — без релизной подписи.
- Нет lint/tests/SAST/STE-гейтов; нет `docs/`, `ste.yaml`.
- Релиз по версии/тегу; артефакт `app-debug.apk`.

## §10. UX-разрывы (AS-IS vs канон §19)
1. `scanToQueue` делает сеть (fetch+probe+recognize) **до** enqueue → приём не
   мгновенный; ack-сообщение маскирует задержку.
2. Статус = **одно общее** сообщение, правится по ходу и **удаляется в finally**;
   нет per-item сообщений, привязанных к ссылке.
3. **Нет зачистки сообщений юзера** со ссылками.
4. «Печатает…» шлётся только в начале (`tgTyping`), **без heartbeat** → гаснет через ~5с.
5. `QueueStatus` 4 состояния → нет per-item анимации стадий (resolve/fetch/recognize/send).
6. Сводка показывает top-5; нет раскрываемых per-item статусов.

## §11. Размер APK
- v1.9.1 `app-debug.apk` ≈ **52 МБ** (было ~8.7 МБ на v1.4.x). Причина: ML Kit
  `text-recognition` (bundled-модель) + play-services. Регрессия для мобильного скачивания.

## §12. Реестр находок (severity)
| # | Находка | Severity | Раздел фикса |
|---|---|---|---|
| F1 | God-классы BotEngine/MainActivity/layout | High | §15–16 |
| F2 | Wildcard-импорты, BotEngine в корне | Med | §13 |
| F3 | Thread.sleep в троттлинге | Med | §18 |
| F4 | «Тихие» отказы, нет Result/ErrorCatalog | High | §18 |
| F5 | Приём не мгновенный; нет per-item статуса | High | §19 |
| F6 | Нет зачистки сообщений юзера | Med | §19 |
| F7 | Typing без heartbeat | Med | §19 |
| F8 | AUDD-токен в публичном APK | High | §29 |
| F9 | Cleartext глобально | High | §30 |
| F10 | UDP-discovery без аутентификации | High | §30 |
| F11 | continue-on-error у cargo-ndk | Med | §27 |
| F12 | Debug-подпись, обновлятор не ставит поверх | High | §28 |
| F13 | Нет тестов/lint/SAST/STE | High | §27, §37 |
| F14 | APK ~52 МБ (ML Kit bundled) | Med | §31 |
| F15 | security-crypto alpha | Med | §30 |
| F16 | takeBotFromPc при неудачном bot_stop | Med | §30 |
| F17 | Нет BOOT_COMPLETED | Low | §30 |
| F18 | Нет assets/, хардкод цветов | Med | §14 |
| F19 | Нет docs/, ste.yaml | Med | §25–26 |

---

# Часть II. Декомпозиция TO-BE

## §13. Целевые пакеты
Заменить wildcard-импорты явными; `BotEngine`/`ShazamNative` убрать из корня.
```
com.personal.tiktokmp3bot
├─ app/            # Application, DI-граф, навигация
├─ core/
│  ├─ model/       # QueueItem, TrackRecognition, Config, ItemState (чистые)
│  ├─ common/      # Result, ErrorCatalog, Logger, Dispatchers
│  └─ storage/     # SecurePrefs, QueueStore, UserStore (интерфейсы+impl)
├─ telegram/       # api/, incoming/, action/, status/, render/ (§14)
├─ ingest/         # resolver/, sources/, ratelimit/, probe/
├─ recognize/      # ShazamNative, AuddClient, Orchestrator, VideoTextRecognizer
├─ media/          # Downloader, FileSaver, PreviewCache, TrackRecorder
├─ sync/           # LanTransport, LanProtocol, PeerDiscovery, BlobTransfer
├─ fulltrack/      # FullTrackProvider (интерфейс) + impl [scope]
├─ update/         # AppUpdater
└─ ui/             # main/, queue/, preview/, settings/, theme/
```

## §14. Микро-дерево и ассеты
**Правило:** один файл = одна часть (30–80 строк), один публичный вход, один .md, один тест.

```
telegram/
├─ incoming/ LinkExtractor.kt · LinkNormalizer.kt · MessageIntake.kt
│            LinkGroupTracker.kt · MessageCleanup.kt
├─ action/   ChatActionSender.kt · TypingHeartbeat.kt
├─ status/   StatusAnimator.kt · ItemStatusMessage.kt · QueueSummaryMessage.kt · EditThrottle.kt
├─ render/   StateRenderer.kt · CaptionBuilder.kt
└─ api/      TelegramApi.kt · TelegramError.kt
queue/
├─ QueueItem.kt · ItemState.kt · StateMachine.kt · QueueStore.kt
├─ DedupIndex.kt · LinkGroup.kt · ProcessingWorker.kt · QueueEvents.kt
ingest/
├─ resolver/ TikTokResolver.kt · CookieJar.kt
├─ ratelimit/ RateLimiter.kt · TikwmBackoff.kt
├─ sources/ AudioSource.kt(iface) · TikwmSource.kt · TikTokWebSource.kt · CobaltSource.kt
└─ probe/   VideoUrlProbe.kt · VideoCandidates.kt
recognize/ ShazamNative.kt · AuddClient.kt · RecognitionOrchestrator.kt
           TitleMatcher.kt · GenericFilter.kt · DurationLookup.kt · AudioSampler.kt · VideoTextRecognizer.kt
media/     Downloader.kt · FileSaver.kt · PreviewCache.kt · TrackRecorder.kt
sync/      LanTransport.kt · LanProtocol.kt · PeerDiscovery.kt · BlobTransfer.kt · PeerAuth.kt
```

**Ассеты (отдельная папка):**
```
app/src/main/
├─ assets/
│  ├─ anim/      # Lottie/JSON: spinner, equalizer, status-анимации
│  ├─ fonts/     # шрифты
│  ├─ sounds/    # звуки уведомлений (опционально)
│  └─ ste/       # эталонные docs-примеры (dogfood)
├─ res/
│  ├─ drawable/ · layout/ (≤ ~300 строк) · values/ (colors/dimens/strings RU/UK/EN) · values-night/
└─ java/.../     # микро-модули
```
Дизайн-токены — в `res/values`; анимации — в `assets/anim`; в Telegram — эмуляция
правками сообщения (§19).

## §15. Маппинг BotEngine → микро-файлы
| Сейчас (BotEngine) | Куда |
|---|---|
| cookieStore/sharedCookieJar/cookieHeaderFor | ingest/resolver/CookieJar.kt |
| paceTikTok/paceTikwm/backoff/isTikTokBlockMsg/isRateLimitMsg | ingest/ratelimit/RateLimiter.kt + TikwmBackoff.kt |
| resolveTikTokUrl | ingest/resolver/TikTokResolver.kt |
| humanizeError/humanFromRaw/ScanException | core/common/ErrorCatalog.kt + Result.kt |
| tgPost/tgTyping/tgEditStatus/tgDeleteMessage/tgSendAudioFile | telegram/api/TelegramApi.kt + action/ChatActionSender.kt |
| buildMenu*/buildStatus*/buildHelp*/buildErrors*/buildQueueKeyboard/buildButtons/appendFeedbackRow/showMenuScreen | telegram/render/ (MenuBuilder, KeyboardBuilder, CaptionBuilder) |
| sendOrUpdateQueueSummary/summaryPrefs/finishQueueBatch | telegram/status/QueueSummaryMessage.kt |
| readPrefixBytes/readSampleWindow | recognize/AudioSampler.kt |
| isLikelyGenericMatch/titlesMatch/normTitle | recognize/GenericFilter.kt + TitleMatcher.kt |
| fetchOfficialDurationSec | recognize/DurationLookup.kt |
| saveFileCopyToFolder/saveCopyToFolder/safeFileName | media/FileSaver.kt |
| downloadToTempFile/downloadBytes/downloadPrefixBytes | media/Downloader.kt |
| parseTikwmData/fetchTikwmHost | ingest/sources/TikwmSource.kt |
| fetchViaTikTokWeb/extractTikTokVideoPlayUrls | ingest/sources/TikTokWebSource.kt |
| fetchViaCobalt | ingest/sources/CobaltSource.kt |
| fetchTikTokAudio | ingest/SourceChain.kt (оркестратор) |
| probeVideoDetail/isVideoUrlPlayable/isTikTokCdnUrl/videoCandidatesFrom | ingest/probe/VideoUrlProbe.kt + VideoCandidates.kt |
| recognizeWithShazamNative/recognizeWithAudd | recognize/ShazamNative.kt + AuddClient.kt |
| scanToQueue | queue/ScanOrchestrator.kt (тонкий) |
| refreshStreamUrls | ingest/StreamRefresher.kt |
| fullTrackStage/retryFullTrack | fulltrack/FullTrackStage.kt (за интерфейс) [scope] |
| processQueueItem | queue/ProcessingWorker.kt (тонкий оркестратор) |
| processCallback | telegram/incoming/CallbackRouter.kt |
| processMessage | telegram/incoming/MessageIntake.kt |

Каждый перенос — отдельный PR с тестом и .md; поведение не меняется.

## §16. Маппинг MainActivity → микро-файлы
- `openPreviewDialog`/`downloadPreviewFile`/`hasMp4Header` → ui/preview/PreviewController.kt + media/PreviewCache.kt + PreviewViewModel.
- LAN-wiring → ui/settings/LanController.kt.
- Обновлятор-wiring → ui/settings/UpdateController.kt.
- Запись-wiring → ui/settings/RecordController.kt.
- users/access UI → ui/settings/UsersController.kt.
- фильтры очереди → ui/queue/QueueViewModel.kt + QueueAdapter.
- load/save конфига → ui/settings/ConfigBinder.kt.
- `MainActivity` → только навигация/вкладки/binding.
- `activity_main.xml` (1580) → вкладки-фрагменты + `<include>` + компоненты в ui/theme (≤ ~300 строк каждый).

## §17. Изоляция FullTrackFinder [scope]
- Ввести интерфейс `FullTrackProvider { suspend fun find(artist,title,officialSec): FullResult }`.
- `FullTrackFinder` — одна реализация за интерфейсом; `FullTrackStage` зависит от
  интерфейса, не от object.
- **Не расширять источники/эффективность** в рамках канона. Документировать контракт
  и per-source статусы; изоляция позволяет заменить/отключить модуль без правок ядра.

## §18. Контракты и DI
- **Богатый ItemState** (§19) добавить в контракт очереди (отдельно от QueueStatus,
  чтобы не ломать LAN-паритет); версионировать.
- **Result/ErrorCatalog**: типизированные ошибки с кодами и причинами; убрать
  «тихие» `getOrNull()` на критических путях.
- **DI**: лёгкий Hilt/ServiceLocator; источники/хранилища за интерфейсами;
  `Context` не таскать вручную.
- **Thread.sleep → корутинный таймер** в RateLimiter; OCR — на отдельном диспетчере.
- Контракты QueueItem/Config/LAN — версионированы, default-поля, обратная совместимость.

---

# Часть III. Очередь и UX (канон)

## §19. Архитектура очереди и канон UX

### 19.1 Целевая архитектура
1. **MessageIntake** принимает сообщение: `LinkExtractor` (regex + `text_link`
   entities) → `LinkNormalizer` → `DedupIndex`. **Enqueue без сети** (мгновенно).
2. Новая ссылка → `QueueItem`(QUEUED) в `QueueStore`; `LinkGroupTracker` запоминает
   `message_id → [itemIds]` и счётчик принятых.
3. **MessageCleanup** удаляет сообщение юзера, когда все его ссылки приняты.
4. **ProcessingWorker** (per-user FIFO) гоняет пункт по состояниям (19.3);
   тяжёлая сеть/распознавание — здесь, не в intake.
5. **QueueEvents** (StateFlow) → `ItemStatusMessage`/`QueueSummaryMessage` правят
   сообщения; `TypingHeartbeat` шлёт «печатает…».
6. Персист + `processedIds` переживают рестарт; tombstones — без воскрешения.

**Инварианты:** приём мгновенный; один юзер = один FIFO; at-least-once + дедуп =
без повторных отправок; UI не блокируется.

### 19.2 UX-сценарий «тонна ссылок»
1. Юзер кидает сообщение с N ссылками.
2. **Мгновенно** (≤ ~1с): бот принял, добавил в очередь, показал статусы. Обработка
   не блокирует ответ.
3. По каждой ссылке — статус **прямо в нужном пункте с нужной ссылкой**
   (per-item сообщение с цитатой ссылки).
4. Пока пункт обрабатывается — **анимация** в сообщении + **«печатает…»** в статусе
   аккаунта (heartbeat) + смена статуса пункта.
5. Когда **все** ссылки сообщения приняты — бот **удаляет сообщение юзера**
   (зачистка). Если часть не принята — сообщение остаётся + отчёт о непринятых.
6. Готово — аудио + подпись; ошибка — ❌ #код + причина + кнопка «Повторить».

### 19.3 Машина состояний (богатая, целевая)
| Состояние | Emoji | Смысл |
|---|---|---|
| QUEUED | ⏳ | принята |
| RESOLVING | 🔗 | раскрытие ссылки |
| FETCHING | ⬇️ | скачивание аудио |
| RECOGNIZING | 🔍 | распознавание |
| FULLTRACK | 💿 | поиск полной версии [scope] |
| SENDING | 📤 | отправка |
| DONE | ✅ | готово |
| FAILED | ❌ | ошибка + причина |
| NOT_FOUND | 🚫 | не найдено |
| DUPLICATE | ♻️ | уже в очереди |
| CANCELED | ⛔ | отменена |

Переходы — в `StateMachine.kt` (чистая логика, JVM-тесты). Анимация: `StatusAnimator`
крутит кадры (⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏), **≤ 1 правки/с**. «Печатает…»: `TypingHeartbeat`
шлёт `sendChatAction("typing")` каждые ~4с; при отправке — `upload_audio`.

### 19.4 Lifecycle сообщений и зачистка
- Intake группирует ссылки по `message_id`; «принята» = добавлена ИЛИ уже была (dedup);
  невалидные — не приняты.
- Все приняты → `deleteMessage(M)`; иначе M остаётся + отчёт.
- Удалять только сообщение юзера; свои статус-сообщения не удалять.
- Нет прав на удаление — деградация: оставить, не падать.
- Per-item статус-сообщение живёт до DONE/FAILED; финал — аудио + ✅ или ❌+повтор.

### 19.5 Троттлинг (Telegram rate limits)
- `editMessageText` ≤ ~1/с на чат; `EditThrottle` coalesces (последнее состояние).
- `StatusAnimator` кадр ≤ 1/с; при 429 — backoff по `retry_after`.
- `sendChatAction` heartbeat ~4с.
- Большая пачка → сводное сообщение со списком пунктов; per-item — по мере обработки.
- Все вызовы Bot API через `TelegramApi` с единым backoff.

### 19.6 Ошибки / offline / восстановление
- Типизированные ошибки (#код) + причина; без «тихих» отказов.
- Offline: очередь персистена; воркер продолжает; `processedIds` — без повторов.
- Повтор: FAILED/NOT_FOUND → QUEUED. Отмена: CANCELED + tombstone.
- Превью: честный фолбэк «видео недоступно → звук», не блокировать очередь.

### 19.7 UX-анализ нюансов
Мгновенность (ack до обработки); видимость статуса у ссылки; гигиена чата (зачистка);
«живость» (typing+анимация); дедуп-фидбэк; пачки (сводка, не спам); доступность
(emoji+текст, TalkBack); отмена/повтор; прогресс долгих операций; локализация
RU/UK/EN; не блокировать UI.

### 19.8 UI-гайдлайны и дизайн-система
- Доступность: контраст ≥ WCAG AA (4.5:1), touch ≥ 48dp, contentDescription,
  font-scale, не только цвет.
- «Grandma-friendly»: крупные кнопки, ясные подписи, минимум шагов, подтверждения
  destructive, понятные пустые состояния.
- Тёмная тема: токены в `res/values`/`values-night`, без хардкода.
- Обратная связь: прогресс, skeleton обложек, явные статусы.
- Навигация: предсказуемые вкладки, сохранение состояния, deep-link из Telegram.
- Локализация: RU/UK/EN в resources, plurals.
- Состояния: каждый экран — loading/empty/error.

### 19.9 Разрывы AS-IS → TO-BE (что чинить)
| AS-IS (§10) | TO-BE |
|---|---|
| scanToQueue сеть до enqueue | intake без сети; сеть в ProcessingWorker |
| одно общее статус-сообщение, удаляется | per-item статус у ссылки, живёт до финала |
| нет зачистки юзер-сообщений | MessageCleanup по LinkGroup |
| typing без heartbeat | TypingHeartbeat ~4с |
| QueueStatus 4 | богатый ItemState + анимация |
| top-5 сводка | сводка + раскрываемые per-item |

---

# Часть IV. Документация и ASD-STE100 (канон)

## §20. Дух задумки (не плашка)
Идея разработки — **мелкие, понятные, заменяемые части**. Один файл — одна
ответственность; ошибка — патч одного файла ±15–20 строк. Документация подчинена
той же идее:
- **Один модуль — один документ.** Документ описывает одну часть и живёт рядом.
- **Одна мысль — одно предложение.** Коротко и однозначно.
- **Один термин — одно значение.** Слово не меняет смысл между документами.
- **Документ — живой артефакт.** Патчится вместе с кодом маленьким диффом.
- **Ясность — это безопасность.** Непонятная инструкция порождает ошибку.

ASD-STE100 даёт форму: контролируемый язык, где нельзя написать двусмысленно.
Берём дисциплину, не бюрократию: писать так, чтобы человек/агент понял с первого
раза и сделал правильно. Документация — не украшение, а часть цикла разработки.

## §21. Стандарт и оговорка о языке
ASD-STE100 (Simplified Technical English) — международная спецификация
контролируемого технического английского. Актуальная редакция — **Issue 9 (2025)**:
53 правила в 9 разделах, словарь ~851 одобренного слова (одно значение, одна часть
речи) + технические имена + проектный словарь.

**Оговорка.** STE формально про **английский**. Рабочий язык проекта — **русский**.
Поэтому применяем **принципы** STE к русскому (§22), а формальное соответствие
проверяем на **английской** версии (§25). Технические имена не переводятся.

## §22. Правила письма (адаптация для русского)
- **Слова:** одобренные/согласованные термины (§23); один термин — одно значение;
  технические имена не переводить; без идиом/сленга; ≤ 3 существительных подряд.
- **Предложения:** ≤ 20 слов (инструкции), ≤ 25 (описания); одна инструкция — одно
  предложение; активный залог; ясный субъект; без нагромождения придаточных.
- **Структура:** абзац ≤ 6 предложений; перечисления — списком, поля — таблицей;
  ясные заголовки; предупреждения по структуре (сигнал+риск+действие); шаги —
  нумерованный список, один шаг = одно действие.
- **Тон:** нейтральный, точный; настоящее время для описаний, активное для
  инструкций; явные единицы (мс, байты, коды).

## §23. Глоссарий проекта
Фиксировать в `docs/ste/glossary.md`. Стартовый набор:
| RU | EN (STE) | Значение |
|---|---|---|
| бот | bot | программа, принимает ссылки и шлёт треки |
| очередь | queue | список пунктов на обработку |
| пункт | item | одна ссылка в очереди |
| ссылка | link | адрес ролика TikTok |
| статус | status | текущее состояние пункта |
| распознавание | recognition | определение трека по аудио |
| превью | preview | просмотр ролика до скачивания |
| зачистка | cleanup | удаление сообщения юзера после приёма |
| троттлинг | throttling | ограничение частоты запросов |
| TikTok/Shazam/AudD/MP3/CDN/LAN/JNI | (имена) | не переводятся |
Новый термин — сначала в глоссарий, потом в прозу.

## §24. Шаблон модульного .md и примеры
Секции фиксированы; проза по §22:
1. Назначение (1–2 предложения). 2. Ответственности (список). 3. Публичный API.
4. Контракты данных. 5. Ошибки (коды/причины/ретраи). 6. Конкурентность.
7. Безопасность. 8. Зависимости. 9. Тесты. 10. Примеры.

Пример (русский):
```markdown
# MessageCleanup
## Назначение
Модуль удаляет сообщение юзера. Он делает это, когда все ссылки сообщения приняты.
## Ответственности
- Проверить, все ли ссылки сообщения приняты.
- Удалить сообщение юзера, когда все ссылки приняты.
## Публичный API
- `cleanupIfDone(messageId)`: удаляет сообщение, если все ссылки приняты.
## Ошибки
- Нет прав на удаление: модуль оставляет сообщение и не падает.
## Тесты
- Все ссылки приняты → сообщение удалено.
- Часть не принята → сообщение осталось.
```
**Плохо → хорошо:**
- Плохо: «Сообщение, содержащее ссылки, которые были приняты в обработку, подлежит
  удалению ботом в случае, если все они успешно добавлены.»
  Хорошо: «Бот удаляет сообщение юзера. Он делает это, когда все ссылки приняты.»
- Плохо: «Осуществляется троттлинг правок во избежание флуда.»
  Хорошо: «Модуль ограничивает частоту правок. Он шлёт не более одной правки в
  секунду. Это защищает от ошибки 429.»
EN-пример для формального гейта — Приложение A.

## §25. ASD-STE100 в CI
Два уровня:
- **RU-текст — контролируемый язык.** Линтер прозы: длина предложения (≤20/≤25),
  пассив в инструкциях, согласованность с глоссарием, абзац ≤6, noun-кластеры >3.
  Эвристики → warning/error по политике.
- **EN-версия — формальный гейт.** Открытый валидатор `probelabs/ste` (Go/Node,
  markdown-aware, **SARIF** → GitHub code scanning): approved-words, sentence-length,
  passive-voice, noun-cluster и др. Конфиг `ste.yaml`. `error` блокирует PR;
  `warning` — в code scanning. Альтернатива: Acrolinx (коммерческий).

```yaml
# ste.yaml (для английской версии docs)
technical_names: [TikTok, Shazam, AudD, Kotlin, Rust, JNI, LAN, MP3, CDN, Telegram, Gradle, GitHub]
limits: { procedural_sentence_words: 20, descriptive_sentence_words: 25 }
severity: { approved-words: error, sentence-length: warning }
```
```yaml
ste-docs-gate:
  runs-on: ubuntu-latest
  steps:
    - uses: actions/checkout@v4
    - uses: actions/setup-node@v4
      with: { node-version: 20 }
    - run: npm install -g github:probelabs/ste
    - run: ste check --config ste.yaml --format sarif --output ste.sarif "docs/en/**/*.md"
    - uses: github/codeql-action/upload-sarif@v3
      with: { sarif_file: ste.sarif }
    - run: ste check --config ste.yaml --fail-on error "docs/en/**/*.md"
```
**Оговорка о словаре.** Официальный словарь ASD-STE100 лицензирован (ASD).
`probelabs/ste` поставляет **неофициальную выгрузку** Issue 9 (THIRD_PARTY_NOTICES).
Для внутреннего гейта годится; для формального compliance — официальный словарь
или коммерческий инструмент. Статус словаря — в `docs/ste/README.md`. Проектный
словарь (`docs/ste/project-dictionary.json`) — для терминов проекта.

## §26. docs-as-code
1. Модуль выделяется → в том же PR его .md (русский, §22/§24).
2. Новый термин → сначала в глоссарий.
3. CI: RU-линтер + EN STE-гейт (при наличии en-версии).
4. Ревью: .md соответствует коду; расхождение = блокирующее замечание.
5. Патч ошибки → патч .md маленьким диффом.
6. Dogfood: STE-правила и к самим инструкциям/альманаху.
**Структура docs/:** architecture/ (AS-IS/TO-BE/contracts), adr/, review/, modules/
(по .md на модуль), ux/, devsecops/, ste/.

---

# Часть V. DevSecOps (канон)

## §27. CI-пайплайн (целевой)
1. Lint/format: ktlint + detekt (Kotlin), `cargo fmt --check` + clippy (Rust), Android Lint.
2. Tests: JVM unit (domain/ingest/recognize/sync/queue), instrumented (по расписанию),
   screenshot; покрытие Kover/JaCoCo с порогом.
3. SAST/секреты: Semgrep/CodeQL, gitleaks, MobSF (по расписанию).
4. Зависимости: OWASP dependency-check / versions plugin; Renovate/Dependabot;
   пиннинг alpha.
5. STE-гейт (§25).
6. Build: cargo-ndk **без continue-on-error** + Gradle; **release-APK подписан**.
7. Release: по тегу/версии, артефакты + changelog; воспроизводимость.

## §28. Релизная подпись (критично для обновлятора)
- Release-keystore → GitHub Secrets (base64 + пароли + alias).
- Gradle `signingConfigs.release` из env; `assembleRelease` подписанным.
- Подписанный APK → обновления ставятся поверх (решает F12).
- Keystore не в репо; ротация документирована.

## §29. Секреты
- AUDD/COBALT/Telegram — только Secrets → BuildConfig/env; не в коде/артефактах.
- **Убрать дефолтный AUDD-токен из публичного APK** (F8): сделать user-entered или
  приватный канал распространения; gitleaks-гейт на PR.

## §30. Сеть и хранение
- `network_security_config`: cleartext **только для LAN** (F9); base-config
  cleartext=false; LAN — отдельное правило.
- LAN-pairing: **аутентификация discovery-ответа** (F10); токен не уходит на
  непроверенный хост; подтверждение пира.
- `takeBotFromPc`: не запускать бота при неудачном `bot_stop` (F16).
- BOOT_COMPLETED-receiver для autoStart (F17).
- EncryptedSharedPreferences: уйти от alpha или зафиксировать версию (F15).

## §31. Размер APK
- ML Kit OCR: перейти на **unbundled** (Play Services dynamic delivery) или оценить
  необходимость OCR; App Bundle для доставки по ABI/плотности (F14).
- Цель: вернуть размер к разумному (единицы–десятки МБ вместо 52).

## §32. Процессы
- Branch protection на main: обязательные checks (lint/tests/STE/SAST), review.
- PR-шаблон: тесты, .md, безопасность, UI-скриншоты.
- Conventional commits; авто-changelog; semver; CODEOWNERS; security-policy.

---

# Часть VI. Исполнение

## §33. Дорожная карта (маленькие PR, каждый зелёный)
1. PR-1: каркас docs/ + baseline-метрики + AS-IS/TO-BE + ADR-0001 (альманах).
2. PR-2: CI-каркас — lint/tests/STE/gitleaks; branch protection; убрать continue-on-error.
3. PR-3: релизная подпись (keystore в Secrets, signingConfig, assembleRelease).
4. PR-4: core/model + core/common (Result, ErrorCatalog, Logger) + тесты.
5. PR-5..N: по модулю из §15–16 (telegram→ingest→recognize→media→sync→ui),
   каждый с тестом + .md.
6. PR-N+1: очередь/UX канон (§19): мгновенный intake, per-item статус, heartbeat,
   зачистка, богатый ItemState.
7. PR-N+2: разбить activity_main.xml; ui/theme токены; assets/; screenshot-тесты.
8. PR-N+3: безопасность сети (cleartext LAN, pairing-auth), secrets, BOOT_COMPLETED.
9. PR-N+4: размер APK (ML Kit unbundled/App Bundle).
10. PR-N+5: SAST/dependency-сканы, покрытие-порог, финальный гейт.

## §34. Верификация и откат
- Каждый PR: CI зелёный (lint/tests/STE/SAST/build); поведение-сохраняющие тесты;
  новые тесты на вынесенную логику; UI-PR — screenshot + smoke на устройстве; .md обновлён.
- Откат: PR атомарен и обратим (revert); контракты версионированы → LAN-совместимость;
  фича-флаги для рискованных изменений.

## §35. Метрики успеха (до/после)
- Макс LOC/файл: 2024 → ≤ ~400 (кирпичи ≤ ~80); layout 1580 → ≤ ~300.
- Патч ошибки: один файл ±15–20 строк.
- Покрытие критических путей: 0 → ≥ 60–70%.
- «Тихие» отказы: список → 0 (Result/ErrorCatalog).
- CI: lint/tests/SAST/STE/подпись — обязательные.
- UX: приём мгновенный; per-item статус у ссылки; heartbeat; зачистка; контраст AA;
  touch ≥ 48dp; все экраны loading/empty/error; нет 429-флуда.
- Docs: 100% модулей с .md; STE 0 error.
- Обновлятор: ставит поверх (подписанный release).
- APK: 52 МБ → разумный размер.

## §36. Риски и mitigation
- Регрессии при разбиении → поведение-сохраняющие тесты + маленькие PR + фича-флаги.
- Лицензия STE-словаря → задокументировать; официальный для compliance.
- alpha security-crypto → пиннинг/миграция, тесты хранения.
- Подпись/обновление → тест установки поверх на реальном устройстве.
- 429-флуд статусов → троттлинг/coalesce (§19.5).
- LAN-паритет при богатом ItemState → версионировать, default-поля.

## §37. Тестовая стратегия
- Unit (JVM): domain/ingest (парсинг/резолв/проба)/recognize (матчинг)/sync (протокол)/
  queue (merge/LWW/StateMachine). MockWebServer.
- Instrumented: SAF, EncryptedSharedPreferences, foreground service.
- UI: Espresso/Compose-test сценарии; screenshot (Paparazzi/Roborazzi).
- Rust: `cargo test` (сигнатура/FFT).
- Покрытие: Kover/JaCoCo, порог в CI.

## §38. Front/back разделение
- Back-end приложения = ingestion/recognize/sync/storage (domain+data, JVM-тесты).
- Front-end = ui (Activity/Fragment/Adapter/ViewModel, screenshot/UI-тесты).
- Контракт — модели + Result; UI не лезет в сеть напрямую.

## §39. Наблюдаемость
- Единый логгер (jobId, уровни), UI-журнал, коды ошибок.
- Метрики: время распознавания/скачивания, доля ошибок по источникам, offline-события.
- Crash-reporting (опционально, с согласием) для релизного канала.

---

# Приложения

## A. Шаблон модульного .md (английский, для формального STE-гейта)
```markdown
# VideoUrlProbe
## Purpose
This module checks if a video URL can play. It reads the first bytes of the response.
## Responsibilities
- Probe a video URL with a plain GET request.
- Report the reason when a URL fails.
## Public API
- `probeVideoDetail(url): Pair<Boolean, String>` — returns playability and a reason.
## Error handling
- HTTP 403: the CDN blocks the request (geo or signature).
- Timeout: the network blocks the host.
- `ftyp=false`: the response is not an MP4 video.
## Tests
- Unit tests cover 200/403/timeout and non-MP4 responses.
```

## B. Памятка STE
Короткие предложения (≤20/≤25); активный залог; одна инструкция на предложение;
одобренные слова; технические имена в глоссарии; без идиом; ≤3 существительных
подряд; абзац ≤6 предложений.

## C. Реестр находок
См. §12 (F1–F19) с severity и разделами фикса.

## D. Ссылки
- ASD-STE100: asd-ste100.org (Issue 9, 2025); asd-europe.org.
- Валидатор: github.com/probelabs/ste (Go/Node, SARIF, ste.yaml).
- Инструменты STE: asd-ste100.org/STEsoftware.html; Acrolinx.

## E. Происхождение
Реролл мастер-документа на основе полного тирдауна v1.9.1. Заменяет предыдущие
план/дизайн/инструкцию единым каноном, привязанным к фактическому коду.

---

# Часть VII. Переиспользование (§40)

## §40. Что переиспользовать (код и архитектура)

Рескан после PR #15–17 выявил дублирование. Канон: общая логика — в core/common и
media/интерфейсы; не копировать.

### 40.1 Дублирующиеся кластеры → цели
| Кластер | Копии | Куда свести |
|---|---|---|
| OkHttp-клиенты | 6 (BotEngine, FullTrackFinder, VideoTextRecognizer, LanSyncClient, TelegramApi, MainActivity) | core/common/Http (фабрика, cookieJar TikTok) |
| SHA-256 | 3 (BotEngine, FullTrackFinder, LanSyncClient) | core/common/Hash (готово) |
| download-to-file | 6 (BotEngine, AppUpdater, FullTrackFinder, VideoTextRecognizer, LanSyncClient, MainActivity) | media/Downloader (лимит+прогресс+headers) |
| UA-строки | 13 в 4 файлах | core/common/Http.UA_* (готово) |
| host-checks tiktok/byteoversea | 2 (BotEngine, MainActivity) | core/common/Hosts |
| norm/encode/unescape | BotEngine.normTitle, FullTrackFinder.norm/encode/unescapeHtml | RecognitionMatching + core/common/Text (готово) |
| fmtDur | BotEngine | core/common/Format (готово) |
| fmtUptime | BotEngine vs MainActivity — РАЗНЫЕ форматы | НЕ унифицировать вслепую; свести осознанно |
| safeFileName/SAF-save | BotEngine + MainActivity | media/FileSaver |

### 40.2 Уже извлечённое — переиспользовать шире
- recognize/RecognitionMatching — матчинг для ingest/fulltrack.
- core/common/ErrorCatalog — единые причины ошибок.
- telegram/api/TelegramApi — транспорт для бота/статусов/сводки.
- core/common/Hash/Text/Format/Http — общие helper'ы.

### 40.3 Архитектурное переиспользование
- Интерфейсы: AudioSource (ingest), FullTrackProvider (fulltrack), storage — замена без правок ядра.
- core/common (Result/ErrorCatalog/Logger/Http/Hash/Format/Text) — общий фундамент.
- media/Downloader + FileSaver — для ingest/fulltrack/preview/updater/sync.

### 40.4 Кросс-платформенное (Android ↔ Windows)
- Контракты QueueItem/Config/LAN API — единый источник правды (docs/architecture/contracts);
  обе платформы валидируют из одной схемы (camelCase, default-поля).
- Rust-ядро: shazam_native (FFT) уже общее; можно вынести нормализацию/матчинг в Rust
  для переиспользования Android (JNI) и Windows (native).
- LAN-протокол — один spec на обе платформы.

### 40.5 Принцип
Переиспользование через общий core/common + интерфейсы; дублирование устраняется
постепенно (поведение 1:1); расхождения (fmtUptime) сводятся осознанно.

## Статус исполнения (v1.9.8, versionCode 25)

Закрыто в `v1.9.8`:
- **F1 (декомпозиция `MainActivity.kt`)**: сокращён `1319 → 1065` строк. Диалог предпросмотра вынесен в `ui/preview/PreviewDialog.kt`, кеш предпросмотра и проверка mp4-заголовка — в `ui/preview/PreviewCache.kt` (JVM-тест `PreviewCacheTest`).
- **CI (альманах §27)**: Actions обновлены до версий с Node 24 — `checkout@v7`, `setup-java@v6`, `setup-python@v7`, `upload-artifact@v7`, `gradle/actions/setup-gradle@v6`, `softprops/action-gh-release@v3`, `gitleaks-action@v3`.

Закрыто поверх базового `v1.9.1` (`eecd679`):
- **F1 (декомпозиция `BotEngine.kt`)**: сокращён `1473 → 1357` строк (после `+5` строк `allow_sending_without_reply`). Вынесены чистые модули: `ingest/limiter/RateLimiter.kt`, `ingest/resolver/ShortUrlResolver.kt`, `ingest/sources/CobaltSource.kt`, `telegram/render/ButtonsBuilder.kt`, `telegram/render/StatusTextBuilder.kt`.
- **F2 (wildcard-импорты) — ЗАКРЫТО**: `0` wildcard-импортов во всём `app/src/main/java`.
- **F9 (cleartext)**: строгий HTTPS добавлен для всех внешних доменов (`tiktok.com`, `tiktokcdn.com`, `byteoversea.com`, `ibyteimg.com`, `muscdn.com`, `ttwstatic.com`, `itunes.apple.com` и ранее добавленных API) в `network_security_config.xml`.
- **F10 (UDP-discovery)**: `lanDiscoverBtn` подставляет существующий токен только при совпадении `deviceId`.
- **F11 (CI `cargo-ndk`)**: `continue-on-error` снят; зелёная сборка `#68` (`0dc5e2a`).
- **F16 (`takeBotFromPc`)**: телефон не стартует polling без подтверждения `bot_stop` (защита от `409 Conflict`).
- **F17 (`BootReceiver`)**: добавлен `RECEIVE_BOOT_COMPLETED` и `service/BootReceiver.kt`.
- **Боевые фиксы (`v1.9.2`–`v1.9.3`)**:
  - `VideoTextRecognizer.kt`: подключены `TikTokCookieJar.shared` и `Referer: https://www.tiktok.com/` — OCR работает без `HTTP 403` (подтверждено в логах `v1.9.2`).
  - `BotEngine.kt`: добавлен `allow_sending_without_reply = true` во все 6 вызовов с `reply_to_message_id` (фикс `Bad Request: message to be replied not found`).
  - `CobaltSource.kt`: парсинг `error.code` / фрагмента тела на `HTTP 4xx/5xx` вместо голого `HTTP 400`.
- **Тесты**: `16` JVM-тест-файлов (`+6`: `RateLimiterTest`, `ButtonsBuilderTest`, `CobaltSourceTest`, `StatusTextBuilderTest`, `ShortUrlResolverTest`, `AppUpdaterVersionTest`).
- **Документация (ASD-STE100)**: `8` модулей в `docs/en/modules/` (`0` предупреждений по `ste_lint.py` в `#68`).

Закрыто в `v1.9.7`:
- **F5/F7 (богатое состояние)**: `queue/ItemState.kt` (11 стадий, §19.3) и `queue/StateMachine.kt` (переходы, повтор). Пункт хранит `itemState` отдельно от `QueueStatus` — LAN-паритет сохранён (§18).
- **F5/F7 (раскрываемая сводка, §19.9)**: строки сводки показывают эмодзи стадии; кнопка «📋 Подробнее» (`q:more`) раскрывает список до 20 пунктов с подписью стадии, «◀️ Свернуть» возвращает сводку.
- **Приложение**: вкладка «Очередь» показывает стадию пункта (`QueueAdapter`).

Закрыто в `v1.9.6`:
- **F5/F7 (per-item статусы)**: каждый пункт получает своё статус-сообщение у ссылки (`ItemStatusReporter`); кадр анимации раз в секунду (`StatusAnimator`), правки не чаще раза в секунду (`EditThrottle`). Успех — сообщение удаляется; ошибка — остаётся с причиной и кнопкой «🔁 Повторить» (`r:<itemId>`). Если работает per-item статус, общее ack-сообщение в `processMessage` не создаётся. Правки per-item сообщения идут через `EditThrottle`.
- **F7 (heartbeat)**: `TypingHeartbeat` ждёт через `CountDownLatch`, без опроса `Thread.sleep(200)`.
- **F1 (часть)**: вынесены `telegram/action/EditThrottle.kt`, `StatusAnimator.kt`, `ItemStatusReporter.kt` с JVM-тестами и .md.

Закрыто в `v1.9.5`:
- **F5 (intake)**: ссылки принимаются в очередь без сети (`enqueuePending`, `QueueItem.needsScan`); превью, проверка видео, распознавание и OCR идут в `processQueueItem` (`hydrateItem`). Сообщение юзера удаляется сразу после приёма.
- **Сводка очереди**: пункт без превью показывается как `🔗 ссылка …`; статусы используют `itemLabel`.

Закрыто в `v1.9.4` (PR #27):
- **Локализованная метка оригинала**: `RecognitionMatching.isOriginalSoundTitle` (29 фраз, целые слова).
- **Выбор Shazam/AudD**: вынесен в `recognize/RecognitionSelector.kt` с JVM-тестами; generic-теги не принимаются; при сканировании принимается AudD без Shazam.
- **F3**: `Thread.sleep` убран из `BotEngine`; пауза retry идёт через `TikTokRateLimiter.backoff`.
- **F12**: `signingConfigs.release` из env; CI собирает `assembleRelease` (проверка R8) и публикует подписанный APK при наличии секрета `RELEASE_KEYSTORE_BASE64`.
- **F15**: `security-crypto` обновлён до стабильной `1.1.0`.
- **F1 (часть)**: `sendAudioFile` вынесен в `telegram/api/TelegramApi.kt`.

Открытый бэклог:
- `F1`: дальнейшая декомпозиция `BotEngine.kt` (~1500) и `MainActivity.kt` (1065), layout 1580.
- `F8`: `DEFAULT_AUDD_TOKEN` всё ещё попадает в BuildConfig. Решение владельца: токен пока остаётся, его можно сменить в интерфейсе; когда ключ отзовут — убрать из сборки и пересобрать. Инструкция для юзеров — позже, приложение личное.
- `F14`: bundled ML Kit ~52 МБ (нужна проверка OCR на устройстве перед переходом на unbundled).
- CI: обновление устаревших GitHub Actions (Node.js 20) — сделано в v1.9.8.
