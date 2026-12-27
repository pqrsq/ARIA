package com.example.aria.audit

import com.example.aria.actions.Assurance
import com.example.aria.ui.InputSource
import com.example.aria.voice.SpeechError
import com.example.aria.voice.TtsError
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** Default retention: 1,000 entries; at the limit rotate to the newest 500 plus the new one. */
const val MAX_AUDIT_ENTRIES: Int = 1_000
const val AUDIT_ROTATION_KEEP: Int = 500
const val AUDIT_FILE_NAME: String = "audit.jsonl"
const val AUDIT_TEMP_FILE_NAME: String = "audit.jsonl.tmp"
/** Stable, transcript-free lock/high-water file; never rotated with the JSONL. */
const val AUDIT_LOCK_FILE_NAME: String = "audit.jsonl.lock"

/**
 * App-private JSONL adapter for [AuditLog].
 *
 * Normal writes append one UTF-8 JSON object and a newline, then flush and sync
 * the file. The target is never deleted before an append or rotation. If a
 * process dies during an append, the next append removes only an incomplete
 * final line (using RandomAccessFile.setLength, not delete-then-recreate), and
 * [load] simply ignores malformed lines while retaining earlier valid entries.
 *
 * At [MAX_AUDIT_ENTRIES], rotation writes the newest [AUDIT_ROTATION_KEEP]
 * entries plus the new entry to `audit.jsonl.tmp` and atomically replaces the
 * target where supported. This bounds the file without rewriting it on every
 * ordinary command. The trade-off is deliberate loss of older audit evidence at
 * rotation; see docs/PHASE-AUDIT-LOG.md.
 *
 * A stable `audit.jsonl.lock` file serialises cooperating processes and stores
 * only an eight-byte high-water id. It contains no transcript or decision data.
 * The small flat-JSON codec lives here, rather than in the ViewModel, so the
 * adapter can be tested on a plain JVM without Android's org.json stubs. It
 * supports strings, numbers, booleans, null, arrays and objects while decoding;
 * the writer emits only the flat schema below. No audit content is logged.
 */
