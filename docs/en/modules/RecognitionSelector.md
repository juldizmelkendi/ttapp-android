# RecognitionSelector

## Purpose
This module chooses the result of Shazam and AudD recognition for one video.

## Responsibilities
- Drop results with a title that is blank or generic (`isLikelyGenericMatch`).
- Reject both results when Shazam and AudD disagree (`REASON_DISAGREED`).
- Accept the Shazam result when it matches the TikTok title or the sound is original.
- Accept the AudD result when Shazam has no result, and AudD is not generic.
- Report a confirmation flag when Shazam and AudD agree.
- Report the reason for a rejection: `shazam_mismatch`, `audd_mismatch`, or `none`.

## Public API
- `select(shazam, audd, tiktokTitle, tiktokOriginal): Selection` — returns the chosen result, the confirmation flag, and the reason code.

## Error handling
- A null result from one engine is valid. The other engine can win.
- A generic tag never wins.
- For a licensed track, the result must match the TikTok title. For an original sound, any non-generic result is valid.

## Tests
- `RecognitionSelectorTest` covers localized original sound, AudD-only, agreement, disagreement, generic tags, and title mismatch.
