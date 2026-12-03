package com.example.aria.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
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
}
