package com.example.aria.ui

import com.example.aria.actions.SettingsActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the "Open settings" tap actually does when a device refuses an intent form.
 *
 * THE DEVICE BEING SIMULATED: a Samsung SM-A566B on Android 17 that did not resolve
 * `ACTION_MANAGE_WRITE_SETTINGS` carrying `package:com.example.aria`. The old code offered
 * only that form and swallowed the resulting `ActivityNotFoundException`, so the tap
 * produced nothing at all and reported nothing.
 *
 * NO ANDROID TYPES APPEAR IN THIS FILE, and that is deliberate. `android.content.Intent` is
 * a stub under `unitTests.isReturnDefaultValues = true`: its `action` would read back null, so
 * a test asserting it would fail for a reason unrelated to the code. The launcher's seam takes
 * a [PermissionSettingsIntentSpec] instead, and production converts it to a real `Intent` in
 * exactly one place.
 *
 * See docs/FINDING-WRITE-SETTINGS-ACTION.md. Unrelated to A-06.
 */
class PermissionSettingsLaunchTest {

    private val pkg = "com.example.aria"

    /** Refuses a form by throwing; null means "this device accepted it". */
    private fun opener(
        attempted: MutableList<PermissionSettingsIntentSpec>,
        refuse: (PermissionSettingsIntentSpec) -> RuntimeException? = { null }
    ): (PermissionSettingsIntentSpec) -> Unit = { spec ->
        attempted += spec
        refuse(spec)?.let { throw it }
    }

    private fun launcher(
        open: (PermissionSettingsIntentSpec) -> Unit,
        logs: MutableList<String> = mutableListOf(),
        debug: Boolean = true
    ) = PermissionSettingsLauncher(
        open = open,
        isDebugBuild = debug,
        log = { _, message -> logs += message }
    )

    private fun activityNotFound(why: String) = android.content.ActivityNotFoundException(why)

    // ── the primary contract works ───────────────────────────────────────────

    @Test
    fun `a device that accepts the documented form opens it on the first attempt`() {
        val attempted = mutableListOf<PermissionSettingsIntentSpec>()

        val outcome = launcher(opener(attempted))
            .launch(SettingsActions.MANAGE_WRITE_SETTINGS, pkg)

        assertEquals(PermissionSettingsLauncher.Outcome.OPENED_PRECISE, outcome)
        assertEquals("exactly one attempt", 1, attempted.size)
        assertEquals(
            "the data-free documented form",
            PermissionSettingsIntentSpec(SettingsActions.MANAGE_WRITE_SETTINGS, dataUri = null),
            attempted.single()
        )
    }

    // ── THE BUG: a strict resolver ───────────────────────────────────────────

    @Test
    fun `a strict resolver that refuses data URIs still opens a settings screen`() {
        // The reported device behaviour: the package-scoped form is refused. Under the old
        // code the tap died there. Now the FIRST form is data-free, so it succeeds.
        val attempted = mutableListOf<PermissionSettingsIntentSpec>()

        val outcome = launcher(
            opener(attempted) { spec ->
                if (spec.dataUri != null) activityNotFound("strict resolver refused data") else null
            }
        ).launch(SettingsActions.MANAGE_WRITE_SETTINGS, pkg)

        assertEquals(PermissionSettingsLauncher.Outcome.OPENED_PRECISE, outcome)
        assertEquals("one attempt", 1, attempted.size)
        assertNull("and it carried no data", attempted.single().dataUri)
    }

    @Test
    fun `if the documented form is refused the package form is tried next`() {
        // The opposite device: rejects data-free, wants the scoped form. A fallback chain
        // that only works in one direction is not a fallback.
        val attempted = mutableListOf<PermissionSettingsIntentSpec>()

        val outcome = launcher(
            opener(attempted) { spec ->
                if (spec.dataUri == null) activityNotFound("data-free refused") else null
            }
        ).launch(SettingsActions.MANAGE_WRITE_SETTINGS, pkg)

        assertEquals(PermissionSettingsLauncher.Outcome.OPENED_FALLBACK, outcome)
        assertEquals(2, attempted.size)
        assertEquals("package:$pkg", attempted[1].dataUri)
    }

    @Test
    fun `all three forms are tried in order when every one is refused`() {
        val attempted = mutableListOf<PermissionSettingsIntentSpec>()
        val logs = mutableListOf<String>()

        val outcome = launcher(
            opener(attempted) { activityNotFound("nothing resolves") },
            logs
        ).launch(SettingsActions.MANAGE_WRITE_SETTINGS, pkg)

        assertEquals(PermissionSettingsLauncher.Outcome.OPENED_NOTHING, outcome)
        assertEquals("all three attempted", 3, attempted.size)
        assertEquals(
            listOf(
                SettingsActions.MANAGE_WRITE_SETTINGS to null,
                SettingsActions.MANAGE_WRITE_SETTINGS to "package:$pkg",
                SettingsActions.SETTINGS to null
            ),
            attempted.map { it.action to it.dataUri }
        )
        assertTrue(
            "the exhausted chain is logged, not swallowed: $logs",
            logs.any { it.startsWith("EXHAUSTED") }
        )
        assertEquals("one MISS per form", 3, logs.count { it.startsWith("MISS") })
    }

