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
     * THE ORDER IS THE FIX:
     *
     *  1. **The documented form, with no data.** `Settings.ACTION_MANAGE_WRITE_SETTINGS`
     *     with no URI, matching AOSP's own `ManageWriteSettings` and the rest of this
     *     codebase (`AndroidLauncher.buildIntent` builds `LaunchSpec.SettingsScreen` with no
     *     data). The old code offered ONLY the data-bearing form below, which is not the
     *     documented contract.
     *  2. **The `package:`-scoped form.** Some OEM settings apps do accept it, and on such a
     *     device it lands the user directly on ARIA's row instead of a list. Worth offering
     *     — but only after the documented form, not instead of it.
     *  3. **Plain system settings.** Last resort: the user is at least somewhere navigable
     *     rather than staring at a button that did nothing.
     *
     * A list is also what makes the failure *visible*: the launcher can report which forms
     * it tried when all of them fail, instead of returning silently.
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
