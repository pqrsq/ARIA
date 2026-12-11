package com.example.aria.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.aria.BuildConfig

/**
 * Launches a permission-grant settings screen, trying each [PermissionSettingsIntentSpec]
 * form in order and **never failing silently**.
 *
 * WHY THIS IS A SEPARATE, INJECTED PIECE: the previous code called `startActivity` inside a
 * Compose click lambda and swallowed both `ActivityNotFoundException` and `SecurityException`
 * with a bare comment. That made a dead button indistinguishable from a working one, and it
 * meant no test could observe the failure. Here the "open an intent" step is a seam, so the
 * fallback policy can be tested on the JVM with a fake that refuses the first form — which is
 * exactly the device behaviour being fixed.
 */
internal class PermissionSettingsLauncher(
    /**
     * The "try to open this" seam.
     *
     * IT TAKES A SPEC, NOT AN `Intent`. Two reasons, and the first is not stylistic:
     *
     *  1. `android.content.Intent` is a **stub** in JVM unit tests. With
     *     `unitTests.isReturnDefaultValues = true` its methods return defaults, so
     *     `Intent(action, data).action` reads back **null** — a test asserting the
     *     action would fail for a reason unrelated to the code under test. Handing the
     *     spec across the seam keeps the assertion honest, and the conversion to a real
     *     `Intent` happens exactly once, in production wiring.
     *  2. A `Context` is deliberately NOT a property of this class either, so a test can
     *     construct it with a fake opener and no Android runtime at all.
     */
    private val open: (PermissionSettingsIntentSpec) -> Unit,
    private val isDebugBuild: Boolean,
    private val log: (String, String) -> Unit
) {

    /** Production wiring: convert the spec to a real Intent and launch it. */
    constructor(context: Context) : this(
        open = { spec -> context.startActivity(spec.toIntent()) },
        isDebugBuild = BuildConfig.DEBUG,
        log = { tag, message -> android.util.Log.d(tag, message) }
    )

    /**
     * Result of a tap. Deliberately not a bare `Boolean`: "we opened the app's own page" and
     * "we opened generic Settings because nothing else resolved" are different outcomes, and
     * the caller may want to say so.
     */
    enum class Outcome {
        /** The first-choice, correctly-scoped screen opened. */
        OPENED_PRECISE,

        /** A later fallback opened — the user is on a settings screen, maybe not the right row. */
        OPENED_FALLBACK,

        /** Nothing on this device accepted any form. */
        OPENED_NOTHING
    }

    /**
     * @return what actually happened. The caller keeps the card visible on
     *   [Outcome.OPENED_NOTHING], because the grant is still missing.
     */
    fun launch(action: String, packageName: String): Outcome {
        val candidates = PermissionSettingsIntent.candidates(action, packageName)
        candidates.forEachIndexed { index, spec ->
            try {
                open(spec)
                // SUCCESS. Report which form won, so the log shows whether the primary
                // contract works on this device or whether a fallback was needed — the
                // information that was missing when this bug was first reported.
                diagnose(
                    "OPENED | action=${spec.action} | data=${spec.dataUri ?: "none"} | " +
                        "attempt=${index + 1}/${candidates.size} | lastResort=${spec.isLastResort}"
                )
                return if (spec.isLastResort) Outcome.OPENED_FALLBACK
                else if (index == 0) Outcome.OPENED_PRECISE
                else Outcome.OPENED_FALLBACK
            } catch (missing: ActivityNotFoundException) {
                // EXPECTED on devices that do not resolve this particular form. Logged, not
                // swallowed: this line is the diagnostic that was absent before.
                diagnose(
                    "MISS | action=${spec.action} | data=${spec.dataUri ?: "none"} | " +
                        "attempt=${index + 1}/${candidates.size} | ${missing.javaClass.simpleName}"
                )
            } catch (blocked: SecurityException) {
                // A vendor can refuse to open the screen at all. No point trying the other
                // forms — they go to the same settings app.
                diagnose(
                    "BLOCKED | action=${spec.action} | ${blocked.javaClass.simpleName}"
                )
                return Outcome.OPENED_NOTHING
            }
        }
        diagnose("EXHAUSTED | action=$action | ${candidates.size} forms all failed")
        return Outcome.OPENED_NOTHING
    }

    /**
     * THE DEBUG GATE. Compiled in, emitted only from a debuggable APK — the rule A-08/A-11
     * already apply to recogniser diagnostics, so a release build stays silent.
     */
    private fun diagnose(message: String) {
        if (!isDebugBuild) return
        log(TAG, message)
    }

    companion object {
        const val TAG: String = "ARIA_SETTINGS"
    }
}

/**
 * The single place a spec becomes a real `Intent`.
 *
 * WHY THIS IS TOP-LEVEL AND NOT A MEMBER EXTENSION, which is how it started: the production
 * constructor passes `spec.toIntent()` inside a lambda to the primary constructor's
 * `open` parameter. A member function call there captures `this` in the delegation argument,
 * and Kotlin rejects that — *"Cannot access '<this>' before the instance has been
 * initialized"* — because the primary constructor has not finished assigning its properties
 * when the delegating constructor's arguments are evaluated. A top-level function captures no
 * receiver, so the wiring is legal and, more importantly, the conversion no longer pretends to
 * depend on launcher state it never needed.
 *
 * `FLAG_ACTIVITY_NEW_TASK` is required because the click fires from a composable and the
 * context may not be an Activity.
 */
private fun PermissionSettingsIntentSpec.toIntent(): Intent =
    Intent(action, dataUri?.let(Uri::parse))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
