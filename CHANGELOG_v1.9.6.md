# v1.9.6 (versionCode 23)

## UX очереди: per-item статусы и анимация (F5/F7, альманах §19)
- Каждый пункт, запущенный в обработку, получает своё статус-сообщение у ссылки (`ItemStatusReporter`).
  Сообщение цитирует сообщение юзера, если Telegram это позволяет.
- Анимация статуса: кадры Брайля меняются раз в секунду (`StatusAnimator`).
- Троттлинг правок: не чаще одного раза в секунду, промежуточные тексты схлопываются (`EditThrottle`).
- Успех: временное статус-сообщение удаляется; финал — аудио. Ошибка: сообщение остаётся
  с причиной и кнопкой «🔁 Повторить» (callback `r:<itemId>`).
- Общее статус-сообщение остаётся для приёма пачки и сводки очереди; при `replyStatus=false`
  поведение общих статусов сохранено.

## Прочее
- `TypingHeartbeat`: ожидание 4 с без опроса `Thread.sleep(200)` — через `CountDownLatch`.
- Новые модули вынесены из `BotEngine`: `telegram/action/EditThrottle.kt`,
  `telegram/action/StatusAnimator.kt`, `telegram/action/ItemStatusReporter.kt`.
- Тесты: `EditThrottleTest`, `StatusAnimatorTest`, `ItemStatusReporterTest`, дополнен `StatusTextBuilderTest`.
- Документация: `docs/en/modules/` — `EditThrottle.md`, `StatusAnimator.md`, `ItemStatusReporter.md`.
- `docs/ALMANAC.md`: статус исполнения обновлён (v1.9.6).
