# StatusAnimator

## Purpose
This object gives the animation frame for a queue item status message.

## Responsibilities
- Keep the Braille frame list.
- Return a frame for a tick or for an elapsed time in milliseconds.
- Use one frame interval of 1000 ms.

## Error handling
- Clamp a negative elapsed time to zero.
- Wrap ticks for negative values.

## Tests
- Verify that frames cycle in order.
- Verify negative and fractional times.
- Verify that the frame interval is one second.
