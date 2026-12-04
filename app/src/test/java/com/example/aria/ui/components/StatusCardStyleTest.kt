package com.example.aria.ui.components

import com.example.aria.ui.AssistantStatus
import com.example.aria.ui.theme.AriaColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class StatusCardStyleTest {

    @Test
    fun notUnderstood_usesNeutralAccentRatherThanSuccessOrFailure() {
        val accent = AssistantStatus.NOT_UNDERSTOOD.accentColor()

        assertEquals(AriaColors.TextSecondary, accent)
        assertNotEquals(AriaColors.Success, accent)
        assertNotEquals(AriaColors.Error, accent)
    }
}
