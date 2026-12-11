package com.example.aria.ui

import com.example.aria.MainDispatcherRule
import com.example.aria.actions.ActionMessages
import com.example.aria.actions.AppChoice
import com.example.aria.actions.Assurance
import com.example.aria.actions.ExecutionResult
import com.example.aria.actions.FakeActionExecutor
import com.example.aria.command.AssistantCommand
import com.example.aria.command.CommandParser
import com.example.aria.command.RuleBasedCommandParser
import com.example.aria.history.FakeHistoryStore
import com.example.aria.permissions.MicrophonePermissionChecker
import com.example.aria.voice.FakeSpeechRecognizerManager
import com.example.aria.voice.FakeTextToSpeechManager
import com.example.aria.voice.SpeechError
import com.example.aria.voice.SpeakPriority
import com.example.aria.voice.SpeechEvent
import com.example.aria.voice.TtsError
import com.example.aria.voice.TtsEvent
import com.example.aria.voice.TtsMessages
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * PHASE A-11 — barge in when listening BEGINS, not when the command ends.
 *
 * WHAT WAS WRONG: TTS was silenced only inside `runCommand`, i.e. after a final
 * transcript arrived. The user therefore spoke an entire sentence with ARIA's
 * previous reply playing over it. That audio masks the user's words and degrades
 * recognition — a plausible contributor to the owner-reported A56 problems.
 *
 * WHAT THESE TESTS PIN (one per acceptance criterion):
 *  A. the order is permission → stop → publish LISTENING → start recogniser,
 *  B. an enabled acknowledgement is spoken AFTER the stop, still with REPLACE,
 *     and the turn counter is unchanged,
 *  C. a pending call/SMS gate and a pending A-09 question SURVIVE the tap — same
 *     object, same id, timeout job intact, no row written by the tap,
 *  D. late id-bearing and id-less callbacks from the stopped utterance cannot
 *     repaint or settle the LISTENING card; the id-less contract is NOT tightened,
 *  F. typed input never starts a microphone and keeps its own barge-in,
 *  plus: missing permission stops nothing, and a dead/muted engine still listens.
 *
 * The real parser runs; the executor, recogniser and TTS engine are fakes. Both
 * fakes share ONE call log, so "before" is asserted as a sequence rather than
 * inferred from two independent counters.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModelBargeInTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val dispatcher = UnconfinedTestDispatcher()

    private val speech = FakeSpeechRecognizerManager()
    private val tts = FakeTextToSpeechManager()
    private val executor = FakeActionExecutor()
    private val parser: CommandParser = RuleBasedCommandParser()

    /** Ordered log shared by both fakes (see FakeTextToSpeechManager.callLog). */
    private val calls = mutableListOf<String>()

    private val callGate = ExecutionResult.NeedsConfirmation(
        message = ActionMessages.callConfirmationPrompt("Alex Rivera", "5550100"),
        contactName = "Alex Rivera",
        phoneNumber = "5550100",
        smsText = null
    )

    private val appChoiceOptions = listOf(
        AppChoice("com.chrome.beta", "Chrome Beta"),
        AppChoice("com.chrome.dev", "Chrome Dev")
    )

    private val ambiguity = ExecutionResult.NeedsChoice(
        message = ActionMessages.appChoicePrompt("chrome", appChoiceOptions.size, remaining = 0),
        spokenName = "chrome",
        options = appChoiceOptions,
        remainingCount = 0
    )

    private val reply = ExecutionResult.Success("Volume up to 60%.", Assurance.VERIFIED)

    private fun viewModel(
        hasPermission: Boolean = true,
        window: ConfirmationWindow = ConfirmationWindow { awaitCancellation() }
    ): AssistantViewModel {
        speech.recognitionAvailable = true
        speech.callLog = calls
        tts.callLog = calls
        tts.isReady = true
        return AssistantViewModel(
            speechRecognizerManager = speech,
            permissionChecker = MicrophonePermissionChecker { hasPermission },
            textToSpeechManager = tts,
            commandParser = parser,
            actionExecutor = executor,
            computeDispatcher = dispatcher,
            ioDispatcher = dispatcher,
            confirmationWindow = window,
            historyStore = FakeHistoryStore()
        )
    }

    /** One complete voice turn: tap, then a transcript, then ARIA's reply. */
    private fun AssistantViewModel.voiceTurn(transcript: String) {
        onMicrophoneTapped()
        speech.emitSuccessfulSession(transcript)
    }

    // ── A. the ordering ───────────────────────────────────────────────────────

    @Test
    fun `a mic tap stops TTS before the recogniser starts`() = runTest(dispatcher) {
        val vm = viewModel()
        // ARIA is mid-reply: one utterance is attached and the card says SPEAKING.
        vm.voiceTurn("turn the volume up")
        assertEquals(AssistantStatus.SPEAKING, vm.uiState.value.status)
        val stopsBefore = tts.stopCount
        // startCount is CUMULATIVE for the ViewModel's whole life, and voiceTurn()
        // already opened one microphone. Comparing against a fixed 1 was arithmetic
        // on the wrong quantity — this is a fixture bug in this test, not a
        // behaviour of the ViewModel.
        val startsBefore = speech.startCount
        calls.clear()

        vm.onMicrophoneTapped()

        assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)
        assertEquals("the reply must be silenced", stopsBefore + 1, tts.stopCount)
        assertEquals("the microphone opened exactly once for this tap", startsBefore + 1, speech.startCount)
        // The ORDER, as far as it can be observed from outside the ViewModel: the
        // stop is recorded BEFORE the recogniser start. (The empty-calls assertion
        // in the permission test above pins the other direction — that nothing at
        // all is logged when listening does not begin.)
        assertEquals(
            "stop must precede the recogniser start, or the user's first words are " +
                "spoken over the reply: $calls",
            listOf("tts.stop", "speech.start"),
            calls
        )
    }

    @Test
    fun `the tap publishes LISTENING after the stop, so the stale finish cannot settle it`() =
        runTest(dispatcher) {
            // The ordering asserts a state-machine property, not just a call order:
            // the ids are detached BEFORE the LISTENING card exists. So the id-less
            // SpeakFinished that stop() emits can only ever touch the OLD card, and
            // the new one is published over whatever it did.
            val vm = viewModel()
            vm.voiceTurn("turn the volume up")
            assertEquals(AssistantStatus.SPEAKING, vm.uiState.value.status)

            vm.onMicrophoneTapped()

            // If the stop had happened after the publish, a settle would have
            // repainted LISTENING as SUCCESS here.
            assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)
        }

    // ── A + B. acknowledgement ordering ───────────────────────────────────────

    @Test
    fun `the acknowledgement is spoken after the stop, with REPLACE, and still counts the turn`() =
        runTest(dispatcher) {
            // WHAT THIS PINS: the acknowledgement must not be cut off by A-11's
            // earlier stop. It uses REPLACE, so if it were spoken BEFORE the stop it
            // would silence itself. The stop happens on the tap, the acknowledgement
            // happens when the transcript is processed — the order is structural.
            val vm = viewModel()
            vm.voiceTurn("turn the volume up")

            val acknowledgementsBefore = tts.priorities.count { it == SpeakPriority.REPLACE }
            val spokenBefore = tts.priorities.size

            vm.onMicrophoneTapped()
            val stopsOnTap = tts.stopCount
            speech.emitSuccessfulSession("turn the volume down")

            assertEquals(
                "no further stop once the transcript arrives — the id is already detached",
                stopsOnTap,
                tts.stopCount
            )
            // The acknowledgement is the FIRST thing spoken for this turn, and it
            // uses REPLACE. It must appear in the requests made AFTER the tap, i.e.
            // after the stop — otherwise REPLACE would silence itself.
            val spokenForThisTurn = tts.priorities.drop(spokenBefore)
            assertTrue(
                "an acknowledgement must be spoken after the tap: $spokenForThisTurn",
                spokenForThisTurn.contains(SpeakPriority.REPLACE)
            )
            assertEquals(
                "the acknowledgement replaced (not queued): it is the first request " +
                    "of the turn, and the result sentence APPENDs behind it",
                listOf(SpeakPriority.REPLACE, SpeakPriority.APPEND),
                spokenForThisTurn
            )
            // Rotation semantics are untouched: exactly one acknowledgement per
            // command turn, so the same phrase sequence is heard as before.
            assertEquals(
                "one acknowledgement for this turn's command",
                acknowledgementsBefore + 1,
                tts.priorities.count { it == SpeakPriority.REPLACE }
            )
        }

    // ── A. permission comes FIRST ─────────────────────────────────────────────

    @Test
    fun `a tap without microphone permission does not stop TTS`() = runTest(dispatcher) {
        // Nothing is going to be listened to, so silencing the reply would be a lie
        // by omission about why nothing happened. The permission flow is unchanged:
        // the system dialog is the next thing the user sees.
        // A typed command is how a reply can exist without a microphone at all, so
        // the test does not depend on a voice turn that cannot happen.
        val vm = viewModel(hasPermission = false)
        executor.result = reply
        vm.onSubmitTextInput("turn the volume up")
        val before = tts.stopCount
        calls.clear()

        vm.onMicrophoneTapped()

        assertEquals("no stop when nothing will be listened to", before, tts.stopCount)
        assertTrue("the permission dialog is requested", vm.uiState.value.isAwaitingPermission)
        assertEquals("the recogniser must not start", 0, speech.startCount)
        assertTrue("no recogniser start in the log: $calls", calls.isEmpty())
    }

    @Test
    fun `a grant arriving later stops TTS when listening actually begins`() = runTest(dispatcher) {
        // The permission controller calls startListening() after a grant. That path
        // is a REAL start, so it must barge in — the rule is about whether listening
        // begins, not about which method was called to get there.
        val vm = viewModel(hasPermission = false)
        // A reply can exist without a microphone: a typed command speaks one.
        executor.result = reply
        vm.onSubmitTextInput("turn the volume up")
        val before = tts.stopCount

        vm.onMicrophoneTapped()
        assertEquals("the tap alone must not stop anything — it cannot listen", before, tts.stopCount)
        assertEquals(0, speech.startCount)

        vm.onMicrophonePermissionResult(granted = true, permanentlyDenied = false)

        assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)
        assertEquals(1, speech.startCount)
        assertEquals(
            "the grant path is a real start, so it barges in",
            before + 1,
            tts.stopCount
        )
    }

    // ── C. the consent gate survives ──────────────────────────────────────────

    @Test
    fun `a tap while a call gate is pending silences the prompt but keeps the gate answerable`() =
        runTest(dispatcher) {
            val vm = viewModel()
            executor.result = callGate
            vm.onSubmitTextInput("call alex rivera")

            val gate = vm.uiState.value.pendingConfirmation
            assertNotNull("the resolved call opens the gate", gate)
            val rowsBefore = vm.uiState.value.history.size
            // The prompt is being read aloud; that is the audio a tap must silence.
            assertEquals(AssistantStatus.CONFIRMING, vm.uiState.value.status)

            vm.onMicrophoneTapped()

            val after = vm.uiState.value.pendingConfirmation
            assertNotNull("the gate must survive the tap, or voice consent is unreachable", after)
            assertEquals("the same gate object, not a rebuilt one", gate, after)
            assertEquals("its id is untouched, so its timeout job still matches", gate!!.id, after!!.id)
            assertEquals(
                "the tap itself writes NO row — only the gate's own exits do",
                rowsBefore,
                vm.uiState.value.history.size
            )
            assertEquals("the microphone is open", AssistantStatus.LISTENING, vm.uiState.value.status)
            assertTrue("the prompt was silenced", tts.stopCount >= 1)
            assertTrue("still nothing dispatched", executor.confirmedExecuted.isEmpty())
        }

    @Test
    fun `the gate is still answerable by voice after the tap, and dispatches exactly once`() =
        runTest(dispatcher) {
            val vm = viewModel()
            executor.result = callGate
            // The SECOND call must return an outcome, not another gate. The fake
            // falls back to `result` when this is unset, so leaving it alone would
            // make the consented dispatch open a brand-new gate — which is what an
            // earlier version of this test did, and why it saw a pending gate that
            // carried the ORIGINAL gate's TEXT shape.
            executor.confirmedResult =
                ExecutionResult.Success("Calling Alex Rivera.", Assurance.HANDED_OFF)
            vm.onSubmitTextInput("call alex rivera")
            vm.onMicrophoneTapped()

            speech.emitSuccessfulSession("yes")

            assertEquals(
                "voice consent still works after A-11's earlier stop",
                listOf(AssistantCommand.CallContact("alex rivera")),
                executor.confirmedExecuted
            )
            assertNull("the gate was consumed by the answer", vm.uiState.value.pendingConfirmation)
        }

    @Test
    fun `the gate's timeout job survives the tap`() = runTest(dispatcher) {
        // The job must still fire and still write its one truthful row: the tap is
        // not an exit, so it must not disarm the fail-closed window.
        val window = CompletableDeferred<Unit>()
        val vm = viewModel(window = ConfirmationWindow { window.await() })
        executor.result = callGate
        vm.onSubmitTextInput("call alex rivera")

        vm.onMicrophoneTapped()
        window.complete(Unit)

        assertNull("the timeout still closes the gate", vm.uiState.value.pendingConfirmation)
        val rows = vm.uiState.value.history
        assertEquals(1, rows.size)
        assertEquals(AssistantStatus.REJECTED, rows.single().status)
        // The row is the TIMEOUT exit's wording: the window fired, which is exactly
        // what "the tap did not disarm it" means. Asserting the cancel wording here
        // was wrong — the timeout path has its own message, and that distinction is
        // the point (a timeout is not a cancellation).
        assertEquals(
            ActionMessages.callConfirmationTimedOut("Alex Rivera"),
            rows.single().message
        )
        assertTrue("never dispatched", executor.confirmedExecuted.isEmpty())
    }

    // ── C. the app question survives (A-09) ──────────────────────────────────

    @Test
    fun `a tap while an app question is pending silences the prompt but keeps the question`() =
        runTest(dispatcher) {
            val vm = viewModel()
            executor.result = ambiguity
            vm.onSubmitTextInput("open chrome")

            val choice = vm.uiState.value.pendingAppChoice
            assertNotNull("an ambiguous name opens the question", choice)
            val rowsBefore = vm.uiState.value.history.size

            vm.onMicrophoneTapped()

            val after = vm.uiState.value.pendingAppChoice
            assertNotNull("the question must survive the tap, or it cannot be answered aloud", after)
            assertEquals("the same question object", choice, after)
            assertEquals("its id is untouched, so its timeout job still matches", choice!!.id, after!!.id)
            assertEquals("the tap itself writes NO row", rowsBefore, vm.uiState.value.history.size)
            assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)
            assertTrue("the prompt was silenced", tts.stopCount >= 1)
            assertTrue("nothing launched", executor.chosen.isEmpty())
        }

    @Test
    fun `the app question is still answerable by voice after the tap`() = runTest(dispatcher) {
        val vm = viewModel()
        executor.result = ambiguity
        vm.onSubmitTextInput("open chrome")
        vm.onMicrophoneTapped()

        speech.emitSuccessfulSession("2")

        assertEquals("the spoken number still selects", listOf(appChoiceOptions[1]), executor.chosen)
        assertNull(vm.uiState.value.pendingAppChoice)
    }

    // ── D. stale callbacks ───────────────────────────────────────────────────

    @Test
    fun `an id-bearing finish from the stopped utterance cannot settle the LISTENING card`() =
        runTest(dispatcher) {
            val vm = viewModel()
            vm.voiceTurn("turn the volume up")
            val stoppedId = tts.lastUtteranceId()
            assertNotNull(stoppedId)

            vm.onMicrophoneTapped()
            assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)

            // The engine now reports the end of the utterance we silenced, carrying
            // its id. It must not repaint LISTENING as SUCCESS.
            tts.emit(TtsEvent.SpeakFinished(stoppedId!!))

            assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)
        }

    @Test
    fun `an id-bearing start from the stopped utterance cannot reopen a settled card`() =
        runTest(dispatcher) {
            val vm = viewModel()
            vm.voiceTurn("turn the volume up")
            val stoppedId = tts.lastUtteranceId()!!

            vm.onMicrophoneTapped()

            tts.emit(TtsEvent.SpeakStarted(stoppedId))

            assertEquals("a stale start must not repaint LISTENING", AssistantStatus.LISTENING, vm.uiState.value.status)
        }

    @Test
    fun `an id-bearing failure from the stopped utterance cannot warn on the new card`() =
        runTest(dispatcher) {
            val vm = viewModel()
            vm.voiceTurn("turn the volume up")
            val stoppedId = tts.lastUtteranceId()!!

            vm.onMicrophoneTapped()
            val ttsMessageBefore = vm.uiState.value.ttsMessage

            tts.emit(TtsEvent.SpeakFailed(stoppedId))

            assertEquals(
                "a stale failure must not repaint LISTENING",
                AssistantStatus.LISTENING,
                vm.uiState.value.status
            )
            // THIS TEST WAS RIGHT TO FAIL, and an earlier "fixture fix" had hidden
            // the reason. That fix compared against the warning captured just after
            // the tap. Where the capture was already null that compared null to null
            // and passed or failed purely on whether the leak fired — it never named
            // the rule. The rule is: a stale id-bearing failure is INERT, so it adds
            // no warning of its own. The cause was in the ViewModel, not the fixture:
            // the tap detaches `awaitingUtteranceId`, the old predicate accepted any
            // event while nothing was awaited, and `SpeakFailed` writes `ttsMessage`
            // with no status guard. Requiring an id-bearing event to match a live
            // awaited id fixed it (see isCurrentUtterance).
            assertEquals(
                "and must not change the warning on the new card",
                ttsMessageBefore,
                vm.uiState.value.ttsMessage
            )
            assertNotEquals(
                "a stale failure must not add its own warning",
                TtsMessages.forError(TtsError.SPEAK_FAILED),
                vm.uiState.value.ttsMessage
            )
        }

    @Test
    fun `the id-less finish emitted by stop does not turn LISTENING into SUCCESS`() =
        runTest(dispatcher) {
            // THE DELIBERATELY PERMISSIVE CONTRACT, still permissive: an id-less
            // finish is honoured (it is what stop() emits), and it settles a
            // SPEAKING card. What it must NOT do is turn the LISTENING card that the
            // tap just published into SUCCESS — which is exactly what the ordering
            // in startListening() guarantees, because the ids are gone first.
            val vm = viewModel()
            vm.voiceTurn("turn the volume up")

            vm.onMicrophoneTapped()
            // The real adapter emits this from stop(); the fake only counts, so a
            // test must emit it explicitly to reproduce the sequence.
            tts.emit(TtsEvent.SpeakFinished())

            assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)
        }

    @Test
    fun `an id-bearing failure cannot warn even though the ids were detached by the tap`() =
        runTest(dispatcher) {
            // THE ACTUAL A-11 DEFECT, PINNED AT THE PREDICATE RATHER THAN AT THE
            // ORDERING.
            //
            // The test above passes for a reason that has nothing to do with
            // identity: the settle branch only acts on a SPEAKING card, and the
            // tap already made it LISTENING. SpeakFailed has no such guard — a
            // genuine mid-utterance failure must warn over any card — so the same
            // stale event wrote "ARIA could not speak that reply" onto the new
            // LISTENING card in the owner's run. The cause was the predicate: it
            // admitted ANY event while nothing was awaited, and the tap detaches
            // the awaited id before publishing LISTENING, so every late callback
            // from the reply the user just barged in on counted as current.
            //
            // This test does not rely on ordering at all. It taps, which is what
            // detaches the ids, and then delivers each stale id-bearing event; each
            // one must be inert. A future change that re-permits id-bearing events
            // when nothing is awaited turns this red.
            val vm = viewModel()
            vm.voiceTurn("turn the volume up")
            val stoppedId = tts.lastUtteranceId()!!

            vm.onMicrophoneTapped()
            val afterTap = vm.uiState.value
            assertEquals(AssistantStatus.LISTENING, afterTap.status)

            val staleEvents = listOf(
                "failure" to TtsEvent.SpeakFailed(stoppedId),
                "finish" to TtsEvent.SpeakFinished(stoppedId),
                "start" to TtsEvent.SpeakStarted(stoppedId)
            )
            staleEvents.forEach { (name, event) ->
                tts.emit(event)
                val now = vm.uiState.value
                assertEquals(
                    "a stale $name must not repaint the card",
                    afterTap.status,
                    now.status
                )
                assertEquals(
                    "a stale $name must not warn on the card",
                    afterTap.ttsMessage,
                    now.ttsMessage
                )
                assertEquals(
                    "a stale $name must not resurrect the silenced reply",
                    afterTap.lastSpokenText,
                    now.lastSpokenText
                )
            }
        }

    @Test
    fun `an id-less failure from the stopped utterance still warns, so the contract stays permissive`() =
        runTest(dispatcher) {
            // THE OTHER HALF OF THE CONTRACT, GUARDED SO THE FIX ABOVE CANNOT OVERSHOOT.
            //
            // Tightening id-bearing events must not make the id-less event inert. It
            // is the engine's intentional "audio stopped" report, it is what
            // TextToSpeechManager.stop() emits, and onAppBackgrounded() relies on it
            // being honoured (R1's T5 pins that too). A silent engine failure that
            // arrives with no id still has to reach the user, which is why
            // SpeakFailed stays ungated by status.
            val vm = viewModel()
            vm.voiceTurn("turn the volume up")

            vm.onMicrophoneTapped()
            tts.emit(TtsEvent.SpeakFailed())

            assertEquals(
                "an id-less failure is still ours and still warns",
                TtsMessages.forError(TtsError.SPEAK_FAILED),
                vm.uiState.value.ttsMessage
            )
            assertEquals(
                "but it still must not repaint the LISTENING card",
                AssistantStatus.LISTENING,
                vm.uiState.value.status
            )
        }

    // ── B/F. muted and dead engines ──────────────────────────────────────────

    @Test
    fun `a muted engine still starts listening and stops nothing`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onTtsEnabledChanged(false)
        val before = tts.stopCount

        vm.onMicrophoneTapped()

        assertEquals("nothing was speaking, so nothing is stopped", before, tts.stopCount)
        assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)
        assertEquals(1, speech.startCount)
    }

    @Test
    fun `an unavailable engine still starts listening without a stop-related state change`() =
        runTest(dispatcher) {
            val vm = viewModel()
            tts.isReady = false
            val before = tts.stopCount

            vm.onMicrophoneTapped()

            assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)
            assertEquals(1, speech.startCount)
            assertEquals("a dead engine has no utterance to stop", before, tts.stopCount)
        }

    // ── F. typed input is untouched ──────────────────────────────────────────

    @Test
    fun `typed input never opens a microphone and keeps its own barge-in`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.voiceTurn("turn the volume up")
        val startsBefore = speech.startCount
        val stopsBefore = tts.stopCount

        vm.onSubmitTextInput("turn the volume down")

        assertEquals("typing is not a voice session", startsBefore, speech.startCount)
        assertEquals("the command-path barge-in still stops the reply", stopsBefore + 1, tts.stopCount)
        assertFalse("no permission dialog for typing", vm.uiState.value.isAwaitingPermission)
    }

    // ── one stop path, not two ───────────────────────────────────────────────

    @Test
    fun `a full voice turn stops the old reply exactly once even though both stops can run`() =
        runTest(dispatcher) {
            // startListening() stops, then runCommand()'s stop runs too. It must be
            // idempotent: the second call sees no attached id and does not touch the
            // engine again. Otherwise every turn would issue a pointless stop that
            // emits an extra id-less finish.
            //
            // The setup needs a reply ALREADY PLAYING — the first turn establishes
            // one, so the second turn's tap has something to stop.
            val vm = viewModel()
            vm.voiceTurn("turn the volume up")
            assertEquals(AssistantStatus.SPEAKING, vm.uiState.value.status)
            val stopsBefore = tts.stopCount
            calls.clear()

            vm.onMicrophoneTapped()
            speech.emitSuccessfulSession("turn the volume down")

            assertEquals(
                "one stop for the turn — the listening-start stop, with runCommand's " +
                    "now a no-op because the id was already detached: $calls",
                stopsBefore + 1,
                tts.stopCount
            )
            assertEquals("and the recogniser started once", 2, speech.startCount)
        }
}
