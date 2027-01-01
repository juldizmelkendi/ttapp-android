# Changelog — TikTok MP3 Bot (Android)

## v1.4.6 — 2027-01-01
### Fixed
- **CookieJar для TikTok web → CDN (`BotEngine.kt`)**: добавлен общий `BotEngine.sharedCookieJar`, сохраняющий `tt_chain_token`, `ttwid`, `msToken` со страницы TikTok и передающий их в `probeVideoDetail()`, `previewClient` и потоковый fallback `VideoView` (убирает типовой `HTTP 403` на `tiktok-web` CDN-кандидатах).
- **Приоритет H.264/AVC (`extractTikTokVideoPlayUrls`)**: кандидаты `h265`/`hevc`/`bytevc1` понижены ниже `h264`, чтобы встроенный `VideoView` не падал на аппаратных кодеках.
- **Сброс возраста ссылки (`refreshStreamUrls`)**: теперь обновляется `updatedAtMs`; диалог превью проверяет `maxOf(item.updatedAtMs, item.addedAtMs)`.
- **Фоллбэк и диагностика (`MainActivity.kt`)**: в потоковый fallback передаются `User-Agent`, `Referer` и `Cookie`; добавлена кнопка **«В браузере»** и логирование HTTP-кода ошибки в `downloadPreviewFile()`.

## v1.4.5 (из твоего репо)
- `video probe via plain GET (no Range) + per-candidate reason logging`.
