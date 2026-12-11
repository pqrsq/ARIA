package com.example.aria.ui

import com.example.aria.actions.SettingsActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The WRITE_SETTINGS "Open settings" button.
 *
 * WHY THIS FILE IS THE POINT OF THE FIX: the button was dead on a Samsung SM-A566B
 * (Android 17) for a whole release cycle, and every test in the suite still passed. The
 * existing coverage asserted only that the button was **displayed** — `StatusCardTest` even
 * passes `onOpenSettings = {}`, so a tap could not be observed at all. Nothing asserted what
 * the tap was supposed to open.
 *
 * The launch used to build an `android.content.Intent` inside a Compose lambda, which cannot
 * be executed on the JVM (no Robolectric here). The decision now returns values
 * ([PermissionSettingsIntentSpec]) and the opening step is injected, so both halves are
 * testable:
 *
 *  1. [PermissionSettingsIntentTest] — which intents are offered, and in what order.
 *  2. [PermissionSettingsLaunchTest] — what happens when a device refuses them.
 *
 * See docs/FINDING-WRITE-SETTINGS-ACTION.md. This bug is unrelated to A-06.
 */
class PermissionSettingsIntentTest {

    private val pkg = "com.example.aria"

    // ── the documented form is offered FIRST ─────────────────────────────────

    @Test
    fun `WRITE_SETTINGS offers the undocumented-free form first`() {
        // THE REGRESSION PIN. The old code offered ONLY `Intent(action, package:…)`.
        // The documented contract for ACTION_MANAGE_WRITE_SETTINGS carries no data, and
        // every other settings screen in this app is built that way, so a device with a
        // strict resolver had nothing it recognised to open.
        val candidates = PermissionSettingsIntent.candidates(
            SettingsActions.MANAGE_WRITE_SETTINGS, pkg
        )

        val first = candidates.first()
        assertEquals(SettingsActions.MANAGE_WRITE_SETTINGS, first.action)
        assertNull(
            "the primary form must carry NO data URI",
            first.dataUri
        )
        assertFalse("the primary form is not a last resort", first.isLastResort)
    }

    @Test
    fun `WRITE_SETTINGS still offers the package-scoped form as a second attempt`() {
        // Kept, not deleted: on devices that DO accept it, the package form lands the
        // user directly on ARIA's row rather than a list. It is demoted, not removed.
        val candidates = PermissionSettingsIntent.candidates(
            SettingsActions.MANAGE_WRITE_SETTINGS, pkg
        )

        val scoped = candidates[1]
        assertEquals(SettingsActions.MANAGE_WRITE_SETTINGS, scoped.action)
        assertEquals("package:$pkg", scoped.dataUri)
    }

    @Test
    fun `WRITE_SETTINGS falls back to plain settings last`() {
        // A user dropped on generic Settings can still navigate; a user staring at a button
        // that did nothing cannot. The last resort is deliberately marked so the caller can
        // report it honestly instead of claiming the right screen opened.
        val last = PermissionSettingsIntent.candidates(
            SettingsActions.MANAGE_WRITE_SETTINGS, pkg
        ).last()

        assertEquals(SettingsActions.SETTINGS, last.action)
        assertNull(last.dataUri)
        assertTrue("must be marked as the generic fallback", last.isLastResort)
    }

    @Test
    fun `the WRITE_SETTINGS chain is ordered most-specific to least`() {
        val actions = PermissionSettingsIntent.candidates(
            SettingsActions.MANAGE_WRITE_SETTINGS, pkg
        )

        assertEquals(3, actions.size)
        // Exactly one last-resort entry, and it is the final one — a fallback in the middle
        // would abandon the correct screen too early.
        assertEquals(1, actions.count { it.isLastResort })
        assertTrue(actions.last().isLastResort)
    }

    // ── application details keeps its documented form ────────────────────────

    @Test
    fun `APPLICATION_DETAILS offers the package form first`() {
        // This action's documented contract DOES take a package URI, so it stays first —
        // the fix is to offer the right form first per action, not to drop data globally.
        val first = PermissionSettingsIntent.candidates(
            SettingsActions.APPLICATION_DETAILS_SETTINGS, pkg
        ).first()

        assertEquals(SettingsActions.APPLICATION_DETAILS_SETTINGS, first.action)
        assertEquals("package:$pkg", first.dataUri)
    }

    @Test
    fun `APPLICATION_DETAILS also offers a data-free retry`() {
        val second = PermissionSettingsIntent.candidates(
            SettingsActions.APPLICATION_DETAILS_SETTINGS, pkg
        )[1]

        assertEquals(SettingsActions.APPLICATION_DETAILS_SETTINGS, second.action)
        assertNull(second.dataUri)
    }

    // ── unknown / other actions still behave ─────────────────────────────────

    @Test
    fun `an unlisted action still gets a generic fallback rather than nothing`() {
        // DND access goes through this same button. A future action added without touching
        // this file must not become a silent dead button.
        val candidates = PermissionSettingsIntent.candidates(
            SettingsActions.NOTIFICATION_POLICY_ACCESS, pkg
        )

        assertEquals(SettingsActions.NOTIFICATION_POLICY_ACCESS, candidates.first().action)
        assertNull("no data for an unlisted action", candidates.first().dataUri)
        assertEquals(SettingsActions.SETTINGS, candidates.last().action)
        assertTrue(candidates.last().isLastResort)
    }

    @Test
    fun `every candidate for an action is non-empty and preserves the requested action`() {
        // Cheap invariant, catches a refactor that returns an empty list — which would be a
        // different flavour of the same dead button.
        listOf(
            SettingsActions.MANAGE_WRITE_SETTINGS,
            SettingsActions.APPLICATION_DETAILS_SETTINGS,
            SettingsActions.NOTIFICATION_POLICY_ACCESS
        ).forEach { action ->
            val candidates = PermissionSettingsIntent.candidates(action, pkg)
            assertTrue("$action must offer at least one form", candidates.isNotEmpty())
            assertEquals("the first attempt keeps the requested action", action, candidates.first().action)
        }
    }
}
