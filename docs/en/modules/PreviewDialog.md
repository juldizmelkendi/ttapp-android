# PreviewDialog

## Purpose
This module shows the video and audio preview dialog for one queue item.

## Responsibilities
- Build the dialog with a title, a status line, a video view, and two buttons.
- Load video from the preview cache, and fall back to audio when video is not available.
- Refresh stream links when the item is old or a link is empty.
- Fall back to a direct stream when the cache download fails.

## Error handling
- Ignore a stream refresh error and play the links that the item already has.
- Show the reason in the status line when no stream link is available.
- Show a short message when the user cannot open the link.

## Tests
- The cache helpers are covered by `PreviewCacheTest`.
- The dialog itself needs a device check.
