# VideoTextRecognizer

## Purpose
This module reads on-screen text hints from TikTok video frames with on-device ML Kit OCR.

## Responsibilities
- Download the video to a temporary cache file using `TikTokCookieJar.shared` and a Chrome user agent.
- Add the `Referer: https://www.tiktok.com/` header for TikTok CDN URLs.
- Extract frames at fixed timestamps with `MediaMetadataRetriever` and run ML Kit text recognition.
- Join non-empty text snippets and delete the temporary file in a `finally` block.

## Error handling
- Return an empty string when the URL is blank, download fails, or the file exceeds 24 MB.
- Log frame-level errors to `BotState` and release the retriever safely.

## Tests
- Manual check on a TikTok CDN video confirms no HTTP 403 error and temporary file cleanup.
