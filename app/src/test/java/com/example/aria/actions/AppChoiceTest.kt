package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PHASE A-09 — an ambiguous installed-app name must never be silently selected.
 *
 * ── THE DEFECT THIS PINS ────────────────────────────────────────────────────
 * `AppNameMatcher.bestMatch()` always returned ONE app: within the winning tier it
 * took the shortest label and broke ties by package name. So with Chrome and
 * Chrome Beta installed, "open chrome" — or a truncated transcript of "YouTube
 * Music" reduced to "you" — launched a specific app that the user never chose, and
 * the card said SENT as if it were the obvious answer.
 *
 * ── THE POLICY THESE TESTS ENFORCE (precision over recall) ──────────────────
 *  - an EXACT label match launches, unchanged from Phase 6,
 *  - a non-exact tier with exactly ONE candidate launches, unchanged,
 *  - a non-exact tier with TWO OR MORE candidates launches NOTHING and returns
 *    [ExecutionResult.NeedsChoice] with a deterministically ranked, capped list,
 *  - no match stays the unchanged `APP_NOT_FOUND` failure,
 *  - tiers are never compared with each other: the winning tier is the first
 *    non-empty one, exactly as before.
 */
class AppChoiceTest {

    private val chrome = AppEntry("com.android.chrome", "Chrome")
    private val chromeBeta = AppEntry("com.chrome.beta", "Chrome Beta")
    private val youtube = AppEntry("com.google.android.youtube", "YouTube")
    private val youtubeMusic = AppEntry("com.google.android.apps.youtube.music", "YouTube Music")
    private val maps = AppEntry("com.google.android.apps.maps", "Maps")

    private val launcher = FakeLauncher()

    private fun handler(vararg entries: AppEntry) =
        AppActionHandler(FakeInstalledAppsProvider(entries.toList()), launcher)

    // ── 1 — an exact match is not a question, even with similar apps installed ──

    @Test
    fun `an exact label launches directly even when a similar app is installed`() = runTest {
        val result = handler(chrome, chromeBeta).handle(AssistantCommand.OpenApp("Chrome"))

        assertEquals(
            ExecutionResult.Success("Opening Chrome.", Assurance.HANDED_OFF),
            result
        )
        assertEquals(listOf(LaunchSpec.AppPackage("com.android.chrome")), launcher.launched)
    }

    @Test
    fun `an exact label wins over a longer prefix match instead of asking`() = runTest {
        // "YouTube" is exact for one app and a prefix of another. The exact tier
        // wins, so there is nothing to ask about.
        val result = handler(youtube, youtubeMusic).handle(AssistantCommand.OpenApp("youtube"))

        assertEquals(
            ExecutionResult.Success("Opening YouTube.", Assurance.HANDED_OFF),
            result
        )
        assertEquals(listOf(LaunchSpec.AppPackage("com.google.android.youtube")), launcher.launched)
    }

    // ── 2 — prefix tier with 2+ candidates: ask, do not launch ─────────────────

    @Test
    fun `a prefix tier with two candidates asks instead of launching`() = runTest {
        val result = handler(chrome, chromeBeta).handle(AssistantCommand.OpenApp("chro"))

        assertTrue("no app may be launched: $result", launcher.launched.isEmpty())
        val choice = result as ExecutionResult.NeedsChoice
        assertFalse("a question is not a success", choice.isSuccess)
        assertEquals("chro", choice.spokenName)
        assertEquals(0, choice.remainingCount)
        assertEquals(
            listOf(
                AppChoice("com.android.chrome", "Chrome"),
                AppChoice("com.chrome.beta", "Chrome Beta")
            ),
            choice.options
        )
        // A sentence, not a claim that something happened.
        assertEquals(
            "Several apps match \"chro\". Say 1 to 2, or the app's name.",
            choice.message
        )
    }

    @Test
    fun `options are ranked deterministically regardless of the provider's order`() = runTest {
        // WHY THIS MATTERS: `PackageManager` returns activities in an order the app
        // does not control, and the NUMBER the user says must not depend on it.
        val orderings = listOf(
            listOf(chromeBeta, chrome),
            listOf(chrome, chromeBeta)
        )

        orderings.forEach { entries ->
            val result = AppActionHandler(
                FakeInstalledAppsProvider(entries),
                FakeLauncher()
            ).handle(AssistantCommand.OpenApp("chro"))

            val choice = result as ExecutionResult.NeedsChoice
            assertEquals(
                "same apps, same order, whatever PackageManager said",
                listOf("Chrome", "Chrome Beta"),
                choice.options.map { it.label }
            )
        }
    }

    @Test
    fun `the same label from two packages stays deterministic and is asked about`() = runTest {
        val sameA = AppEntry("com.a.same", "Same")
        val sameZ = AppEntry("com.z.same", "Same")

        val choice = AppActionHandler(
            FakeInstalledAppsProvider(listOf(sameZ, sameA)),
            FakeLauncher()
        ).handle(AssistantCommand.OpenApp("sam")) as ExecutionResult.NeedsChoice

        // Identical labels are ordered by package name, so the numbering is stable
        // even though the two rows read the same.
        assertEquals(listOf("com.a.same", "com.z.same"), choice.options.map { it.packageName })
    }

