## v1.9.3 — Фиксы по боевым логам v1.9.2

- **Telegram `Bad Request: message to be replied not found`**: во все 6 вызовов с `reply_to_message_id` в `BotEngine.kt` добавлен `allow_sending_without_reply = true` (включая multipart в `tgSendAudioFile`). Удалённое сообщение пользователя больше не срывает доставку MP3.
- **Cobalt диагностика (`HTTP 400`)**: `CobaltSource.parseCobaltUrl` теперь сначала читает JSON-поле `error.code` (или короткий фрагмент тела) на ответах `4xx/5xx`, чтобы в логе вместо голого `HTTP 400` была видна реальная причина.
- **Тесты и доки**: расширен `CobaltSourceTest.kt`, обновлён `docs/en/modules/CobaltSource.md`.
- **F2 (wildcard-импорты) — ЗАКРЫТО НА 100%**: заменены на явные (и удалены неиспользуемые `R`/`BuildConfig`) во всех `16` файлах проекта. В `app/src/main/java` осталось `0` wildcard-импортов.
