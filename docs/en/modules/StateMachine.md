# StateMachine

## Purpose
This object keeps the allowed state changes of one queue item.

## Responsibilities
- Keep the transition table for all `ItemState` values.
- Check a transition with `canTransition`.
- Report terminal states with `isFinal`.
- Allow a retry only from `FAILED` and `NOT_FOUND` with `canRetry` and `retry`.

## Error handling
- Reject an unknown transition.
- Reject a transition from a terminal state.
- Return `null` when a retry is not allowed.

## Tests
- Verify the happy path from `QUEUED` to `DONE`.
- Verify self transitions and blocked jumps.
- Verify terminal states.
- Verify retry rules.
