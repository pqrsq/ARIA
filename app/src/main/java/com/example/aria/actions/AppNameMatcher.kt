package com.example.aria.actions

/**
 * PHASE 6 — matching a spoken app name against the installed launchers.
 *
 * ── WHY THIS IS PURE AND SEPARATE ────────────────────────────────────────────
 * Asking `PackageManager` for launcher activities is an Android call; deciding
 * *which* of them the user meant is plain string work and is where the bugs are
 * ("YouTube" vs "YouTube Music", "Chrome" vs "Chrome Beta"). Keeping the matcher
 * pure means the ranking rules can be tested exhaustively on the JVM with a fake
 * app list, and the Android class stays a thin query.
 *
 * ── THE RANKING (deliberately simple and predictable) ────────────────────────
 *  1. **Exact** label match, ignoring case and surrounding spaces.
 *  2. **Starts with** the spoken name.
 *  3. **Contains** the spoken name.
 * Within a tier, the *shortest* label wins (so "Maps" beats "Maps Beta"), and
 * package name breaks the remaining ties so the result is deterministic rather
 * than "whatever order the system returned".
 *
 * WHY NOT FUZZY MATCHING: a wrong guess launches a stranger's app. Precision over
 * recall — no match is better than the wrong app, and the caller reports the miss.
 *
 * ── PHASE A-09: A TIE IS NO LONGER A GUESS ──────────────────────────────────
 * The ranking above could still pick between *several different apps*: with
 * Chrome and Chrome Beta installed, "open chrome" (or a truncated transcript of
 * "YouTube Music" that only reached "you") matched two apps and the shortest label
 * silently won. [bestMatch] therefore no longer decides for the caller: it is kept
 * only for the historical tests, and [resolve] — the API the handler uses — says
 * out loud which case it is. A non-exact tier with two or more candidates is
 * [AppResolution.Ambiguous], and the caller must ask the user instead of launching.
 *
 * WHY EXACT IS STILL ALLOWED TO TIE-BREAK: two entries with the *same* label
 * ("Same" from two packages) are the same words to the user; no question ARIA can
 * ask would distinguish them, and the card would show two identical rows. That
 * case keeps the pre-existing, deterministic package-name tie-break.
 *
 * ── LIMITATION (documented in docs/PHASE6.md) ────────────────────────────────
 * ARIA only sees apps that expose a launcher activity and are visible under
 * Android 11+ package-visibility rules (see the `<queries>` block in the
 * manifest). It never asks for `QUERY_ALL_PACKAGES`.
 */
data class AppEntry(
    /** The package id, e.g. `com.google.android.apps.maps`. */
    val packageName: String,
    /** The launcher label the user actually sees, e.g. "Maps". */
    val label: String
)

/**
 * PHASE A-09 — the outcome of one lookup, as a type so a caller cannot grab the
 * wrong field (or forget that "several apps match" is a possible answer).
 *
 * [Exact] and [Unique] are both "launch this one"; they are kept apart because the
 * policy treats them differently when it is explained to the user (an exact name is
 * unambiguous by definition, a unique prefix/contains match is the only candidate).
 */
sealed interface AppResolution {

    /** The spoken name *is* this app's label (case-insensitive). Launch it. */
    data class Exact(val entry: AppEntry) : AppResolution

    /** Exactly one app matched a non-exact tier. Launch it. */
    data class Unique(val entry: AppEntry) : AppResolution

    /**
     * Two or more apps matched the winning non-exact tier. Nothing may be
     * launched: the caller must ask which one.
     *
     * [ranked] is the FULL winning tier, ordered deterministically (shortest label
     * first, then package name). Display code caps it; carrying the whole tier keeps
     * "and 2 more" truthful.
     */
    data class Ambiguous(val ranked: List<AppEntry>) : AppResolution

    /** No app matched at any tier. */
    data object None : AppResolution
}

/** One ranking outcome, kept as a type so a caller cannot grab the wrong field. */
object AppNameMatcher {

    /**
     * PHASE A-09 — decides which app (if any) [spokenName] means, and never picks
     * between several apps on the user's behalf.
     *
     * The winning tier is the first non-empty one, exactly as before: a single
     * exact match beats ten prefix matches, and the tiers are never compared with
     * each other.
     *
     * @param spokenName raw speech; compared case-insensitively after trimming.
     */
    fun resolve(spokenName: String, candidates: List<AppEntry>): AppResolution {
        val wanted = spokenName.trim().lowercase()
        if (wanted.isEmpty()) return AppResolution.None

        val labelled = usable(candidates)
        val exact = labelled.filter { (_, lower) -> lower == wanted }
        if (exact.isNotEmpty()) {
            // Same-label entries are indistinguishable to the user, so the
            // deterministic tie-break is still the honest answer here.
            return AppResolution.Exact(rankWithinTier(exact).first())
        }

        for (tier in nonExactTiers(labelled, wanted)) {
            if (tier.isEmpty()) continue
            val ranked = rankWithinTier(tier)
            return if (ranked.size == 1) {
                AppResolution.Unique(ranked.single())
            } else {
                AppResolution.Ambiguous(ranked)
            }
        }

        return AppResolution.None
    }

    /**
     * PHASE 6 — the historical single-answer API.
     *
     * DEPRECATED IN SPIRIT, KEPT IN CODE: it cannot express "several apps match",
     * so it silently returns the top-ranked candidate — the very defect A-09
     * fixes. [AppActionHandler] uses [resolve] instead; this remains only for the
     * tests that pin the ranking itself, and for any future caller that genuinely
     * wants "the best one, whatever it costs".
     */
    fun bestMatch(spokenName: String, candidates: List<AppEntry>): AppEntry? =
        when (val resolution = resolve(spokenName, candidates)) {
            is AppResolution.Exact -> resolution.entry
            is AppResolution.Unique -> resolution.entry
            is AppResolution.Ambiguous -> resolution.ranked.first()
            AppResolution.None -> null
        }

    /** Candidates that can be launched at all: a non-blank package and label. */
    private fun usable(candidates: List<AppEntry>): List<Pair<AppEntry, String>> = candidates
        .filter { it.packageName.isNotBlank() }
        .map { it to it.label.trim().lowercase() }
        .filter { (_, lower) -> lower.isNotEmpty() }

    private fun nonExactTiers(
        labelled: List<Pair<AppEntry, String>>,
        wanted: String
    ): List<List<Pair<AppEntry, String>>> = listOf(
        labelled.filter { (_, lower) -> lower.startsWith(wanted) },
        labelled.filter { (_, lower) -> lower.contains(wanted) }
    )

    /**
     * Shortest label, then package name: deterministic across devices whose
     * `PackageManager` returns activities in a different order.
     *
     * Returns [AppEntry] values, not the internal `(entry, lowercaseLabel)` pairs:
     * the pair exists only so the tiers can be filtered cheaply, and letting it
     * escape this file is how a `Pair` ends up where an `AppEntry` was meant.
     */
    private fun rankWithinTier(tier: List<Pair<AppEntry, String>>): List<AppEntry> =
        tier.sortedWith(
            compareBy<Pair<AppEntry, String>> { (_, lower) -> lower.length }
                .thenBy { (entry, _) -> entry.packageName }
        ).map { (entry, _) -> entry }
}
