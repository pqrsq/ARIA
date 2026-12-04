# V1.2 Package 2 — real device capabilities

**Status: NOT COMPILED, NOT EXECUTED.** This implementation and the smoke script below
have not been built, tested, or run on a device, per the delivery constraint. The
smoke script is for a later owner-run check.

## Scope and permissions

Package 2 uses public Android APIs, adds no dependency, and does not install a
notification listener. The only manifest additions are:

| Declaration | Android access type | Use |
|---|---|---|
| `com.android.alarm.permission.SET_ALARM` | Normal, install-time; no runtime prompt | Clock-app alarm and timer hand-offs |
| `android.permission.WRITE_SETTINGS` | Special access; not auto-granted | Explicit user-authorized `Settings.System` writes |

There is no `CAMERA`, `INTERNET`, or other new permission. In particular, torch
requests use `CameraManager.setTorchMode`; ARIA does not open a camera or ask for
camera permission.

## Commands and wording

| Example utterance | Capability / request | User-visible result |
|---|---|---|
| “Turn on the flashlight” / “turn off the torch” | `CameraManager.setTorchMode`, then wait up to 1,000 ms for a matching `TorchCallback` state | Verified: **“Flashlight is on/off.”** If the bounded wait expires after Android accepts the request: **“Requested the flashlight to turn on/off.”** |
| “Turn on the flashlight” on hardware with no flash unit | No torch request can be supported | `NotSupported`: **“This device has no flash unit.”** |
| “Set an alarm for 7 am” / “set an alarm for 7” | `AlarmClock.ACTION_SET_ALARM`, hour/minute extras | **“Setting an alarm for 7:00 in your clock app.”** This describes a hand-off, not a confirmed alarm. |
| “Wake me at 6:30” | `AlarmClock.ACTION_SET_ALARM`, 06:30 | **“Setting an alarm for 6:30 in your clock app.”** |
| “Set a timer for 10 minutes” | `AlarmClock.ACTION_SET_TIMER`, length in seconds | **“Setting a timer for 10 minutes in your clock app.”** |
| “Turn Wi-Fi on/off” | API 29+: `Settings.Panel.ACTION_INTERNET_CONNECTIVITY`; older versions: Wi-Fi settings | **“Opening internet connectivity settings — flip Wi-Fi there.”** |
| “Turn Bluetooth on/off” | Bluetooth settings | **“Opening Bluetooth settings — flip it there.”** |
| “Turn location on/off” | Location source settings | **“Opening location settings — flip it there.”** |
| “Set brightness to 40 percent” | Map percent to `SCREEN_BRIGHTNESS`, write, read back | **“Screen brightness is 40%.”** (the value in the reply is the value read back) |
| “Turn brightness up/down” | Read brightness, move one bounded step, write, read back | **“Screen brightness is N%.”** |
| “Turn auto-rotate on/off” | Write/read `ACCELEROMETER_ROTATION` | **“Auto-rotate is on/off.”** |
| “Set screen timeout to 5 minutes” | Write/read `SCREEN_OFF_TIMEOUT` | **“Screen timeout is 5 minutes.”** |

Alarm times accept digits and the bounded spoken-number grammar where it is
unambiguous. `am`/`pm` are normalized to the clock's 24-hour hour value; malformed
times, invalid minutes, and durations outside the parser's one-day bound are not
turned into guessed commands. The parser preserves the colon in times such as
`6:30` while the general matching view normalizes punctuation.

## Why connectivity requests are blocked from toggling radios

Wi-Fi, Bluetooth, and location are **hand-offs**, not direct state changes. Android
owns those system controls and policy decisions; ARIA does not call radio-toggle
APIs or claim a state change. Wi-Fi uses the Internet connectivity panel on API 29
and newer, with the Wi-Fi settings screen as the compatibility path below API 29.
Bluetooth and location open their corresponding settings screens. The user makes
the final change there, so success wording says “Opening … — flip it there.” and
never “Wi-Fi/Bluetooth/location is on/off.”

Likewise, an accepted clock intent only means that an activity accepted the request;
ARIA cannot confirm that the clock app saved an alarm or timer. Torch is the one
capability with a public state callback: it uses a bounded read-back wait. If that
callback does not confirm the requested value before the bound, ARIA reports only
that it requested the change. A missing flash unit returns `NotSupported`.

## WRITE_SETTINGS grant and verification flow

1. `WriteSettingsChecker` checks `Settings.System.canWrite`. A checker error fails
   closed.
2. If access is missing, the handler performs **no settings reads or writes** and
   returns `ExecutionResult.RequiresPermission` carrying
   `android.settings.MANAGE_WRITE_SETTINGS`. The result is surfaced as a hint; it
   does not launch settings automatically.
3. Only when the user taps the permission action does the UI open the special
   access page for ARIA's package. When the app resumes, the ViewModel rechecks the
   exact pending grant through its Android-free checker port. If access is still
   absent, the hint remains. If granted, the original command is retried.
4. With access granted, the handler writes and reads the value back. Success wording
   reports that read-back value. A refused write or a write that did not take is a
   failure and includes the value actually read back; it is never reported as a
   successful change based only on the write call's return value.

`SET_ALARM` is a normal permission and has no runtime grant flow. `WRITE_SETTINGS`
is special access and is not auto-granted merely because it is declared.

## Owner-run smoke script (not executed)

Use a device or emulator with a Clock app. Record device model, Android version,
and whether it has a flash unit. No step below was performed for this change.

1. **Permission check:** install/run ARIA and confirm there is no camera, internet,
   or notification-listener prompt. Confirm alarm/timer requests do not show a
   runtime permission prompt.
2. **Torch:** say “turn on the flashlight”, then “turn off the flashlight”. When
   ARIA reports a verified state, compare it with the device torch indicator. If it
   says “Requested …”, treat the state as unverified and check it yourself. On a
   device without a flash unit, confirm the `NotSupported` wording.
3. **Alarm and timer:** enter “set an alarm for 7 am”, “wake me at 6:30”, and “set a
   timer for 10 minutes”. Confirm the Clock UI receives each requested time/duration;
   do not infer that it was saved solely from ARIA's hand-off message.
4. **Radio hand-offs:** try Wi-Fi on/off, Bluetooth on/off, and location on/off.
   Confirm the proper system screen opens and that the user—not ARIA—makes the
   change. On API 29+, Wi-Fi should open the Internet connectivity panel; on an
   older supported API it should open Wi-Fi settings.
5. **Special access denied:** with WRITE_SETTINGS absent, request a brightness
   change. Confirm the permission hint appears, the settings page is not opened
   automatically, and the setting stays untouched until the user taps the action.
   Leave access denied and return; the hint should remain and no command retry should
   occur.
6. **Special access granted:** grant WRITE_SETTINGS from the explicit action and
   return. Confirm ARIA retries the original command, reports the value read back,
   and can set brightness, adjust brightness up/down, toggle auto-rotate, and set
   screen timeout. If the platform refuses or clamps a write, confirm the reply is
   a failure that states the read-back value.
7. **Review:** verify the app declares only the two Package 2 permissions listed
   above, and that every connectivity reply remains a settings hand-off rather than
   a claim that a radio changed.
