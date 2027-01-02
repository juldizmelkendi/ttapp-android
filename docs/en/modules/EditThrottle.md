# EditThrottle

## Purpose
This class limits Telegram message edits to one edit per time interval.

## Responsibilities
- Send the first text at once.
- Store a rapid text as the last pending text.
- Send the pending text in `flush` when it is different from the last text.
- Use an injected clock for tests.

## Error handling
- Ignore an empty flush.
- Ignore a text that is the same as the last sent text.

## Tests
- Verify that the first text is sent at once.
- Verify that rapid texts coalesce and that `flush` sends the last text.
- Verify that duplicate texts are skipped.
