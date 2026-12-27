package com.example.aria.audit

import kotlinx.coroutines.CompletableDeferred

/** In-memory JVM fake. Entries are returned in append order. */
class FakeAuditLog : AuditLog {

    val entries: MutableList<AuditEntry> = mutableListOf()

    /** Set to make the next append fail; the ViewModel must continue the command. */
    var appendFailure: Throwable? = null

    /** Optional deterministic suspension point for non-blocking-write tests. */
    var appendDeferred: CompletableDeferred<Unit>? = null

    var appendCount: Int = 0
        private set

    private var nextId = 1L

    override suspend fun append(entry: AuditEntry): AuditEntry {
        appendCount++
        appendDeferred?.await()
        appendFailure?.let { throw it }
        val stored = entry.copy(id = nextId++)
        synchronized(entries) { entries += stored }
        return stored
    }

    override suspend fun load(): List<AuditEntry> = synchronized(entries) { entries.toList() }
}
