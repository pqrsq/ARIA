package com.example.aria.actions

import com.example.aria.command.AssistantCommand

/**
 * V1.2 music behavior through public launcher and media-key ports only.
 *
 * A play-from-search activity is a request to another app, not proof of playback.
 * Transport keys are also unverified dispatches: ARIA has no listener and does
 * not inspect media-session state. Wording therefore reports only the request or
 * hand-off that ARIA sent.
 */
class MediaActionHandler(
    private val launcher: Launcher,
    private val mediaKeys: MediaKeyController
) {

    suspend fun handle(command: AssistantCommand): ExecutionResult = when (command) {
        is AssistantCommand.PlayMusic -> playQuery(command.query)
        is AssistantCommand.PauseMusic -> press(MediaKey.PAUSE, "pause")
        is AssistantCommand.ResumeMusic -> press(MediaKey.PLAY, "play")
        is AssistantCommand.NextTrack -> pressThenPlay(
            MediaKey.NEXT,
            ActionMessages.MEDIA_NEXT_AND_PLAY_REQUEST
        )
        is AssistantCommand.PreviousTrack -> pressThenPlay(
            MediaKey.PREVIOUS,
            ActionMessages.MEDIA_PREVIOUS_AND_PLAY_REQUEST
        )
        else -> ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
    }

    /** Empty query remains the generic PLAY request represented by this model. */
    private suspend fun playQuery(query: String): ExecutionResult {
        if (query.isBlank()) return press(MediaKey.PLAY, "play")

        return when (launcher.launch(LaunchSpec.MediaPlayFromSearch(query))) {
            LaunchOutcome.ACCEPTED ->
                ExecutionResult.Success(ActionMessages.musicSearchRequest(query), Assurance.HANDED_OFF)

            LaunchOutcome.ACTIVITY_NOT_FOUND -> openMusicAppFallback(query)

            LaunchOutcome.DENIED ->
                ExecutionResult.Failure(
                    ActionMessages.MUSIC_SEARCH_BLOCKED,
                    FailureReason.PERMISSION_DENIED
                )
        }
    }

    /** Existing generic app-open fallback, used only when no search activity exists. */
    private suspend fun openMusicAppFallback(query: String): ExecutionResult =
        when (launcher.launch(LaunchSpec.MusicApp(query))) {
            LaunchOutcome.ACCEPTED ->
                ExecutionResult.Success(ActionMessages.OPENING_MUSIC_APP, Assurance.HANDED_OFF)
            LaunchOutcome.ACTIVITY_NOT_FOUND -> ExecutionResult.NotSupported(ActionMessages.NO_MUSIC_APP)
            LaunchOutcome.DENIED -> ExecutionResult.Failure(
                ActionMessages.MUSIC_APP_BLOCKED,
                FailureReason.PERMISSION_DENIED
            )
        }

    /** Dispatch both key pairs in order; attempt PLAY even if the first dispatch fails. */
    private fun pressThenPlay(first: MediaKey, successMessage: String): ExecutionResult {
        val firstSent = mediaKeys.press(first)
        val playSent = mediaKeys.press(MediaKey.PLAY)
        return if (firstSent && playSent) {
            ExecutionResult.Success(successMessage, Assurance.HANDED_OFF)
        } else {
            ExecutionResult.Failure(ActionMessages.MEDIA_UNAVAILABLE, FailureReason.LAUNCH_FAILED)
        }
    }

    private fun press(key: MediaKey, spokenName: String): ExecutionResult {
        val dispatched = mediaKeys.press(key)
        return if (dispatched) {
            // PHASE A-05: a dispatched media key is a hand-off. ARIA has no
            // media-session listener, so "sent" is the strongest true claim.
            ExecutionResult.Success(
                "Sent a $spokenName request to the media app.",
                Assurance.HANDED_OFF
            )
        } else {
            ExecutionResult.Failure(ActionMessages.MEDIA_UNAVAILABLE, FailureReason.LAUNCH_FAILED)
        }
    }
}
