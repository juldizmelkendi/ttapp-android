# RateLimiter

## Purpose
This module controls request pacing and adaptive backoff for TikTok web and tikwm API requests.

## Responsibilities
- Enforce minimum intervals with jitter between TikTok web calls (`paceTikTok`).
- Enforce minimum intervals with jitter between tikwm API calls (`paceTikwm`).
- Track tikwm block strikes and compute exponential cooldown time from 30 seconds up to 300 seconds (`noteTikwmBlocked`, `cooldownLeftSec`).
- Reset backoff state after a successful tikwm response (`resetTikwmBackoff`).
- Classify block and rate-limit error messages (`isTikTokBlockMsg`, `isRateLimitMsg`).

## Error handling
- Accept injectable clock, sleep, and jitter functions so unit tests run without delays.
- Cap the strike counter at 5 and clamp remaining cooldown at 0 seconds.

## Tests
- Verify that backoff doubles from 30 seconds and caps at 300 seconds.
- Verify that pacing sleeps only for the remaining interval time.
- Verify that block and rate-limit messages match expected patterns.
