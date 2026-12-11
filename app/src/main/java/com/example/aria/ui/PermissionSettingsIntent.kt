package com.example.aria.ui

import com.example.aria.actions.SettingsActions

/**
 * A permission-grant `Intent` described without `android.content.Intent`.
 *
 * WHY THIS TYPE EXISTS — it is the actual fix for the "Open settings" bug.
 *
 * The bug was not that the intent was *wrong*; it was that **nothing tested it**. The old
 * code built an `Intent` inside a Compose lambda, wrapped it in `try { startActivity }`,
 * and swallowed `ActivityNotFoundException`. Three consequences: the construction could not
 * be asserted from a JVM test (no Robolectric in this project), the failure produced no
 * diagnostic, and there was no second attempt if the first form did not resolve. A dead
 * button looked exactly like a working one.
 *
 * Splitting "what should be opened" from "how Android opens it" makes the decision a value
 * that ordinary JVM tests can assert — the same split the project already uses for
 * `LaunchSpec` and `chooseRecognizer`.
 *
 * [candidates] is a LIST, not one intent: some devices do not resolve every form of a
 * settings action, so the launcher tries them in order. That ordering is the fallback policy,
 * and it lives here so a test can pin it.
 */
internal object PermissionSettingsIntent {

    /**
     * Ordered `Intent` forms to try for [action], most specific first.
     *
     * WHAT ACTUALLY FIXED THE DEVICE — and it was not the ordering.
     *
     * Device evidence (Samsung SM-A566B, Android 17) falsified the original theory. The bug
     * was reported as "the `package:`-scoped form is not resolved", so the first attempt here
     * was the documented data-free form. The device log showed **both** forms throwing
     * `ActivityNotFoundException`:
     *
     *     MISS | MANAGE_WRITE_SETTINGS | data=none         | attempt=1/3
     *     MISS | MANAGE_WRITE_SETTINGS | data=package:…    | attempt=2/3
     *     OPENED | SETTINGS            | data=none         | attempt=3/3 | lastResort
     *
     * `ACTION_MANAGE_WRITE_SETTINGS` is simply unresolvable on that device in any form. What
     * repairs the button is **having a second and third attempt at all** — the old code made
     * exactly one attempt and swallowed the failure, so the tap did nothing. The third form
     * opens a navigable settings screen, from which the user reaches
     * *Special access → Modify system settings* and grants it by hand.
     *
     * The ordering is still defensible and is kept: the data-free form is the documented
     * contract and matches the rest of this codebase, so it costs nothing to try first. But
     * it is not the fix, and this comment used to claim it was.
     *
     * THE ORDER:
     *
     *  1. **The documented form, with no data** — `ACTION_MANAGE_WRITE_SETTINGS`, no URI,
     *     matching AOSP's own `ManageWriteSettings` and `AndroidLauncher.buildIntent`.
     *  2. **The `package:`-scoped form** — where an OEM accepts it, the user lands on ARIA's
     *     row instead of a list.
     *  3. **Plain system settings** — last resort. The user is somewhere navigable rather
     *     than staring at a button that did nothing. Marked [isLastResort] so the caller
     *     reports `OPENED_FALLBACK` instead of claiming the right screen opened.
     */
    fun candidates(
        action: String,
        packageName: String
    ): List<PermissionSettingsIntentSpec> = when (action) {
        // Runtime permissions are granted from the app's own details page, which is
        // reached with a package URI — that one form is the documented contract there,
        // so it is offered with and without the URI for the same reason as above.
        SettingsActions.APPLICATION_DETAILS_SETTINGS -> listOf(
            PermissionSettingsIntentSpec(action, dataUri = packageUri(packageName)),
            PermissionSettingsIntentSpec(action, dataUri = null)
        )

        // Special access. See the ordering note above.
        SettingsActions.MANAGE_WRITE_SETTINGS -> listOf(
            PermissionSettingsIntentSpec(action, dataUri = null),
            PermissionSettingsIntentSpec(action, dataUri = packageUri(packageName)),
            PermissionSettingsIntentSpec(
                SettingsActions.SETTINGS,
                dataUri = null,
                isLastResort = true
            )
        )

        else -> listOf(
            PermissionSettingsIntentSpec(action, dataUri = null),
            PermissionSettingsIntentSpec(
                SettingsActions.SETTINGS,
                dataUri = null,
                isLastResort = true
            )
        )
    }

    private fun packageUri(packageName: String): String = "package:$packageName"
}

/**
 * One `Intent` shape, described Android-free.
 *
 * @param action a `Settings.ACTION_*` value from [SettingsActions].
 * @param dataUri the intent data, or null for none. Kept as a plain `String` (not
 *   `android.net.Uri`) so the type stays testable on the JVM.
 * @param isLastResort true only for the terminal "just open Settings" attempt. Used so the
 *   diagnostic can say the user was dropped somewhere generic rather than at the right
 *   screen — a distinction that matters when reporting a failure honestly.
 */
internal data class PermissionSettingsIntentSpec(
    val action: String,
    val dataUri: String? = null,
    val isLastResort: Boolean = false
)
