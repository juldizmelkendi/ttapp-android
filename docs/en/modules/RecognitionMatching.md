# RecognitionMatching

## Purpose
This module normalizes titles and compares recognition results with TikTok metadata.

## Responsibilities
- Normalize a title to lowercase letters, digits, and single spaces (`normTitle`).
- Compare two titles by equality, containment, or shared words (`titlesMatch`).
- Detect the TikTok original-sound label in 29 languages (`isOriginalSoundTitle`).
- Detect generic tags such as white noise and sleep music (`isLikelyGenericMatch`).

## Public API
- `normTitle(s): String` — returns the normalized title.
- `titlesMatch(a, b): Boolean` — returns true when two titles describe the same track.
- `isOriginalSoundTitle(title): Boolean` — returns true for a localized original-sound label.
- `isLikelyGenericMatch(artist, title): Boolean` — returns true for a generic tag.

## Error handling
- A blank title never counts as an original-sound label.
- The original-sound check matches whole words only. Text like "Ma Chanson Originale" does not match.
- A blank title in `titlesMatch` returns true, because the caller has no title to compare.

## Tests
- `RecognitionMatchingTest` covers normalization, title matching, generic tags, and localized original-sound labels.
