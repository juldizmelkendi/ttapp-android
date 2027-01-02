# ButtonsBuilder

## Purpose
This module builds Telegram inline keyboards for recognized tracks and queue summaries.

## Responsibilities
- Build music service link rows for Shazam, Apple Music, Spotify, and YouTube Music (`buildButtons`).
- Append positive and negative feedback callback buttons when an item ID is available (`appendFeedbackRow`).
- Build queue control keyboards with an optional errors row when failed items exist (`buildQueueKeyboard`).
- Build the expanded queue keyboard with a collapse button (`buildQueueDetailsKeyboard`).

## Error handling
- Fall back to encoded search URLs when direct service links are blank.
- Return the original markup unchanged when `markup` is null or `itemId` is blank.

## Tests
- Verify fallback search URLs and direct track URLs.
- Verify feedback row callback data and blank `itemId` handling.
- Verify queue keyboard row count with and without errors.
- Verify the details button and the collapse button.
