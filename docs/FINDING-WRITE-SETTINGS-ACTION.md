# FINDING — the WRITE_SETTINGS "Open settings" button

**Status: FIXED and owner-verified — 2026-12-11, Samsung SM-A566B / Android 17, at `bcb54f1`.**

JVM **730 executed / 0 failures / 0 errors / 0 skipped**, instrumented **56/56**,
`lintDebug` BUILD SUCCESSFUL, `assembleRelease` BUILD SUCCESSFUL. Device: revoke
WRITE_SETTINGS → "set brightness to 40 percent" → card appears → tap **Open settings** →
a settings screen opens and the permission can be granted. Logcat (see §5a) confirms the
fallback chain ran and shows **which** form opened.

Found by the owner during A-06 device testing on a Samsung SM-A566B (Android 17), 2026-12-11.

**It is not an A-06 regression.** Evidence in §3. The fix branch is
`fix/writesettings-open-settings` and references A-06 only as the context in which the bug was
noticed; A-06's own behaviour is independently validated.

**Owner observation that scoped the fix:** tapping the button opened nothing. Granting
WRITE_SETTINGS **manually** (Settings ← Apps ← ⋮ ← Special access ← Modify system settings)
then made "set brightness to 40 percent" work and report *"Brightness setting is 40%. Adaptive
brightness is on, so the screen may not match this value."* — so the handler, the permission
check and the A-06 disclosure are all fine; **only the button's navigation is broken**.

---

## 1. What the owner observed

Tapping **Open settings** on the WRITE_SETTINGS `RequiresPermission` card did nothing — no
activity opened. The user then granted the permission by hand via
*Settings ← Apps ← ⋮ ← Special access ← Modify system settings ← ARIA ← Allow*.

## 2. What the code does (traced, not assumed)

The path is: `DeviceSettingsActionHandler` returns `RequiresPermission(settingsIntentAction =
SettingsActions.MANAGE_WRITE_SETTINGS)` → `AssistantViewModel` stores it in
`pendingSettingsAction` → `StatusCard` renders the button → `AssistantScreen`'s
`onOpenPermissionSettings` builds and launches the intent.

Every link is intact. The constant is correct (`android.settings.MANAGE_WRITE_SETTINGS`), the
URI form is the documented one (`package:com.example.aria`), `WRITE_SETTINGS` is declared in
the manifest, and the ViewModel plumbing populates `pendingSettingsAction` from the result.
**The launch code is not obviously wrong**, which is why the failure needs to be diagnosed on
a device rather than by reading.

## 3. Why this is NOT caused by A-06

Three independent checks:

1. **A-06 changed no production file on this path.** The files involved are
   `AssistantScreen.kt`, `StatusCard.kt`, `SettingsActions.kt`, `AssistantViewModel.kt` and
   `ExecutionResult.kt`. `git diff 261e165..HEAD --name-only` lists **none** of them. A-06's
   production changes are confined to `actions/ActionMessages.kt`,
   `SystemSettingsController.kt`, `AndroidSystemSettingsController.kt`,
   `DeviceSettingsActionHandler.kt` and `ActionExecutorFactory.kt`.
2. **A-06's entire footprint on the two ViewModel test files is three string literals** — a
   brightness message rename. No permission, settings-launch or pending-action assertion was
   touched.
3. **A-06 preserved the `RequiresPermission` result by construction.** `DeviceSettingsActionHandler`
   still returns the same `RequiresPermission(message, settingsIntentAction)` before any
   settings access, and a test pins that no settings read happens before the grant.

**Conclusion: pre-existing. Do not block A-06 on it.**

## 4. On "check git blame" — this checkout cannot answer that

The owner asked for blame on the `RequiresPermission` action. **It is not available here:**
this repository is **shallow** (`git rev-parse --is-shallow-repository` → `true`, 26 commits).
`git blame` on `AssistantScreen.kt:128-150` attributes every line to `e23820c` (the PR #55
merge), which is a **history boundary, not an authorship**. Reporting that as "introduced in
PR #55" would be a fabricated attribution.

What can be said honestly: the launch code predates A-06 in the sense that no commit on this
branch touched it; and the owner's own report calls it "pre-existing from V1.2", which is
consistent with the code shape (it carries PHASE 6.5 comments, long before A-06). Confirming
the introducing commit requires a full clone:

```
git fetch --unshallow
git log --oneline -L 128,150:app/src/main/java/com/example/aria/ui/AssistantScreen.kt
```

## 5. A hypothesis that the device evidence FALSIFIED — kept because it matters

**Read §5a first: this section is wrong, and the device log proves it.** It is preserved
because the reasoning was reasonable, the test was cheap, and the conclusion it produced was
still the right *fix* for the wrong *reason* — which is worth distinguishing.

The original hypothesis:

One asymmetry stands out, and it is the reason I am not calling this "the button is broken":

```kotlin
val permissionIntent = when (action) {
    SettingsActions.MANAGE_WRITE_SETTINGS ->
        Intent(action, Uri.parse("package:${context.packageName}"))   // with data
    SettingsActions.APPLICATION_DETAILS_SETTINGS ->
        appDetailsIntent(context)                                     // with data
    else -> Intent(action)                                           // NO data
}
```

`MANAGE_WRITE_SETTINGS` is the **only action in this `when` that carries a `package:` URI**,
and the rest of the codebase builds the same class of intent **without** data
(`AndroidLauncher.buildIntent`, `LaunchSpec.SettingsScreen`). The `package:`-only form is an
undocumented extra: AOSP's `ManageWriteSettings` and the platform documentation both use
`Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)` with no data, relying on the per-app list.

A stricter OEM resolver — Samsung One UI plausibly, since the owner reports the screen is also
buried under *Special access* — may decline to resolve the data-bearing form, and
`startActivity` then throws `ActivityNotFoundException`, which the handler **swallows
silently**:

