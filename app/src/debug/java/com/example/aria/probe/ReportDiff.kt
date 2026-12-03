package com.example.aria.probe

/**
 * PHASE 1-DIAGNOSIS — the comparison itself.
 *
 * WHY THIS IS A SEPARATE FILE, AND A PURE FUNCTION: "what differs between the two
 * phones" is the only question this phase exists to answer, so the answer must be
 * produced by code that can be reasoned about and tested without either phone. It
 * takes two TEXTS and returns a table; it touches no Activity, no Context and no
 * audio.
 *
 * WHY IT PARSES THE EXPORTED TEXT AND NOT OBJECTS: the two reports come from two
 * different devices and, realistically, two different sessions, so the only thing
 * that can be in the same place at the same time is the text the owner exports.
 * Making the comparison read the same text the owner reads also means the screen
 * can never disagree with the file.
 *
 * THE PARSER IS DELIBERATELY FORGIVING. A line it cannot classify is DROPPED, not
 * reported as a difference: a field present on one phone and absent on the other
 * is usually an API-level difference, not the fault. Only keys found on BOTH sides
 * are compared, and the count of uncompared keys is shown so a gap is visible
 * instead of silently shrinking the table.
 *
 * NOTHING HERE IS MEASURED. It is a view of two texts the owner already has.
 */
object ReportDiff {

    /** A row where the two reports disagree. */
    data class Row(val section: String, val key: String, val left: String, val right: String)

    /**
     * Result of a comparison.
     *
     * [onlyLeft] and [onlyRight] are counted but not listed: with two different
     * Android versions there will be a handful, and every one of them would push
     * the interesting rows off the screen. The count says "there is more here"
     * without pretending each item is a finding.
     */
    data class Diff(
        val rows: List<Row>,
        val onlyLeft: Int,
        val onlyRight: Int,
        val compared: Int
    )

    /**
     * Compares two exported reports.
     *
     * Section headers are lines starting with "## " — that is the format
     * [DeviceInfoCollector.fullReport] writes. Everything else is either a
     * `key=value` line or prose, and prose is ignored.
     */
    fun compare(leftText: String, rightText: String): Diff {
        val left = parse(leftText)
        val right = parse(rightText)

        val rows = mutableListOf<Row>()
        var onlyLeft = 0
        var compared = 0

        for ((sectionKey, leftValue) in left) {
            val section = sectionKey.substringBefore('\u0000')
            val key = sectionKey.substringAfter('\u0000')
            val rightValue = right[sectionKey]
            if (rightValue == null) {
                onlyLeft++
                continue
            }
            compared++
            // Whitespace is normalised before comparing because a device name can
            // differ by a trailing space while being the same device, and that is
            // not a finding.
            if (normalise(leftValue) != normalise(rightValue)) {
                rows.add(Row(section, key, leftValue, rightValue))
            }
        }
        val onlyRight = right.keys.count { it !in left.keys }

        return Diff(rows, onlyLeft, onlyRight, compared)
    }

    /** Trims and collapses runs of whitespace so cosmetic spacing is not a finding. */
    private fun normalise(value: String): String =
        value.trim().replace(Regex("\\s+"), " ")

    /**
     * Reads one report into section-qualified key/value pairs.
     *
     * The composite key is "section\u0000key" — a NUL separator because neither a
     * header nor a key can contain one, so no naming scheme can collide with it.
     *
     * Lists are NOT split into elements: `input_devices=[a/b,c/d]` is compared as
     * one value and shown verbatim on both sides of an unequal row. That is
     * deliberate — the reader needs to see that the A56 lists an extra device, and
     * a whole-string row shows exactly that. Splitting would replace one readable
     * line with several index-based ones and make the ordering matter, which it
     * does not.
     */
    private fun parse(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var section = "?"

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue

            if (line.startsWith("## ")) {
                section = line.removePrefix("## ").trim()
                continue
            }

            val equals = line.indexOf('=')
            if (equals <= 0) continue

            val key = line.substring(0, equals).trim()
            val value = line.substring(equals + 1).trim()
            // A key with spaces is prose that happens to contain '='; real keys in
            // the report are single identifiers.
            if (key.contains(' ')) continue

            val composite = section + '\u0000' + key

            // A report section is written once, but a duplicate key must not throw
            // or silently win — it is kept first-wins and suffixed, so a repeated
            // section cannot quietly overwrite the first.
            if (out.containsKey(composite)) {
                out[composite + "#2"] = value
                continue
            }
            out[composite] = value
        }
        return out
    }

    /**
     * The comparison as the text the screen shows and the share sheet carries.
     *
     * Deliberately states its own limits: a reader who assumes this is a complete
     * diff would draw a conclusion the data does not support.
     */
    fun render(diff: Diff, leftLabel: String, rightLabel: String): String = buildString {
        appendLine("## DIFFERENCES")
        appendLine("compared=${diff.compared} fields, unequal=${diff.rows.size}")
        if (diff.onlyLeft > 0 || diff.onlyRight > 0) {
            appendLine("not comparable: ${diff.onlyLeft} only in $leftLabel, " +
                "${diff.onlyRight} only in $rightLabel (usually an OS-version gap)")
        }
        appendLine()
        if (diff.rows.isEmpty()) {
            appendLine("no differing fields among those present on both")
            return@buildString
        }
        diff.rows.forEach { row ->
            appendLine("${row.section} · ${row.key}")
            appendLine("  $leftLabel = ${row.left}")
            appendLine("  $rightLabel = ${row.right}")
        }
    }
}
