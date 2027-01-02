# ItemState

## Purpose
This enum keeps the rich state of one queue item.

## Responsibilities
- Keep the emoji and the label for each state.
- Read a state from saved text with `parse`.
- Fall back to `QueueStatus` when the rich state is empty.
- Map a video error to `NOT_FOUND` or to `FAILED` with `fromError`.

## Error handling
- Return `null` for an unknown state name.
- Map deleted, hidden, or blocked video errors to `NOT_FOUND`.

## Tests
- Verify `parse` for known and unknown names.
- Verify `of` fallback from `QueueStatus`.
- Verify `fromError` mapping.
- Verify each state has an emoji and a label.