```kotlin
} catch (ignored: ActivityNotFoundException) {
    // Nothing to open on this device. Keep the card as it is.
}
```

"No activity opened, no error shown" is exactly what that catch produces. This is a
**hypothesis**, not a diagnosis: it cannot be confirmed without a device, and it might equally
be that the tap never reaches the handler.

## 5a. What the device actually showed — and what it corrects

Owner run on the SM-A566B, Android 17, filtering `adb logcat -s ARIA_SETTINGS`:

```
MISS | action=android.settings.MANAGE_WRITE_SETTINGS | data=none            | attempt=1/3 | ActivityNotFoundException
MISS | action=android.settings.MANAGE_WRITE_SETTINGS | data=package:...    | attempt=2/3 | ActivityNotFoundException
OPENED | action=android.settings.SETTINGS            | data=none            | attempt=3/3 | lastResort=true
```

**Both `MANAGE_WRITE_SETTINGS` forms threw `ActivityNotFoundException`.** The action is
unresolvable on this device in *any* form — with data or without it.

So the §5 hypothesis was **wrong on its key claim**. Dropping the URI would not have fixed
this device: the data-free form fails exactly as the data-bearing one does. My guess that a
"stricter OEM resolver declines the data-bearing form" was false; Samsung One UI does not
handle this action at all, which is consistent with the screen being reachable only through
*Special access → Modify system settings* rather than a top-level intent.

**Why the fix is still correct, for a different reason.** What actually repairs the button is
the **fallback chain and the honest reporting**, not the ordering:

- The old code tried one form and swallowed the failure → a dead button.
- The new code tries three, and the third (`ACTION_SETTINGS`) **opens a navigable screen** →
  the user can reach *Special access → Modify system settings* by hand and grant it. That is
  exactly what the owner did, and it now works from the button.

The reordering to data-free-first remains defensible — it is the documented contract, matches
the rest of the codebase, and costs nothing — but it is **not** what fixed this device. An
earlier version of this document implied it was. That correction is the point of this section.

**What this also confirms:** the tap always reached the handler. The failure was
`ActivityNotFoundException`, not a dead touch target, so the "other bug" floated in the PR
description (an overlay or hit-testing problem) does not exist.

**Residual limitation, stated plainly:** on this device the button lands the user on **generic
Settings**, not the special-access screen. The outcome is reported as `OPENED_FALLBACK`
precisely so nothing claims otherwise. Getting *directly* to the right screen would need a
component-specific intent or a deep link, which is a separate investigation — and the
`ACTION_SETTINGS` hop is honest about where it put the user.

## 6. Why the existing tests did not catch it

Two gaps, and both are real:

1. **Nothing asserts the launch.** `StatusCardTest` asserts the button is *displayed* and
   passes `onOpenSettings = {}` — it never checks that a tap produces an intent. The
   `when`-block that builds the intent has no test at all.
2. **The failure is swallowed.** `ActivityNotFoundException` and `SecurityException` are caught
   and discarded with no diagnostic, so a silently-dead button is indistinguishable from a
   working one at runtime.

## 7. The fix as implemented

1. **The documented form is tried FIRST.** `PermissionSettingsIntent.candidates` now returns
   an ordered list: `MANAGE_WRITE_SETTINGS` with **no data**, then the `package:`-scoped form
   (kept, because on devices that accept it the user lands on ARIA's row directly), then
   `ACTION_SETTINGS` as a last resort. The old code offered only the data-bearing form.
2. **No silent swallow.** `PermissionSettingsLauncher` tries each form in order; a
   `SecurityException` ends the attempt (every form reaches the same settings app) and is
   logged as `BLOCKED`. If every form fails the outcome is `OPENED_NOTHING` and the chain is
   logged as `EXHAUSTED`.
3. **Every attempt is logged behind the debug gate** (`BuildConfig.DEBUG`, the A-08/A-11 rule):
   `OPENED | action=… | data=… | attempt=1/3`, `MISS | …`, `BLOCKED | …`, `EXHAUSTED | …`. The
   next device report is diagnosable from Logcat alone.
4. **The intent construction is extracted and tested.** `PermissionSettingsIntent` returns
   Android-free `PermissionSettingsIntentSpec` values, so `PermissionSettingsIntentTest` can
   assert the action, the data URI and the ordering on the JVM. `PermissionSettingsLaunchTest`
   drives the launcher with a fake opener that refuses forms — the failure is now *observable*,
   which is precisely what it was not before.

**Where the Android conversion happens:** exactly once, in
`PermissionSettingsLauncher.toIntent()`, called only by the production constructor. The seam
takes a spec rather than an `Intent` because `android.content.Intent` is a **stub** in JVM unit
tests (`isReturnDefaultValues = true`), so `intent.action` would read back null and the
assertion would fail for a reason unrelated to the code.

**Tests:** 20 new JVM cases across the two files. Baseline before this fix: 710 JVM / 56
instrumented (A-06). Expected after: **730 / 56**.

## 8. Discoverability (issue 2) — separate, and worth doing

On Samsung One UI the path is *Settings ← Apps ← ⋮ ← Special access ← Modify system settings*.
The card's hint says only "Open settings", which assumes the button works **and** that the
destination is findable. Once the button opens the right screen the text matters less, but a
one-line fallback ("Settings → Apps → ⋮ → Special access → Modify system settings") is worth
considering for the case where the launch still fails.

**Out of scope for A-06**, which was explicitly told to preserve the permission flow and its
wording unchanged.

## 9. What was NOT done

No code changed, nothing was "fixed" blind, no test was relaxed. A-06 remains exactly as
verified pending. The finding is logged for a separate change.
