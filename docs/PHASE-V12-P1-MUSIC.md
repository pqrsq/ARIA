# V1.2 Package 1 — real music behavior

**Scope:** Option A only: public Android APIs, no new permission, and no notification
listener. **Status:** authored; not compiled or executed. The owner-run real-player
smoke script below remains to be performed.

## Locked owner decisions

- ARIA does not install a notification listener or inspect media-session state. A
  dispatched key or accepted launch intent does not prove playback started or changed.
  All playback language therefore remains an honest request or hand-off: **"Asked…"**
  or **"Sent…"**, never **"Playing…"** or another claim of verified playback.
- The Phase 5 brief's note that bare **"play"** should be `Unknown` is superseded by
  this V1.2 owner decision. A whole-utterance bare **"play"** is now `ResumeMusic`,
  the transport PLAY request. The Phase 5 text records the earlier decision
  historically; this section records its reversal.
- `music`, `song`, `track`, and `playlist` are equivalent transport nouns. D5's
  distinction remains: explicit next/previous/last transport phrases are resolved
  before `play <query>`, while an actual query is preserved as `PlayMusic(query)`.

## Regression fix-forward: entity source gates generic PLAY

`TextNormalizer.stripTrailingFillers` loops on the matching view. As a result,
`"play Please Please Please"` normalizes to bare `"play"`; the original generic
transport rule matched that word before `parsePlayMusic` could preserve the title
from `entitySource`. A comma-attached final `please` exposed the same ordering bug.

The fix gates bare/generic PLAY transport against the entity after `"play"` from
`NormalizedText.entitySource`, not the stripped matching view alone. It accepts an
absent entity, one exact courtesy-only phrase (`please`, `thanks`, or `thank you`),
or pure article/media-noun syntax, optionally followed by trailing courtesy. If
real query text remains, transport declines and `parsePlayMusic` receives it under
the existing entity-extraction rules. In particular, repeated `"Please"` words are
not loop-stripped into an empty entity, and the comma-less `"play hello please"`
limitation is preserved.

The regression cases `"play Please Please Please"` and
`"play Please Please Please, please"` remain unchanged. Additional pins cover
`"play please"` and `"play music please"` as generic PLAY, `"play the song"` as
noun-only PLAY, and `"play hello please"` as `PlayMusic("hello please")`.

## Behavior and exact wording

| Utterance / command | Public request | Success wording |
|---|---|---|
| Whole-utterance `play`, `resume`, or `continue` → `ResumeMusic` | MEDIA_PLAY key down + up | **"Sent a play request to the media app."** |
| `play music`, `play some music` (and noun-only equivalents) → `ResumeMusic` | MEDIA_PLAY key down + up | **"Sent a play request to the media app."** |
| `pause` / `pause the song` → `PauseMusic` | MEDIA_PAUSE key down + up | **"Sent a pause request to the media app."** |
| `next` / `next playlist` / `play next song` → `NextTrack` | MEDIA_NEXT down + up, then MEDIA_PLAY down + up | **"Sent next-track and play requests to the media app."** |
| `previous` / `previous track` / `play previous playlist` → `PreviousTrack` | MEDIA_PREVIOUS down + up, then MEDIA_PLAY down + up | **"Sent previous-track and play requests to the media app."** |
| `play <query>` → `PlayMusic(query)` | `MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH` with `SearchManager.QUERY=<query>` | **"Asked your music app to play <query>."** |
| Search action has no handler (`ActivityNotFoundException`) | Fall back to the existing music-app open request | **"Opening your music app."** |
| Search action is denied | No app-open fallback | **"ARIA could not send the music search request."** |
| Fallback is denied | No further fallback | **"Android blocked opening your music app."** |
| Search and app-open both have no handler | No activity accepted either request | **"No music app could be opened on this device."** |
| Any media-key dispatch fails | A key pair could not be fully dispatched | **"ARIA could not reach the media app."** |

The search result only says that Android accepted the hand-off; it does not verify
that the receiving app found the query or began playback. The fallback is attempted
only for the no-handler outcome, not after a denied launch. If the fallback also has
no handler, the existing **"No music app could be opened on this device."** message
is used.

## Boundaries

- `LaunchSpec.MediaPlayFromSearch(query)` and the launcher outcome are plain Kotlin
  data. `MediaActionHandler` and other handlers express requests through ports; only
  `AndroidLauncher` constructs Android `Intent`s.
- The Android launcher attempts `startActivity` and catches
  `ActivityNotFoundException`; it does not call `resolveActivity()` first (repository
  rule 24).
- Transport requests use `MediaKeyController`; NEXT/PREVIOUS and PLAY each dispatch
  their own DOWN/UP pair. ARIA does not read playback state back.
- No manifest permission, notification-listener component, or dependency is added.

## Two-minute real-player smoke script

Use a real media player with a queue or a track ready. Keep the player visible so
its response can be observed independently from ARIA's honest card wording.

1. **0:00–0:15 — setup.** Open the player and leave a track paused or playing. Confirm
   there is no new permission prompt and no notification-listener setup.
2. **0:15–0:35 — `play`.** Say **"play"** while paused. The card should say
   **"Sent a play request to the media app."** Check whether the player resumes; do
   not expect ARIA to claim that it did.
3. **0:35–0:55 — `pause`.** Say **"pause the music"**. The card should say
   **"Sent a pause request to the media app."** Check the player's state yourself.
4. **0:55–1:20 — `next` + PLAY.** Say **"next"**. ARIA dispatches NEXT then PLAY;
   the card should say **"Sent next-track and play requests to the media app."** Check
   how the player responds; if it remains paused or ignores either request, note that
   separately.
5. **1:20–1:50 — search hand-off.** Say **"play Face Off"**. If a media app handles
   `MEDIA_PLAY_FROM_SEARCH`, the card should say **"Asked your music app to play Face
   Off."** If Android reports no handler, ARIA should open the music app and say
   **"Opening your music app."** Neither wording claims verified playback.
6. **1:50–2:00 — review.** Confirm the player response independently and check that
   no card or spoken reply said **"Playing…"**.

Record device, Android version, selected music app, whether each player action
responded, and any fallback. This smoke test has not been run as part of this change.