    // ── 3 — contains tier with 2+ candidates: ask ──────────────────────────────

    @Test
    fun `a contains tier with two candidates asks instead of launching`() = runTest {
        val result = handler(youtube, youtubeMusic).handle(AssistantCommand.OpenApp("you"))

        assertTrue("no app may be launched: $result", launcher.launched.isEmpty())
        val choice = result as ExecutionResult.NeedsChoice
        assertEquals(
            listOf("YouTube", "YouTube Music"),
            choice.options.map { it.label }
        )
    }

    @Test
    fun `an exact match is ranked above every non-exact candidate`() {
        // With Chrome, Chrome Beta and Chrome Dev installed, the exact one is the
        // answer; the other two are a *different question* that nobody asked.
        val exact = AppNameMatcher.resolve("chrome", listOf(chromeBeta, chrome, maps))

        assertEquals(AppResolution.Exact(chrome), exact)
    }

    @Test
    fun `a prefix tier is ranked by label length and then by package name`() {
        val longLabel = AppEntry("com.aa", "Chrome Beta Nightly")
        val shortA = AppEntry("com.zz", "Chrome Beta")
        val shortB = AppEntry("com.aa.beta", "Chrome Beta")

        val ranked = AppNameMatcher.resolve("chrome", listOf(longLabel, shortA, shortB))

        // Equal labels → package name decides, so the numbering is stable.
        assertEquals(
            AppResolution.Ambiguous(listOf(shortB, shortA, longLabel)),
            ranked
        )
        // Shuffling the input must not move an option, or "say 2" could pick a
        // different app than the one the user saw in position 2.
        assertEquals(ranked, AppNameMatcher.resolve("chrome", listOf(shortA, longLabel, shortB)))
    }

    @Test
    fun `only the winning tier is asked about, never a mix of tiers`() = runTest {
        // "map" is a prefix of "Maps Beta" and a *contains* match of "Google Maps".
        // The prefix tier wins, so the question offers only the prefix candidate —
        // the same "first non-empty tier" rule Phase 6 had.
        val result = handler(
            AppEntry("com.beta", "Maps Beta"),
            AppEntry("com.google.maps", "Google Maps")
        ).handle(AssistantCommand.OpenApp("map"))

        // One candidate in the winning tier: still a direct launch, no question.
        assertEquals(listOf(LaunchSpec.AppPackage("com.beta")), launcher.launched)
        assertTrue("$result", result is ExecutionResult.Success)
    }

    // ── 4 — a single non-exact candidate launches (no regression) ──────────────

    @Test
    fun `a single non-exact candidate still launches without asking`() = runTest {
        val result = handler(maps, chrome).handle(AssistantCommand.OpenApp("ap"))

        assertEquals(
            ExecutionResult.Success("Opening Maps.", Assurance.HANDED_OFF),
            result
        )
        assertEquals(listOf(LaunchSpec.AppPackage("com.google.android.apps.maps")), launcher.launched)
    }

    // ── 5 — no candidate stays APP_NOT_FOUND (no regression) ───────────────────

    @Test
    fun `no candidate at all is the unchanged not-found failure`() = runTest {
        val result = handler(chrome, chromeBeta).handle(AssistantCommand.OpenApp("Photoshop"))

        assertEquals(
            ExecutionResult.Failure(
                "Could not find an app named \"Photoshop\".",
                FailureReason.APP_NOT_FOUND
            ),
            result
        )
        assertTrue(launcher.launched.isEmpty())
    }

    @Test
    fun `a blank name never becomes a question about every app`() = runTest {
        val result = handler(chrome, chromeBeta).handle(AssistantCommand.OpenApp("   "))

        assertEquals(FailureReason.APP_NOT_FOUND, (result as ExecutionResult.Failure).reason)
        assertTrue("nothing may be offered or launched", launcher.launched.isEmpty())
    }

    // ── the caps and the count ────────────────────────────────────────────────

    @Test
    fun `a long tier is capped at three options and says how many more exist`() = runTest {
        val entries = (1..5).map { AppEntry("com.app$it", "Browser $it") }

        val choice = AppActionHandler(FakeInstalledAppsProvider(entries), FakeLauncher())
            .handle(AssistantCommand.OpenApp("browser")) as ExecutionResult.NeedsChoice

        assertEquals(3, choice.options.size)
        assertEquals(3, choice.choicesOffered)
        assertEquals("two further matches are counted, never hidden", 2, choice.remainingCount)
        assertEquals(
            "Several apps match \"browser\" and 2 more. Say 1 to 3, or the app's name.",
            choice.message
        )
        // Ranked by the tier's own rule: shortest label first, then package name.
        assertEquals(listOf("Browser 1", "Browser 2", "Browser 3"), choice.options.map { it.label })
    }

