package com.example.aria.actions

import com.example.aria.command.AssistantCommand

/**
 * PHASE 6 — "open <app>".
 *
 * ── WHY THE MATCHING IS SO STRICT ───────────────────────────────────────────
 * Launching the wrong app is worse than launching nothing: it is confusing, it
 * can expose another person's data, and it teaches the user not to trust the
 * assistant. The ranking is therefore exact → starts-with → contains, shortest
 * label first, and a *miss is reported*, never guessed at
 * (see [AppNameMatcher] for the full rules and the rationale).
 *
 * ── THE FAILURE MESSAGE ─────────────────────────────────────────────────────
 * `Could not find an app named "X".` — the exact wording the Phase 6 spec asks
 * for, and the only truthful thing to say when a launcher cannot be matched.
 * It is a [ExecutionResult.Failure] because ARIA was asked to do something it
 * could not do, unlike an unrecognised sentence.
 *
 * ── PHASE A-09: A TIE IS A QUESTION, NOT A COIN FLIP ────────────────────────
 * The ranking alone still had to pick one name out of several when the spoken
 * words were not an exact label: Chrome + Chrome Beta, YouTube + YouTube Music,
 * a truncated transcript of "YouTube Music" reduced to "you". The handler now
 * asks [AppNameMatcher.resolve], and the three answers are handled separately:
 *
 * | resolution            | what happens                                        |
 * |-----------------------|-----------------------------------------------------|
 * | [AppResolution.Exact]  | launch it, unchanged from Phase 6                    |
 * | [AppResolution.Unique] | launch it — the only candidate in the winning tier   |
 * | [AppResolution.Ambiguous] | launch NOTHING; return [ExecutionResult.NeedsChoice] |
 * | [AppResolution.None]   | the unchanged `APP_NOT_FOUND` failure                |
 *
 * The choice is resolved through [launch], the same one-package path an exact
 * match uses, so a chosen app and an exact match cannot drift apart.
 *
 * ── LIMITATION (see docs/PHASE6.md) ─────────────────────────────────────────
 * Only apps visible under Android 11+ package visibility are candidates. ARIA
 * asks for a `<queries>` entry for launcher activities — never
 * `QUERY_ALL_PACKAGES` — so a few apps that hide from launcher queries cannot be
 * opened by name. Saying "could not find" is honest about that.
 *
 * ── PHASE A-05 ─────────────────────────────────────────────────────────────
 * An accepted launch is [Assurance.HANDED_OFF], not a completed action: the app
 * may still crash, show a splash screen or refuse to come to the foreground, and
 * none of that is observable from the launch result. A chosen app keeps exactly
 * the same assurance and wording as an exactly-named one.
 */
class AppActionHandler(
    private val apps: InstalledAppsProvider,
    private val launcher: Launcher
) {

    suspend fun handle(command: AssistantCommand): ExecutionResult = when (command) {
        is AssistantCommand.OpenApp -> openApp(command.appName)
        else -> ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
    }

    private suspend fun openApp(appName: String): ExecutionResult =
        when (val resolution = AppNameMatcher.resolve(appName, apps.launcherApps())) {
            is AppResolution.Exact -> launch(resolution.entry.packageName, resolution.entry.label, appName)
            is AppResolution.Unique -> launch(resolution.entry.packageName, resolution.entry.label, appName)
            is AppResolution.Ambiguous -> choice(appName, resolution.ranked)
            AppResolution.None -> notFound(appName, FailureReason.APP_NOT_FOUND)
        }

    /**
     * PHASE A-09 — the launch half, shared by an exact match, a unique match and a
     * user's choice. One code path means "Opening X." and [Assurance.HANDED_OFF]
     * mean the same thing whichever way the user arrived at the app.
     */
    suspend fun launch(packageName: String, label: String, spokenName: String): ExecutionResult =
        if (launcher.launch(LaunchSpec.AppPackage(packageName)) == LaunchOutcome.ACCEPTED) {
            ExecutionResult.Success("Opening $label.", Assurance.HANDED_OFF)
        } else {
            // Visible in the launcher list but not launchable: an app that is
            // disabled, or whose launch intent the system refused.
            notFound(spokenName, FailureReason.LAUNCH_FAILED)
        }

    /**
     * PHASE A-09 — the package the user chose from the prompt, launched once.
     *
     * WHY THE INSTALLED LIST IS RE-READ: the choice names a package that existed
     * twenty seconds ago. An app uninstalled in the meantime must produce the
     * ordinary, honest "could not find" answer instead of a crash or a lie about
     * opening something. The label comes from the CURRENT list for the same reason.
     */
    suspend fun resolveChoice(choice: AppChoice, spokenName: String): ExecutionResult {
        val current = apps.launcherApps().firstOrNull { it.packageName == choice.packageName }
            ?: return notFound(spokenName, FailureReason.APP_NOT_FOUND)
        return launch(current.packageName, current.label, spokenName)
    }

    /** A-09 — the prompt: the ranked candidates, capped, with the remainder counted. */
    private fun choice(spokenName: String, ranked: List<AppEntry>): ExecutionResult.NeedsChoice {
        val offered = ranked.take(ActionMessages.APP_CHOICE_LIMIT)
            .map { AppChoice(packageName = it.packageName, label = it.label) }
        return ExecutionResult.NeedsChoice(
            message = ActionMessages.appChoicePrompt(
                spokenName = spokenName,
                shown = offered.size,
                remaining = ranked.size - offered.size
            ),
            spokenName = spokenName.trim(),
            options = offered,
            remainingCount = ranked.size - offered.size
        )
    }

    private fun notFound(appName: String, reason: FailureReason): ExecutionResult.Failure =
        ExecutionResult.Failure(ActionMessages.appNotFound(appName.trim()), reason)
}
