# ItemStatusReporter

## Purpose
This class keeps one Telegram status message for one queue item.

## Responsibilities
- Create the status message on the first text.
- Change the animation frame at most once per second.
- Delete the status message on success.
- Keep the status message on error and show the retry button.

## Error handling
- Ignore texts that arrive after the final state.
- Stop the animation thread on success, on error, and on close.

## Tests
- Verify message creation, edits, and deletion on success.
- Verify the error path keeps the message and ignores late texts.
- Verify that a second start does not create a second message.
