package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V1.2 Package 1 — media transport and honest music-search hand-offs.
 *
 * Tests pin the order of transport key pairs, the exact query launch spec, the
 * ActivityNotFound fallback, and wording that reports requests rather than
 * claiming verified playback.
 */
class MediaActionHandlerTest {

    private val launcher = FakeLauncher()
    private val keys = FakeMediaKeyController()
    private val handler = MediaActionHandler(launcher, keys)

    // --- Key dispatch ---------------------------------------------------------

    @Test
    fun `pause dispatches the pause key`() = runTest {
        val result = handler.handle(AssistantCommand.PauseMusic)

        assertEquals(listOf(MediaKey.PAUSE), keys.presses)
        // PHASE A-05: a dispatched key is a hand-off.
        assertEquals(
            ExecutionResult.Success("Sent a pause request to the media app.", Assurance.HANDED_OFF),
            result
        )
    }

    @Test
    fun `resume dispatches the play key`() = runTest {
        val result = handler.handle(AssistantCommand.ResumeMusic)

        assertEquals(listOf(MediaKey.PLAY), keys.presses)
        assertEquals(
            ExecutionResult.Success("Sent a play request to the media app.", Assurance.HANDED_OFF),
            result
        )
    }

    @Test
    fun `next dispatches next then play and reports both requests`() = runTest {
        val result = handler.handle(AssistantCommand.NextTrack)

        assertEquals(listOf(MediaKey.NEXT, MediaKey.PLAY), keys.presses)
        assertEquals(
            ExecutionResult.Success(
                "Sent next-track and play requests to the media app.",
                Assurance.HANDED_OFF
            ),
            result
        )
    }

    @Test
    fun `previous dispatches previous then play and reports both requests`() = runTest {
        val result = handler.handle(AssistantCommand.PreviousTrack)

        assertEquals(listOf(MediaKey.PREVIOUS, MediaKey.PLAY), keys.presses)
        assertEquals(
            ExecutionResult.Success(
                "Sent previous-track and play requests to the media app.",
                Assurance.HANDED_OFF
            ),
            result
        )
    }

    @Test
    fun `play is still dispatched after next dispatch reports failure`() = runTest {
        val deaf = FakeMediaKeyController(accepts = false)

        val result = MediaActionHandler(launcher, deaf).handle(AssistantCommand.NextTrack)

        assertEquals(listOf(MediaKey.NEXT, MediaKey.PLAY), deaf.presses)
        assertEquals(
            ExecutionResult.Failure(ActionMessages.MEDIA_UNAVAILABLE, FailureReason.LAUNCH_FAILED),
            result
        )
    }

    @Test
    fun `the message never claims playback actually paused`() = runTest {
        // ARIA cannot observe a player; the wording must stay at "requested".
        val result = handler.handle(AssistantCommand.PauseMusic)

        assertFalse(result.message.contains("paused", ignoreCase = true))
        assertTrue(result.message.contains("request", ignoreCase = true))
    }

    @Test
    fun `a failed dispatch is reported as a failure`() = runTest {
        val deaf = FakeMediaKeyController(accepts = false)

        val result = MediaActionHandler(launcher, deaf).handle(AssistantCommand.PauseMusic)

        assertEquals(
            ExecutionResult.Failure(ActionMessages.MEDIA_UNAVAILABLE, FailureReason.LAUNCH_FAILED),
            result
        )
    }

    @Test
    fun `transport commands never launch an activity`() = runTest {
        handler.handle(AssistantCommand.PauseMusic)
        handler.handle(AssistantCommand.NextTrack)

        assertTrue("Transport is a key press, not a launch", launcher.launched.isEmpty())
    }

    // --- Play music -----------------------------------------------------------

    @Test
    fun `play query sends media search and uses honest request wording`() = runTest {
        val result = handler.handle(AssistantCommand.PlayMusic("jazz"))

        assertEquals(
            listOf(LaunchSpec.MediaPlayFromSearch("jazz")),
            launcher.launched
        )
        assertEquals(
            ExecutionResult.Success("Asked your music app to play jazz.", Assurance.HANDED_OFF),
            result
        )
        assertFalse("Must not claim verified playback", result.message.startsWith("Playing"))
        assertTrue("Search is a launcher hand-off, not a media key", keys.presses.isEmpty())
    }

