# StatusTextBuilder

## Purpose
This module formats Telegram status and error screen text messages.

## Responsibilities
- Format bot uptime in hours and minutes (`fmtUptime`).
- Build the Telegram bot status screen text (`buildStatusText`).
- Build the Telegram errors screen text and limit the displayed list (`buildErrorsText`).
- Show the item state emoji in the queue summary (`buildQueueSummaryText`).
- Build the expanded queue list with state labels (`buildQueueDetailsText`).

## Error handling
- Clamp negative uptime values to `0` minutes.
- Return a short confirmation message when the error list is empty.

## Tests
- Verify uptime formatting for negative, minute, and hour values.
- Verify status text includes global queue counts and uptime only when applicable.
- Verify errors text handles empty lists and caps output at 20 items.
- Verify the expanded queue list shows state labels and caps the list.
