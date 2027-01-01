# ShortUrlResolver

## Purpose
This module expands shortened TikTok URLs into canonical video URLs.

## Responsibilities
- Detect short TikTok URLs (`vt.`, `vm.`, `/t/`, and short paths) with `isShortTikTokUrl`.
- Remove query strings and trailing slashes with `normalizeResolvedUrl`.
- Follow HEAD redirects with an OkHttp client, cache resolved `/video/` URLs in memory, and invoke pacing and logging callbacks (`resolve`).

## Error handling
- Return the trimmed input URL when it is not a short URL or when the HEAD request fails.
- Do not cache URLs that do not contain `/video/`.

## Tests
- Verify short URL detection for `vt.`, `vm.`, `/t/`, and canonical video URLs.
- Verify query string and trailing slash removal.
