# BootReceiver

## Purpose
This receiver starts the bot service after device boot when auto-start is on.

## Responsibilities
- Listen for the `ACTION_BOOT_COMPLETED` broadcast.
- Load `BotConfig` and check `autoStart` and `botToken`.
- Start `BotForegroundService` with `ContextCompat.startForegroundService`.

## Error handling
- Log failures to `BotState`.
- Do not crash when the system blocks the service start.

## Tests
- Verify that the receiver ignores actions other than `ACTION_BOOT_COMPLETED`.
- Verify that the receiver does not start when `botToken` is empty.