    @Test
    fun `the generic fallback is reported as a fallback, not as success`() {
        // Honesty: landing on generic Settings because nothing else resolved must not be
        // reported as "the right screen opened".
        val outcome = launcher(
            opener(mutableListOf()) { spec ->
                if (spec.action != SettingsActions.SETTINGS) {
                    activityNotFound("only generic works")
                } else null
            }
        ).launch(SettingsActions.MANAGE_WRITE_SETTINGS, pkg)

        assertEquals(PermissionSettingsLauncher.Outcome.OPENED_FALLBACK, outcome)
    }

    @Test
    fun `nothing resolvable reports OPENED_NOTHING so the card stays`() {
        val attempted = mutableListOf<PermissionSettingsIntentSpec>()

        val outcome = launcher(
            opener(attempted) { activityNotFound("no settings app") }
        ).launch(SettingsActions.MANAGE_WRITE_SETTINGS, pkg)

        assertEquals(PermissionSettingsLauncher.Outcome.OPENED_NOTHING, outcome)
        assertEquals(3, attempted.size)
    }

    // ── no silent failure ────────────────────────────────────────────────────

    @Test
    fun `a SecurityException stops the chain instead of retrying the same settings app`() {
        // Every form goes to the same settings app, so a vendor block ends the attempt.
        val attempted = mutableListOf<PermissionSettingsIntentSpec>()
        val logs = mutableListOf<String>()

        val outcome = launcher(
            opener(attempted) { SecurityException("vendor blocked") },
            logs
        ).launch(SettingsActions.MANAGE_WRITE_SETTINGS, pkg)

        assertEquals(PermissionSettingsLauncher.Outcome.OPENED_NOTHING, outcome)
        assertEquals("stopped at the first refusal", 1, attempted.size)
        assertEquals(1, logs.size)
        assertTrue("logged as blocked: $logs", logs.single().startsWith("BLOCKED"))
    }

    @Test
    fun `every attempt is logged when the build is debuggable`() {
        val logs = mutableListOf<String>()

        launcher(
            opener(mutableListOf()) { activityNotFound("nope") },
            logs,
            debug = true
        ).launch(SettingsActions.MANAGE_WRITE_SETTINGS, pkg)

        // The information that was missing when this bug was reported.
        assertTrue("three misses + exhausted: $logs", logs.size >= 4)
        assertTrue(logs.all { it.isNotBlank() })
        assertTrue(
            "a successful-open line is what proves which form worked",
            logs.none { it.startsWith("OPENED") }
        )
    }

    @Test
    fun `nothing is logged in a release build`() {
        // Same rule A-08/A-11 apply to recogniser diagnostics: compiled in, silent in
        // release, so no settings navigation leaks into a shipped build's logcat.
        val logs = mutableListOf<String>()

        launcher(
            opener(mutableListOf()) { activityNotFound("nope") },
            logs,
            debug = false
        ).launch(SettingsActions.MANAGE_WRITE_SETTINGS, pkg)

        assertTrue("release build logs nothing: $logs", logs.isEmpty())
    }

    // ── what the tap actually produces ───────────────────────────────────────

    @Test
    fun `the tap produces the expected action and no data for the primary form`() {
        // The explicit requirement: assert what the tap produces, not merely that a tap
        // happened. This is the assertion whose absence let the bug ship.
        val attempted = mutableListOf<PermissionSettingsIntentSpec>()

        launcher(opener(attempted)).launch(SettingsActions.MANAGE_WRITE_SETTINGS, pkg)

        val spec = attempted.single()
        assertEquals(SettingsActions.MANAGE_WRITE_SETTINGS, spec.action)
        assertNull("the documented form carries no URI", spec.dataUri)
        assertTrue("and is not a last resort", !spec.isLastResort)
    }

    @Test
    fun `the application details intent keeps its package scoping`() {
        val attempted = mutableListOf<PermissionSettingsIntentSpec>()

        launcher(opener(attempted)).launch(SettingsActions.APPLICATION_DETAILS_SETTINGS, pkg)

        assertEquals(
            PermissionSettingsIntentSpec(
                SettingsActions.APPLICATION_DETAILS_SETTINGS,
                dataUri = "package:$pkg"
            ),
            attempted.single()
        )
    }

    @Test
    fun `an unlisted action opens on the first attempt rather than being dead`() {
        // DND access uses this same button. Fallbacks exist for unlisted actions too.
        val attempted = mutableListOf<PermissionSettingsIntentSpec>()

        val outcome = launcher(opener(attempted))
            .launch(SettingsActions.NOTIFICATION_POLICY_ACCESS, pkg)

        assertEquals(PermissionSettingsLauncher.Outcome.OPENED_PRECISE, outcome)
        assertEquals(SettingsActions.NOTIFICATION_POLICY_ACCESS, attempted.single().action)
    }
}