    @Test
    fun `a blank play query is a generic play-key request`() = runTest {
        val result = handler.handle(AssistantCommand.PlayMusic(""))

        assertEquals(listOf(MediaKey.PLAY), keys.presses)
        assertTrue(launcher.launched.isEmpty())
        assertEquals(
            ExecutionResult.Success("Sent a play request to the media app.", Assurance.HANDED_OFF),
            result
        )
    }

    @Test
    fun `missing media search activity falls back to opening a music app`() = runTest {
        val missingSearch = FakeLauncher(
            launchOutcomes = mutableListOf(LaunchOutcome.ACTIVITY_NOT_FOUND, LaunchOutcome.ACCEPTED)
        )

        val result = MediaActionHandler(missingSearch, keys)
            .handle(AssistantCommand.PlayMusic("jazz"))

        assertEquals(
            listOf(LaunchSpec.MediaPlayFromSearch("jazz"), LaunchSpec.MusicApp("jazz")),
            missingSearch.launched
        )
        assertEquals(
            ExecutionResult.Success("Opening your music app.", Assurance.HANDED_OFF),
            result
        )
        assertTrue(keys.presses.isEmpty())
    }

    @Test
    fun `missing search and fallback activities is NotSupported`() = runTest {
        val noMusicActivities = FakeLauncher(
            launchOutcomes = mutableListOf(
                LaunchOutcome.ACTIVITY_NOT_FOUND,
                LaunchOutcome.ACTIVITY_NOT_FOUND
            )
        )

        val result = MediaActionHandler(noMusicActivities, keys)
            .handle(AssistantCommand.PlayMusic("jazz"))

        assertEquals(
            listOf(LaunchSpec.MediaPlayFromSearch("jazz"), LaunchSpec.MusicApp("jazz")),
            noMusicActivities.launched
        )
        assertEquals(ExecutionResult.NotSupported(ActionMessages.NO_MUSIC_APP), result)
    }

    @Test
    fun `a denied search request does not trigger the activity-not-found fallback`() = runTest {
        val denied = FakeLauncher(
            launchOutcomes = mutableListOf(LaunchOutcome.DENIED)
        )

        val result = MediaActionHandler(denied, keys).handle(AssistantCommand.PlayMusic("jazz"))

        assertEquals(listOf(LaunchSpec.MediaPlayFromSearch("jazz")), denied.launched)
        assertEquals(
            ExecutionResult.Failure(ActionMessages.MUSIC_SEARCH_BLOCKED, FailureReason.PERMISSION_DENIED),
            result
        )
    }

    // --- The key press pair (pure) -------------------------------------------

    @Test
    fun `a key press is a down and an up with the same keycode`() {
        val events = MediaKeyPresses.eventsFor(MediaKey.PAUSE)

        assertEquals(2, events.size)
        assertEquals(events[0].keyCode, events[1].keyCode)
        assertTrue("DOWN must come first", events[0].isDown)
        assertFalse("UP must follow", events[1].isDown)
    }

    @Test
    fun `each media key maps to its own platform keycode`() {
        val codes = MediaKey.entries.associateWith { MediaKeyPresses.keyCodeFor(it) }

        assertEquals(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, codes[MediaKey.PAUSE])
        assertEquals(android.view.KeyEvent.KEYCODE_MEDIA_PLAY, codes[MediaKey.PLAY])
        assertEquals(android.view.KeyEvent.KEYCODE_MEDIA_NEXT, codes[MediaKey.NEXT])
        assertEquals(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS, codes[MediaKey.PREVIOUS])
        assertEquals("Two keys share a code", 4, codes.values.toSet().size)
        // MEDIA_PLAY_PAUSE would be the lazy shortcut; it must not be used, because
        // "pause" and "resume" are separate spoken intents.
        assertEquals(
            "Toggle key must not be used",
            false,
            codes.values.contains(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        )
    }
}
