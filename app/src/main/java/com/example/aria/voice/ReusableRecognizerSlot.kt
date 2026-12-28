package com.example.aria.voice

/**
 * Owns one reusable recognizer handle and provides an explicit, testable reset.
 * The platform manager supplies the create/destroy operations; this class keeps
 * the exactly-once destroy/recreate decision independent of Android.
 */
internal class ReusableRecognizerSlot<T>(
    private val create: () -> T,
    private val destroy: (T) -> Unit
) {
    private var current: T? = null

    val hasInstance: Boolean
        get() = current != null

    val existing: T?
        get() = current

    fun getOrCreate(recreate: Boolean = false): T {
        if (recreate) destroyCurrent()
        // PHASE A-08: `create()` may throw (a vendor recognizer constructor can).
        // Nothing is assigned when it does, so no half-built handle is ever cached
        // and the next explicit start really does try again from scratch instead
        // of reusing a poisoned slot. The exception is contained by the caller.
        return current ?: create().also { current = it }
    }

    fun recreate(): T = recreateWith(create)

    /**
     * Destroys the old handle and creates a replacement using the supplied path.
     * This is used for the one system fallback; ordinary recovery keeps [create].
     */
    fun recreateWith(create: () -> T): T {
        destroyCurrent()
        return create().also { current = it }
    }

    fun release() {
        destroyCurrent()
    }

    private fun destroyCurrent() {
        val previous = current
        // Clear first: if a vendor destroy throws, a later explicit start must
        // not reuse a handle whose destruction may have failed.
        current = null
        previous?.let(destroy)
    }
}
