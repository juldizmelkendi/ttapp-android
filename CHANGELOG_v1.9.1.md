# Changelog v1.9.1

## Изменения
- Архитектурный рефакторинг: код разнесён по пакетам `core`, `network`, `sync`, `service`, `ui`; уменьшен монолит `BotEngine`.
- Исправлен OCR: видео сначала скачивается во временный файл, затем читается через `MediaMetadataRetriever` (устраняет `setDataSource failed: 0x80000000`).
- Обновлены `AndroidManifest.xml` и импорты под новую структуру.
- Версия: 1.9.1 (versionCode 18).