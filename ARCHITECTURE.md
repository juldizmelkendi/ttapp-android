# Architecture review — TikTok MP3 Bot (Android)

## Проблемы текущего кода
- `BotEngine` (~2000 строк): HTTP, Telegram, TikTok-источники, распознавание, очередь и UI-тексты в одном классе.
- `MainActivity` (~1300 строк): UI, конфиг, очередь, LAN Sync, превью.
- `FullTrackFinder` (~900 строк): все источники в одном object.
- Нет интерфейсов для источников; добавление источника требует правок в нескольких местах.
- Нет внедрения зависимостей; `Context` передаётся вручную.
- Нет unit-тестов.

## Целевая структура пакетов
- `core`: конфиг, состояние, очереди, безопасные настройки, UI-утилиты.
- `network`: TikTok-аудио, full-track источники, OCR, HTTP-клиенты.
- `sync`: LAN Sync.
- `service`: foreground service.
- `ui`: Activity, адаптеры, запись звука.

## Следующие шаги
1. Вынести `TelegramClient` из `BotEngine`.
2. Вынести `TikTokAudioClient` и `TrackRecognitionService`.
3. Разбить `FullTrackFinder` на отдельные source-классы с общим интерфейсом `FullTrackSource`.
4. Ввести DI (Hilt или ручной граф) и тесты на `matches`, `titlesMatch`, парсеры.