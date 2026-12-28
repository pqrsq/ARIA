package com.example.aria.voice

import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class ReusableRecognizerSlotTest {

    private data class FakeRecognizer(val id: Int)

    @Test
    fun `recovery destroys and recreates once then normal start reuses new recognizer`() {
        var created = 0
        val destroyed = mutableListOf<Int>()
        val slot = ReusableRecognizerSlot(
            create = { FakeRecognizer(++created) },
            destroy = { destroyed += it.id }
        )

        val beforeRecovery = slot.getOrCreate()
        val afterRecovery = slot.getOrCreate(recreate = true)

        assertNotSame(beforeRecovery, afterRecovery)
        assertEquals(2, created)
        assertEquals(listOf(beforeRecovery.id), destroyed)
        assertSame(afterRecovery, slot.getOrCreate())
        assertEquals(2, created)
        assertEquals(listOf(beforeRecovery.id), destroyed)
    }

    @Test
    fun `fallback replacement rethrows cancellation and leaves no reusable handle`() {
        var created = 0
        val slot = ReusableRecognizerSlot(
            create = { FakeRecognizer(++created) },
            destroy = { throw CancellationException("cancelled") }
        )
        slot.getOrCreate()
        var replacementCreated = false

        try {
            slot.recreateWith {
                replacementCreated = true
                FakeRecognizer(++created)
            }
            fail("CancellationException must escape")
        } catch (expected: CancellationException) {
            // Cancellation is control flow, not a recognizer failure to contain.
        }

        assertFalse(replacementCreated)
        assertFalse(slot.hasInstance)
        assertEquals(1, created)
    }
}
