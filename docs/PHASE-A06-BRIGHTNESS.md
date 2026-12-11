# PHASE A-06 — brightness must say "setting", and must disclose adaptive mode

**Status: authored, NOT verified.** The authoring environment has no JDK, Android SDK or
Gradle, so nothing in this file is a build, lint or test result. The counts in §7 are
*source* `@Test` counts. Owner verification is pending.

- Base: `origin/master` = `261e165600f487821272c66c1215ab8b0996c084` (the merge of PR #58)
- Branch: `fix/a06-brightness-truth`
- Version metadata: **unchanged** (`versionCode = 6`, `versionName = "1.5.0"`). A-06 is an
  honesty fix, not a release identity change.

---

## 1. The defect, stated exactly

`DeviceSettingsActionHandler` wrote `Settings.System.SCREEN_BRIGHTNESS`, read that stored
value back, and reported:

> Screen brightness is 40%.

The read-back is real and the write is verified — but the sentence names the wrong object.
`SCREEN_BRIGHTNESS` is the **stored setting**. When `SCREEN_BRIGHTNESS_MODE` is
`AUTOMATIC`, the system scales that number against the ambient light sensor, so the value
the user sees on the glass is **not** the number ARIA read. The card claimed an observation
ARIA never made.

This is the same class of defect as A-05 and A-09: not a wrong value, a wrong **claim about
what was known**.

## 2. The decision — disclose, never switch

Three repairs were available. Only one was chosen.

| Option | What it would do | Verdict |
|---|---|---|
| A | Keep the wording, note the limitation in docs only | **Rejected.** The user still reads a false claim. |
| **B** | **Re-word to "Brightness setting", and append one sentence when adaptive mode is on** | **CHOSEN** |
| C | Switch the device to manual mode before writing, so the number becomes true | **Rejected.** A silent system side effect the user did not ask for, and it destroys their adaptive-brightness preference. |

**A-06 never writes `SCREEN_BRIGHTNESS_MODE`.** It reads the mode, and discloses it. There
is no consent gate, because there is no side effect to consent to. This is pinned by
`the brightness mode is READ and never written` in the test suite.

## 3. The wording table

`{p}` is the stored setting, read back as a percentage — the existing value and conversion,
unchanged.

| Mode read | Message | Card | TTS |
|---|---|---|---|
| `MANUAL` | `Brightness setting is {p}%.` | ✓ | ✓ |
| `AUTOMATIC` | `Brightness setting is {p}%. Adaptive brightness is on, so the screen may not match this value.` | ✓ | ✓ |
| `UNKNOWN` (unreadable, absent, out of range) | `Brightness setting is {p}%.` | ✓ | ✓ |
| read **threw** | `Brightness setting is {p}%.` | ✓ | ✓ |
| write refused / read-back mismatch | `Android refused the system settings write. Brightness setting is {p}%.` / `The system did not apply the requested change. Brightness setting is {p}%.` | ✓ | ✓ |

**The mode is only read on SUCCESS.** On the two failure rows the mode is not read at
all: a failure message is not an observation of the setting, so the mode has no bearing on
it. An earlier revision read it unconditionally and stripped the disclosure back off the
failure text; that was both a wasted platform read and a change to the observable call
sequence, which an existing test correctly caught (see §11).

### The fail-safe: `UNKNOWN` and "threw" both append NOTHING

An unreadable mode is an **unknown**, not a `false`. Appending "adaptive brightness is off"
in that case would be fabricated certainty — a fresh instance of precisely the defect this
phase exists to remove. So both non-readable outcomes render the plain sentence and stop.

The port returns a named tri-state rather than a nullable `Boolean` for the same reason: at
a call site, `null` and `false` are one autobox away from each other, and the whole bug is
that collapse. `BrightnessMode { AUTOMATIC, MANUAL, UNKNOWN }` makes the unknown something
you have to handle on purpose. Three states, all three reachable.

### A design mistake, corrected before merge

An earlier draft of this enum carried a fourth sentinel value, `ENSURE_MODE`, "so the
handler's `when` is exhaustive and a future fourth state becomes a compile error." **Both
halves of that justification were false**, and the owner caught it:

- A `when` over a three-value enum is **already** exhaustive in Kotlin. The sentinel made
  nothing more exhaustive; it only forced its own branch to be written.
- "A new state breaks the compile" is true of **any** enum used in a `when` without an
  `else`. It is a property of writing the `when` correctly, not of adding a member.

Worse, the sentinel **introduced a state no implementation could ever return** — a value in
the domain that is not in the world. And it conflated a *brightness mode a device reports*
with an *action type* ("ensure mode" would be a command, not a mode). The project has no
`EnsureMode` command; the concept leaked in from nowhere.

It has been removed. The handler now branches over exactly `AUTOMATIC`, `MANUAL` and
`UNKNOWN`, with no `else` and no unreachable arm. The genuine exhaustiveness guarantee was
never in the enum — it is in the fact that the `when` has no `else`, and that survives
independently.

On the Android side, every failure mode collapses to `UNKNOWN`: `SettingNotFoundException`
when the key is absent (some vendor ROMs), `SecurityException`, or any other
`RuntimeException`. The handler catches a throw as well, because the port is an interface
and a vendor implementation can still throw. `Error` is **not** caught — an
`OutOfMemoryError` is not a brightness problem. That mirrors the A-08 rule rather than
inventing a new one.

**A mode-read failure must not corrupt a successful write.** If the write and the read-back
both succeeded and only the *mode* read threw, the result stays `Success` — the write really
did happen. Turning that into `SYSTEM_SETTINGS_UNAVAILABLE` would report a failure that
didn't occur.

### The disclosure is on SUCCESS only

`verifyWrite` reuses the same read-back sentence inside two **failure** messages. Stripping
the disclosure there is deliberate: those messages are about a write that did not take
effect, and bolting "adaptive brightness is on" onto them would append an unrelated
brightness observation to an error. Implemented as `withoutAdaptiveDisclosure()`, so the
existing failure wording survives verbatim apart from the setting/screen noun.

## 4. Assurance stays `VERIFIED` — and why that is not a downgrade

A-05's `VERIFIED` means *the `Settings.System` value really was written and read back*. That
remains exactly true after A-06. What changed is the **sentence**, and the sentence is now
narrower, not the observation weaker.

`HANDED_OFF` or `REQUESTED` would be wrong: nothing was handed to another app or merely
requested. The write was accepted and the stored value was confirmed by read-back. If
anything, disclosing the limitation **strengthens** `VERIFIED`'s meaning — the status now
sits next to a message that no longer overstates what it covers.

The argument for a downgrade was considered and rejected: a downgrade would say "ARIA is
less sure the setting was written", which is false. The uncertainty is about the *screen*,
which ARIA never claimed to verify, and the disclosure is where that belongs.

## 5. What was already safe, and is untouched

- The **Write Settings permission gate**, checked before any settings read or write. Pinned
  by `no mode read is attempted before WRITE_SETTINGS is granted`: the mode read happens
  *after* the grant, in the same place as the other reads.
- **Bounds.** At a bound, `AdjustBrightness` still reports the value it just read instead of
  pretending a step occurred — and that path now gets the disclosure too, because it is
  still a stored setting observed under a possibly-automatic mode.
- **Refusals and read-back mismatches.** Same wording, still naming the actual value.
- **Auto-rotate and screen timeout.** Untouched, and the disclosure does not leak into them.
- **A-08 boundary, A-11 ordering, gate/choice semantics, parser grammar.** A-06 touches the
  message a brightness command produces, nothing upstream or downstream of it.

## 6. What this phase does NOT change

No brightness-mode switching. No consent gate. No change to any other settings behaviour.
No ViewModel extraction. No dependency, version, `applicationId` or mirror change. No lint
warning cleanup. No tag or release edit.

## 7. Test matrix

New: `actions/BrightnessTruthTest` — **21** tests. Existing tests edited: **7 string
assertions** (§8) plus one call-list assertion (§9).

| # | Requirement | Test |
|---|---|---|
| 1 | Manual → new wording, no adaptive sentence | `manual mode reports the setting and adds no adaptive sentence`, `the old screen-brightness wording is gone…` |
| 2 | Automatic → new wording + exactly ONE sentence | `automatic mode appends exactly one adaptive sentence…`, `the disclosure never claims the screen is known` |
| 3 | Mode throws / unknown → no sentence, no "off" claim | `an UNKNOWN mode appends nothing…`, `a mode read that THROWS is contained…`, `a mode read that throws does not degrade the result to a failure` |
| 4 | Adjust up/down/at bounds → same rule | `adjust brightness discloses…`, `…adds nothing in manual mode`, `…AT A BOUND discloses too`, `…at a bound adds nothing in manual mode` |
| 5 | Missing WRITE_SETTINGS unchanged, no mode read before grant | `no mode read is attempted before WRITE_SETTINGS is granted` |
| 6 | Read-back mismatch still names the actual value | `a read back mismatch still names the actual value and adds no disclosure`, `a refused write keeps its failure wording…` |
| 7 | Assurance stays VERIFIED; mapping unchanged | `every brightness success stays VERIFIED…`, `the at-bound success also stays VERIFIED` |
| 8 | Auto-rotate / timeout wording untouched | `auto rotate and screen timeout wording is untouched and never discloses` |
| 9 | TTS carries the same single message | `the disclosure is part of the ONE message the ViewModel speaks` |
| — | Owner decision pinned: read, never write, the mode | `the brightness mode is READ and never written` |

Expected totals: **710 JVM** (689 + 21), **56 instrumented** unchanged.

## 8. Authorized test edits — exact wording only

Six assertions changed because the user-facing sentence genuinely changed. Each is a string
literal; no logic, no expectation about behaviour was altered.

| File | Before | After |
|---|---|---|
| `Package2ActionHandlersTest` | `Success("Screen brightness is 40%.")` | `Success("Brightness setting is 40%.")` |
| `Package2ActionHandlersTest` | `Success("Screen brightness is 60%.")` | `Success("Brightness setting is 60%.")` |
| `Package2ActionHandlersTest` | `"${WRITE_SETTINGS_WRITE_REFUSED} Screen brightness is 50%."` | `… Brightness setting is 50%.` |
| `Package2ActionHandlersTest` | `"${WRITE_SETTINGS_NOT_VERIFIED} Screen brightness is 50%."` | `… Brightness setting is 50%.` |
| `ResultAssuranceTest` | `Success("Screen brightness is 100%.", VERIFIED)` | `Success("Brightness setting is 100%.", VERIFIED)` |
| `AssistantViewModelPhase6Test` | `Success("Screen brightness is 50%.")` (a stub result, never parsed) | `Success("Brightness setting is 50%.")` |

## 9. The one edit OUTSIDE the wording authorization — flagged for approval

`Package2ActionHandlersTest` also asserted an **exact call sequence**:

```kotlin
assertEquals(listOf("writeBrightness(102)", "readBrightness"), settings.calls)
```

A-06 adds one trailing `readBrightnessMode`, because the disclosure depends on the mode. The
list is now `listOf("writeBrightness(102)", "readBrightness", "readBrightnessMode")`.

**This is not a wording edit, so it is reported rather than assumed.** It is unavoidable
without abandoning disclosure entirely: any implementation that reads the mode must appear
in that list. The assertion's *intent* — "the absolute set needs no pre-read, and the
read-back follows the write" — is unchanged and still enforced; only the newly-required
trailing read is admitted. No existing behaviour assertion was weakened.

## 10. Owner device script

Two states to check, because the whole phase is about the difference between them. The card
and the spoken reply must agree in both.

**A — adaptive brightness OFF**

1. Settings → Display → Adaptive brightness **off**.
2. Say "set brightness to 40 percent".
3. **Expect:** card *"Brightness setting is 40%."* with **no** adaptive sentence; TTS speaks
   the same words.
4. Check the number plausibly matches the screen — with adaptive off it should.

**B — adaptive brightness ON**

1. Settings → Display → Adaptive brightness **on**.
2. Say "set brightness to 40 percent".
3. **Expect:** card *"Brightness setting is 40%."* **plus** *"Adaptive brightness is on, so
   the screen may not match this value."*; TTS speaks both sentences as one utterance.
4. Cover the ambient light sensor (or move to a bright room). **Expect:** the screen visibly
   changes while the reported setting stays 40% — this is the limitation the sentence
   describes, and it is correct behaviour, not a bug.

**C — Write Settings denied**

1. Revoke Write Settings special access for ARIA.
2. Say "set brightness to 40 percent".
3. **Expect:** the existing permission card, and **no** brightness change. This path must be
   unchanged by A-06; it does not read the mode.

**D — at a bound**

1. Say "increase brightness" repeatedly until it stops changing.
2. **Expect:** the current value is reported (e.g. *"Brightness setting is 100%."*), with the
   adaptive sentence if mode B applies.

Report what you see either way. If the disclosure appears when adaptive brightness is off,
that is a real bug — the mode read is returning the wrong value, and the fail-safe is being
bypassed rather than merely failing.

## 11. The refused-write sequence regression (found by an owner run)

The owner's run reported exactly one JVM failure:

```
Package2ActionHandlersTest > a refused system settings write reports the read back value as failure
  expected:<readBrightness[]> but was:<readBrightness[Mode]>
```

That assertion pins the **tail of the call sequence** for a refused brightness write:

```kotlin
assertEquals("writeBrightness(102)", settings.calls.first())
assertEquals("readBrightness", settings.calls.last())   // <- used to be last
```

### Diagnosis: a production bug, not a test that needed relaxing

The first substitution — a simple rename — was a fixture problem and is described in §8.
**This one is different and was my implementation's fault.**

My initial design built the message *before* knowing the write's verdict:

```kotlin
val actualMessage = brightnessSettingMessage(pct)   // read the MODE here
return verifyWrite(accepted, matches(actual), actualMessage)  // strip it back off on failure
```

That read `SCREEN_BRIGHTNESS_MODE` on **every** path, including failures, where the value
was then discarded by `withoutAdaptiveDisclosure()`. Two consequences:

1. **A platform read whose result cannot be used.** The mode is irrelevant to a message
   about a write that did not take effect.
2. **The call sequence changed for failures.** A refused write now ended with a
   `readBrightnessMode` that existed only to be thrown away. The test asserted the old tail
   and was right to.

So the fix belongs in production code, not in the assertion. `verifyBrightnessWrite` now
reads the mode **only** on the success path:

| Outcome | Reads performed |
|---|---|
| success | `writeBrightness` → `readBrightnessLevel` → `readBrightnessMode` |
| write refused | `writeBrightness` → `readBrightnessLevel` |
| read-back mismatch | `writeBrightness` → `readBrightnessLevel` |
| at a bound (no write) | `readBrightnessLevel` → `readBrightnessMode` |

Two regression pins were added so this cannot come back:
`a failed brightness write performs NO mode read, because the mode cannot be used` and
`a read-back mismatch performs no mode read either`.

### The pattern behind both failures

Both JVM failures on this branch had one shape: **I changed a symbol or an interaction and
checked only the thing I was thinking about.** For the rename I grepped the new symbol's
nearest concept (`ENSURE_MODE`) instead of the old name; for the sequence I mentally
enumerated callers instead of the calls. The checks that would have caught both are
mechanical: grep the **old** name everywhere, and trace the **observable** side effects of
every path, not just the one under test.