    @Test
    fun `a single remaining candidate is counted in the singular`() = runTest {
        val entries = (1..4).map { AppEntry("com.app$it", "Browser $it") }

        val choice = AppActionHandler(FakeInstalledAppsProvider(entries), FakeLauncher())
            .handle(AssistantCommand.OpenApp("browser")) as ExecutionResult.NeedsChoice

        assertEquals(1, choice.remainingCount)
        assertTrue("$choice", choice.message.contains("and 1 more"))
    }

    // ── determinism of the pure API ──────────────────────────────────────────

    @Test
    fun `resolve is deterministic for a shuffled candidate list`() {
        val candidates = listOf(
            AppEntry("com.zz", "Notes"),
            AppEntry("com.aa", "Notepad"),
            AppEntry("com.mm", "Note Taker")
        )

        // Ranked by label length first, so "Notes" (5) leads "Notepad" (7) and
        // "Note Taker" (10) — not by the order the provider returned.
        val expected = AppResolution.Ambiguous(
            listOf(
                AppEntry("com.zz", "Notes"),
                AppEntry("com.aa", "Notepad"),
                AppEntry("com.mm", "Note Taker")
            )
        )

        assertEquals(expected, AppNameMatcher.resolve("note", candidates))
        assertEquals(expected, AppNameMatcher.resolve("note", candidates.reversed()))
    }

    @Test
    fun `resolve distinguishes exact, unique, ambiguous and none`() {
        val candidates = listOf(chrome, chromeBeta, maps)

        assertEquals(AppResolution.Exact(chrome), AppNameMatcher.resolve("CHROME ", candidates))
        assertEquals(AppResolution.Unique(maps), AppNameMatcher.resolve("map", candidates))
        assertEquals(
            AppResolution.Ambiguous(listOf(chrome, chromeBeta)),
            AppNameMatcher.resolve("chr", candidates)
        )
        assertEquals(AppResolution.None, AppNameMatcher.resolve("spotify", candidates))
    }

    // ── the wording of a chosen launch ────────────────────────────────────────

    @Test
    fun `a choice for an exactly-named app says the same thing an exact match says`() = runTest {
        // A-09 must not introduce a second way of describing a launch: the sentence
        // and the assurance are the ones Phase 6/A-05 already pinned.
        val apps = FakeInstalledAppsProvider(listOf(chrome))

        val chosen = AppActionHandler(apps, launcher)
            .resolveChoice(AppChoice("com.android.chrome", "Chrome"), "chrome")

        assertEquals(
            AppActionHandler(apps, FakeLauncher()).handle(AssistantCommand.OpenApp("Chrome")),
            chosen
        )
        assertEquals("Opening Chrome.", chosen.message)
        assertEquals(Assurance.HANDED_OFF, (chosen as ExecutionResult.Success).assurance)
    }

    // ── selecting by number / by the chosen package ──────────────────────────

    @Test
    fun `the chosen package is launched, not the top-ranked one`() = runTest {
        val result = handler(chrome, chromeBeta)
            .resolveChoice(AppChoice("com.chrome.beta", "Chrome Beta"), "chro")

        assertEquals(
            ExecutionResult.Success("Opening Chrome Beta.", Assurance.HANDED_OFF),
            result
        )
        assertEquals(listOf(LaunchSpec.AppPackage("com.chrome.beta")), launcher.launched)
    }

    @Test
    fun `the label comes from the current installed list, not from the prompt`() = runTest {
        // A renamed or updated app must be described as it is NOW.
        val renamed = AppActionHandler(
            FakeInstalledAppsProvider(listOf(AppEntry("com.chrome.beta", "Chrome Beta 2"))),
            launcher
        )

        val result = renamed.resolveChoice(AppChoice("com.chrome.beta", "Chrome Beta"), "chro")

        assertEquals("Opening Chrome Beta 2.", result.message)
    }

    @Test
    fun `an app uninstalled inside the window fails honestly instead of launching`() = runTest {
        val onlyChrome = handler(chrome)

        val result = onlyChrome.resolveChoice(AppChoice("com.chrome.beta", "Chrome Beta"), "chro")

        assertEquals(
            ExecutionResult.Failure(
                "Could not find an app named \"chro\".",
                FailureReason.APP_NOT_FOUND
            ),
            result
        )
        assertTrue("nothing may be launched", launcher.launched.isEmpty())
    }

    @Test
    fun `a chosen app whose launch is refused is a failure, not a hedged success`() = runTest {
        val blocked = AppActionHandler(
            FakeInstalledAppsProvider(listOf(chrome)),
            FakeLauncher(accepts = false)
        )

        val result = blocked.resolveChoice(AppChoice("com.android.chrome", "Chrome"), "chro")

        assertEquals(FailureReason.LAUNCH_FAILED, (result as ExecutionResult.Failure).reason)
        assertFalse(result.isSuccess)
    }
}
