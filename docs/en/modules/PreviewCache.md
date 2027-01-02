# PreviewCache

## Purpose
This object keeps the preview file cache for the video and audio preview dialog.
It also checks the file type of a downloaded preview.

## Responsibilities
- Download a preview file to the cache with the correct headers (`download`).
- Select the TikTok Referer only for TikTok hosts (`needsTikTokReferer`).
- Check that a video file starts with the `ftyp` box (`hasMp4Header`).
- Limit one file to 90 MB and remove broken files.

## Error handling
- Return `null` when the HTTP status is not successful or the file is too small.
- Remove the cache file when the stream fails or the size limit is hit.
- Return `false` for a missing or short file in `hasMp4Header`.

## Tests
- Verify the TikTok Referer rule for TikTok and non-TikTok hosts.
- Verify the `ftyp` check for a valid MP4, an HTML page, a short file, and a missing file.
