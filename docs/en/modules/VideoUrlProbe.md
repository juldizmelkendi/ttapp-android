# VideoUrlProbe

## Purpose
This module checks if a video URL can play. It reads the first bytes of the response.

## Responsibilities
- Probe a video URL with a plain GET request.
- Report the reason when a URL fails.

## Public API
- `probeVideoDetail(url)` returns a flag and a reason.

## Error handling
- HTTP 403: the CDN blocks the request.
- Timeout: the network blocks the host.
- ftyp=false: the response is not an MP4 video.

## Tests
- Unit tests cover 200, 403, timeout, and non-MP4 responses.
