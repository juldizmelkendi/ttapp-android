# v1.9.8 (versionCode 25)

## Декомпозиция `MainActivity` (F1, альманах §14)
- Диалог предпросмотра вынесен в `ui/preview/PreviewDialog.kt` (`showPreviewDialog`).
- Кеш файлов предпросмотра и проверка mp4-заголовка вынесены в `ui/preview/PreviewCache.kt`.
- `MainActivity` уменьшился с 1319 до ~1060 строк и больше не содержит UI-кода превью.

## CI (альманах §27)
- GitHub Actions обновлены до версий с runtime Node 24:
  `actions/checkout@v7`, `actions/setup-java@v6`, `actions/setup-python@v7`,
  `actions/upload-artifact@v7`, `gradle/actions/setup-gradle@v6`,
  `softprops/action-gh-release@v3`, `gitleaks/gitleaks-action@v3`.
- Предупреждения об устаревшем Node 20 убраны.

## Прочее
- Новый тест `PreviewCacheTest` (правило Referer и проверка `ftyp`).
- Документация: `docs/en/modules/PreviewCache.md`, `PreviewDialog.md`.
- `docs/ALMANAC.md`: статус исполнения обновлён (v1.9.8).
