package com.tierrun.app.core

import com.tierrun.app.model.ChatTurn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextCompactorTest {
    private fun turn(role: String, chars: Int) = ChatTurn(role, "x".repeat(chars))

    @Test
    fun summaryStartsAtThirtyFivePercentOfContext() {
        val turns = listOf(turn("user", 400), turn("assistant", 400))
        val context = 2048
        val used = ContextCompactor.estimateTokens(turns)
        assertEquals((context * 0.35).toInt(), ContextCompactor.triggerTokens(context))
        assertFalse(used >= ContextCompactor.triggerTokens(context))
        assertFalse(ContextCompactor.shouldSummarise(turns, context))

        val many = (1..8).map { turn(if (it % 2 == 0) "assistant" else "user", 400) }
        assertTrue(ContextCompactor.shouldSummarise(many, context))
    }

    @Test
    fun ramAndRomSharesAreSixtyForty() {
        assertEquals(1228, ContextCompactor.ramBudgetTokens(2048))
        assertEquals(819, ContextCompactor.romBudgetTokens(2048))
        assertEquals(0.60, ContextCompactor.RAM_SHARE, 0.0001)
        assertEquals(0.40, ContextCompactor.ROM_SHARE, 0.0001)
    }

    @Test
    fun oldTurnsMoveToRomAndRecentTurnsStayInRam() {
        val turns = (0 until 10).map { turn(if (it % 2 == 0) "user" else "assistant", 40) }
        val (recent, older) = ContextCompactor.split(turns)

        assertEquals(ContextCompactor.KEEP_RECENT_TURNS, recent.size)
        assertEquals(6, older.size)
        assertEquals(turns.last(), recent.last())
        assertEquals(turns.first(), older.first())
    }

    @Test
    fun summaryIsShortAndMentionsBothRoles() {
        val turns = listOf(
            ChatTurn("user", "How do I reverse a list in Kotlin? " + "word ".repeat(60)),
            ChatTurn("assistant", "Use reversed(). " + "detail ".repeat(80)),
        )
        val summary = ContextCompactor.summarise(turns, maxChars = 400)

        assertTrue(summary.contains("User:"))
        assertTrue(summary.contains("Assistant:"))
        assertTrue(summary.length <= 400)
    }

    @Test
    fun usageFractionIsClamped() {
        assertEquals(0.0, ContextCompactor.usageFraction(emptyList(), 0), 0.0)
        assertEquals(1.0, ContextCompactor.usageFraction(listOf(turn("user", 100_000)), 512), 0.0)
    }
}