class FileAuditLog(
    private val directory: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxEntries: Int = MAX_AUDIT_ENTRIES,
    private val rotationKeep: Int = AUDIT_ROTATION_KEEP
) : AuditLog {

    init {
        require(maxEntries > 1) { "maxEntries must be greater than one" }
        require(rotationKeep in 1 until maxEntries) {
            "rotationKeep must be at least one and smaller than maxEntries"
        }
    }

    val file: File get() = File(directory, AUDIT_FILE_NAME)
    val temporaryFile: File get() = File(directory, AUDIT_TEMP_FILE_NAME)
    val lockFile: File get() = File(directory, AUDIT_LOCK_FILE_NAME)

    override suspend fun append(entry: AuditEntry): AuditEntry = withContext(ioDispatcher) {
        fileMutex.withLock {
            withFileLock { channel ->
                val prepared = prepareForAppend()
                val maximum = maxOf(
                    readHighWater(channel),
                    prepared.maximumId,
                    prepared.entries.maxOfOrNull { it.id } ?: 0L
                )
                check(maximum < Long.MAX_VALUE) { "Audit entry ID space exhausted" }
                // The stable file lock serialises cooperating processes. The
                // high-water mark survives rotation and reopen; the file scan
                // also recovers if a process died after the JSONL write but
                // before updating that mark.
                val stored = entry.copy(id = maximum + 1L)

                if (prepared.entries.size >= maxEntries) {
                    val retained = prepared.entries.takeLast(rotationKeep) + stored
                    writeAtomically(retained)
                } else {
                    val separator = if (prepared.needsSeparator) "\n" else ""
                    val bytes = (separator + AuditJson.encode(stored) + "\n").toByteArray(Charsets.UTF_8)
                    FileOutputStream(file, true).use { output ->
                        output.write(bytes)
                        output.flush()
                        output.fd.sync()
                    }
                }
                // Publish the high-water mark only after the JSONL write has
                // completed. If this fails, the next writer recovers the ID
                // from the JSONL instead of risking a duplicate.
                writeHighWater(channel, stored.id)
                stored
            }
        }
    }

    override suspend fun load(): List<AuditEntry> = withContext(ioDispatcher) {
        fileMutex.withLock {
            withFileLock {
                if (file.isFile) {
                    decodeEntries(String(file.readBytes(), Charsets.UTF_8)).takeLast(maxEntries)
                } else {
                    emptyList()
                }
            }
        }
    }

    /** Holds a stable lock across processes; the lock file is never replaced. */
    private fun <T> withFileLock(block: (FileChannel) -> T): T {
        directory.mkdirs()
        return FileChannel.open(
            lockFile.toPath(),
            StandardOpenOption.CREATE,
            StandardOpenOption.READ,
            StandardOpenOption.WRITE
        ).use { channel ->
            val lock = channel.lock()
            try {
                block(channel)
            } finally {
                lock.release()
            }
        }
    }

    private fun readHighWater(channel: FileChannel): Long {
        if (channel.size() < 8L) return 0L
        val buffer = ByteBuffer.allocate(8)
        channel.position(0L)
        while (buffer.hasRemaining()) {
            if (channel.read(buffer) < 0) return 0L
        }
        buffer.flip()
        return buffer.getLong().coerceAtLeast(0L)
    }

    private fun writeHighWater(channel: FileChannel, id: Long) {
        val buffer = ByteBuffer.allocate(8).putLong(id)
        buffer.flip()
        channel.position(0L)
        while (buffer.hasRemaining()) {
            val written = channel.write(buffer)
            if (written <= 0) throw IOException("Could not update audit high-water mark")
        }
        channel.truncate(8L)
        channel.force(true)
    }

    /**
     * Returns valid entries, the highest syntactically readable id, and whether
     * a valid final object needs a newline before the next append. Tail recovery
     * works in bytes: a UTF-8 transcript before a truncated tail must not make
     * the truncation offset a character count.
     */
    private fun prepareForAppend(): AppendPreparation {
        if (!file.isFile) return AppendPreparation(emptyList(), 0L, false)
        val bytes = file.readBytes()
        if (bytes.isEmpty()) return AppendPreparation(emptyList(), 0L, false)

        var lastNewline = -1
        for (index in bytes.indices) {
            if (bytes[index] == '\n'.code.toByte()) lastNewline = index
        }
        if (lastNewline == bytes.lastIndex) {
            val raw = String(bytes, Charsets.UTF_8)
            return AppendPreparation(decodeEntries(raw), maximumId(raw), false)
        }

        val tailStart = lastNewline + 1
        val tail = String(bytes, tailStart, bytes.size - tailStart, Charsets.UTF_8)
        if (tail.isNotBlank() && AuditJson.decode(tail.removeSuffix("\r")) != null) {
            // The last complete object survived without its newline. Preserve
            // it and add only the separator before the next object.
            val raw = String(bytes, Charsets.UTF_8)
            return AppendPreparation(decodeEntries(raw), maximumId(raw), true)
        }

        // A partial final object is not evidence. Truncate exactly the bytes
        // after the previous newline; all earlier bytes remain untouched.
        RandomAccessFile(file, "rw").use { random -> random.setLength(tailStart.toLong()) }
        val retainedBytes = bytes.copyOf(tailStart)
        val retained = String(retainedBytes, Charsets.UTF_8)
        return AppendPreparation(decodeEntries(retained), maximumId(retained), false)
    }

    private fun decodeEntries(raw: String): List<AuditEntry> = raw.split('\n').mapNotNull { line ->
        val clean = line.removeSuffix("\r")
        if (clean.isBlank()) null else AuditJson.decode(clean)
    }

    /** Includes ids in otherwise unusable rows so a corrupt row cannot cause reuse. */
    private fun maximumId(raw: String): Long = raw.split('\n').mapNotNull { line ->
        AuditJson.idOf(line.removeSuffix("\r"))
    }.maxOrNull() ?: 0L

    private fun writeAtomically(entries: List<AuditEntry>) {
        directory.mkdirs()
        val bytes = entries.joinToString(separator = "") { AuditJson.encode(it) + "\n" }
            .toByteArray(Charsets.UTF_8)
        FileOutputStream(temporaryFile, false).use { output ->
            output.write(bytes)
            output.flush()
            output.fd.sync()
        }
        // The target is replaced only after the complete temporary file has
        // been synced. It is never deleted first.
        moveIntoPlace(temporaryFile, file)
    }

    /** Atomic replacement where supported; never delete the target first. */
    private fun moveIntoPlace(temporary: File, target: File) {
        try {
            Files.move(
                temporary.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (notAtomic: AtomicMoveNotSupportedException) {
            Files.move(
                temporary.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    private data class AppendPreparation(
        val entries: List<AuditEntry>,
        val maximumId: Long,
        val needsSeparator: Boolean
    )

    companion object {
        // Avoid overlapping FileLock attempts between adapter instances in one
        // JVM. The stable file lock below is the cross-process exclusion.
        private val fileMutex = Mutex()
    }
}

/** Minimal JSON codec confined to the Android/file adapter. */
private object AuditJson {

    /** Reads only the allocator field, including from a row this build cannot decode. */
    fun idOf(line: String): Long? {
        if (line.isBlank()) return null
        val value = try {
            JsonReader(line).parseObject().long("id")
        } catch (_: RuntimeException) {
            null
        }
        return value?.takeIf { it > 0L }
    }

    fun encode(entry: AuditEntry): String {
        val fields = mutableListOf<String>()
        fields += "\"schemaVersion\":1"
        fields += "\"id\":${entry.id}"
        fields += "\"timestampMillis\":${entry.timestampMillis}"
        fields += stringField("event", entry.event.name)
        fields += stringField("decision", entry.decision.name)
        fields += stringField("source", entry.source.name)
        fields += stringField("rawText", entry.rawText)
        fields += stringField("commandType", entry.commandType)
        fields += nullableStringField("resultType", entry.resultType?.name)
        fields += nullableStringField("assurance", entry.assurance?.name)
        fields += "\"sideEffectDispatched\":${entry.sideEffectDispatched}"
        fields += stringField("message", entry.message)
        fields += nullableStringField("decisionText", entry.decisionText)
        fields += nullableStringField("speechError", entry.speechError?.name)
        fields += nullableStringField("ttsError", entry.ttsError?.name)
        fields += "\"boundaryContained\":${entry.boundaryContained}"
        return fields.joinToString(prefix = "{", postfix = "}")
    }

    fun decode(line: String): AuditEntry? {
        val objectValue = try {
            JsonReader(line).parseObject()
        } catch (_: RuntimeException) {
            return null
        }
        val id = objectValue.long("id") ?: return null
        val timestamp = objectValue.long("timestampMillis") ?: return null
        if (id <= 0L || timestamp < 0L) return null
        val event = enumByName(AuditEvent.values(), objectValue["event"]) ?: return null
        val source = enumByName(InputSource.values(), objectValue["source"]) ?: return null
        val rawText = objectValue.string("rawText") ?: objectValue.string("rawSpeech") ?: ""
        return AuditEntry(
            id = id,
            timestampMillis = timestamp,
            event = event,
            source = source,
            rawText = rawText,
            commandType = objectValue.string("commandType") ?: AuditEntry.NO_COMMAND,
            resultType = enumByName(AuditResultType.values(), objectValue["resultType"]),
            assurance = enumByName(Assurance.values(), objectValue["assurance"]),
            sideEffectDispatched = objectValue.boolean("sideEffectDispatched") ?: false,
            message = objectValue.string("message") ?: "",
            decisionText = objectValue.string("decisionText"),
            speechError = enumByName(SpeechError.values(), objectValue["speechError"]),
            ttsError = enumByName(TtsError.values(), objectValue["ttsError"]),
            boundaryContained = objectValue.boolean("boundaryContained") ?: false
        )
    }

    private fun stringField(name: String, value: String): String =
        "\"$name\":${quote(value)}"

    private fun nullableStringField(name: String, value: String?): String =
        if (value == null) "\"$name\":null" else stringField(name, value)

    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { char ->
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (char.code < 0x20 || char.code in 0xD800..0xDFFF) {
                        append("\\u")
                        append(char.code.toString(16).padStart(4, '0'))
                    } else {
                        append(char)
                    }
                }
            }
        }
        append('"')
    }

    private fun <T : Enum<T>> enumByName(values: Array<T>, value: Any?): T? =
        (value as? String)?.let { name -> values.firstOrNull { it.name == name } }

    private fun Map<String, Any?>.long(key: String): Long? =
        (this[key] as? JsonNumber)?.text?.toLongOrNull()

    private fun Map<String, Any?>.string(key: String): String? = this[key] as? String

    private fun Map<String, Any?>.boolean(key: String): Boolean? = this[key] as? Boolean
}

private data class JsonNumber(val text: String)

/** A small parser for the adapter's flat schema and forward-compatible unknown fields. */
private class JsonReader(private val input: String) {
    private var index = 0

    fun parseObject(): Map<String, Any?> {
        val result = readObject()
        skipWhitespace()
        if (index != input.length) fail()
        return result
    }

    private fun readObject(): Map<String, Any?> {
        skipWhitespace()
        expect('{')
        val result = linkedMapOf<String, Any?>()
        skipWhitespace()
        if (consume('}')) return result
        while (true) {
            skipWhitespace()
            val key = readString()
            skipWhitespace()
            expect(':')
            val value = readValue()
            if (result.containsKey(key)) fail()
            result[key] = value
            skipWhitespace()
            if (consume('}')) return result
            expect(',')
        }
    }

    private fun readArray(): List<Any?> {
        skipWhitespace()
        expect('[')
        val result = mutableListOf<Any?>()
        skipWhitespace()
        if (consume(']')) return result
        while (true) {
            result += readValue()
            skipWhitespace()
            if (consume(']')) return result
            expect(',')
        }
    }

    private fun readValue(): Any? {
        skipWhitespace()
        if (index >= input.length) fail()
        return when (input[index]) {
            '"' -> readString()
            '{' -> readObject()
            '[' -> readArray()
            't' -> { expectLiteral("true"); true }
            'f' -> { expectLiteral("false"); false }
            'n' -> { expectLiteral("null"); null }
            else -> readNumber()
        }
    }

    private fun readString(): String {
        skipWhitespace()
        expect('"')
        val result = StringBuilder()
        while (index < input.length) {
            when (val char = input[index++]) {
                '"' -> return result.toString()
                '\\' -> {
                    if (index >= input.length) fail()
                    when (val escaped = input[index++]) {
                        '"', '\\', '/' -> result.append(escaped)
                        'b' -> result.append('\b')
                        'f' -> result.append('\u000C')
                        'n' -> result.append('\n')
                        'r' -> result.append('\r')
                        't' -> result.append('\t')
                        'u' -> {
                            if (index + 4 > input.length) fail()
                            val hex = input.substring(index, index + 4)
                            val code = hex.toIntOrNull(16) ?: fail()
                            result.append(code.toChar())
                            index += 4
                        }
                        else -> fail()
                    }
                }
                else -> {
                    if (char.code < 0x20) fail()
                    result.append(char)
                }
            }
        }
        fail()
    }

    private fun readNumber(): JsonNumber {
        val start = index
        if (index < input.length && input[index] == '-') index++
        val integerStart = index
        while (index < input.length && input[index].isDigit()) index++
        if (integerStart == index) fail()
        if (index < input.length && input[index] == '.') {
            index++
            val fractionStart = index
            while (index < input.length && input[index].isDigit()) index++
            if (fractionStart == index) fail()
        }
        if (index < input.length && (input[index] == 'e' || input[index] == 'E')) {
            index++
            if (index < input.length && (input[index] == '+' || input[index] == '-')) index++
            val exponentStart = index
            while (index < input.length && input[index].isDigit()) index++
            if (exponentStart == index) fail()
        }
        return JsonNumber(input.substring(start, index))
    }

    private fun expectLiteral(literal: String) {
        if (!input.startsWith(literal, index)) fail()
        index += literal.length
    }

    private fun skipWhitespace() {
        while (index < input.length && input[index] in " \t\r\n") index++
    }

    private fun expect(char: Char) {
        skipWhitespace()
        if (index >= input.length || input[index] != char) fail()
        index++
    }

    private fun consume(char: Char): Boolean {
        skipWhitespace()
        if (index < input.length && input[index] == char) {
            index++
            return true
        }
        return false
    }

    private fun fail(): Nothing = throw IllegalArgumentException("Invalid audit JSON at $index")
}
