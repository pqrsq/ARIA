# FINDING — the WRITE_SETTINGS "Open settings" button

**Status: REPORTED, not fixed.** Found by the owner during A-06 device testing on a Samsung
SM-A566B (Android 17), 2026-12-11. This document is the record; the fix is a separate change.

**It is not an A-06 regression.** Evidence in §3.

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

## 5. The most likely cause — a hypothesis to test, not a conclusion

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

## 6. Why the existing tests did not catch it

Two gaps, and both are real:

1. **Nothing asserts the launch.** `StatusCardTest` asserts the button is *displayed* and
   passes `onOpenSettings = {}` — it never checks that a tap produces an intent. The
   `when`-block that builds the intent has no test at all.
2. **The failure is swallowed.** `ActivityNotFoundException` and `SecurityException` are caught
   and discarded with no diagnostic, so a silently-dead button is indistinguishable from a
   working one at runtime.

## 7. Recommended fix (separate change, not in A-06)

1. **Drop the `package:` data** for `MANAGE_WRITE_SETTINGS` so it matches the documented form
   and the rest of the codebase.
2. **Fall back rather than swallow.** On `ActivityNotFoundException`, try the bare action, then
   `Settings.ACTION_SETTINGS`; if all fail, say so on the card instead of leaving a dead button.
3. **Log behind the existing debug gate** when a settings launch fails, so the next device
   report is diagnosable.
4. **Test the intent construction** — extract the `when` into a testable function returning
   `Intent` (or an Android-free spec) and assert the action and the absence of data. That is
   the missing test, and it is the reason a V1.2 bug survived to Android 17.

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
