# CobaltSource

## Purpose
This module builds request bodies and parses responses for the self-hosted Cobalt audio API fallback.

## Responsibilities
- Build the JSON request body for MP3 audio downloads at 320 kbps (`buildRequestBody`).
- Validate HTTP status codes and Cobalt error responses, then return the download URL (`parseCobaltUrl`).
- Combine the download URL with optional TikTok oEmbed metadata into the shared audio payload format (`buildAudioPayload`).

## Error handling
- Throw a `RuntimeException` with the HTTP status code and `error.code` or body snippet when the response is not 2xx.
- Throw a `RuntimeException` when the response body is invalid JSON or `url` is blank.
- Throw a `RuntimeException` with the Cobalt error code when `status` equals `error`.

## Tests
- Verify that `buildRequestBody` sets MP3 audio options.
- Verify that `parseCobaltUrl` handles success, HTTP 400 error codes, API errors, and blank URLs.
- Verify that `buildAudioPayload` applies oEmbed metadata and falls back to default values.
