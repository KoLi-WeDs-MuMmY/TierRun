package com.tierrun.app.core

import com.tierrun.app.model.ChatTurn
import kotlin.math.max

/**
 * Pure, unit-testable context manager rules.
 *
 * The prompt window is split 60:40 between RAM and ROM:
 *  - up to 60% of the context window stays in RAM as recent chat turns,
 *  - older turns (up to 40% of the window) are shortened into a summary and saved to ROM.
 *
 * When the estimated context use reaches 35% of the loaded context, the older half is summarised
 * automatically in the background. Older raw turns live on storage and are fetched only on demand.
 */
object ContextCompactor {
    /** Auto-summary starts after this share of the context window is used. */
    const val SUMMARY_TRIGGER_FRACTION = 0.35

    /** Share of the context window kept in RAM as recent turns. */
    const val RAM_SHARE = 0.60

    /** Share of the context window kept on ROM as summary and archive. */
    const val ROM_SHARE = 0.40

    /** Turns at the end of the chat that are always kept verbatim. */
    const val KEEP_RECENT_TURNS = 4

    fun estimateTokens(text: String): Int = if (text.isEmpty()) 0 else text.length / 4 + 1

    fun estimateTokens(turns: List<ChatTurn>): Int =
        28 + turns.sumOf { estimateTokens(it.content) + 8 }

    fun usageFraction(turns: List<ChatTurn>, contextSize: Int): Double {
        if (contextSize <= 0) return 0.0
        return (estimateTokens(turns).toDouble() / contextSize.toDouble()).coerceIn(0.0, 1.0)
    }

    fun triggerTokens(contextSize: Int): Int =
        max(64, (contextSize * SUMMARY_TRIGGER_FRACTION).toInt())

    fun shouldSummarise(turns: List<ChatTurn>, contextSize: Int): Boolean {
        if (contextSize <= 0) return false
        return estimateTokens(turns) >= triggerTokens(contextSize)
    }

    fun ramBudgetTokens(contextSize: Int): Int =
        max(32, (contextSize * RAM_SHARE).toInt())

    fun romBudgetTokens(contextSize: Int): Int =
        max(16, (contextSize * ROM_SHARE).toInt())

    /**
     * Splits the chat into the recent part kept in RAM and the older part that gets summarised
     * and archived to ROM. The newest turns stay in RAM.
     */
    fun split(turns: List<ChatTurn>): Pair<List<ChatTurn>, List<ChatTurn>> {
        val usable = turns.filter { it.role == "user" || it.role == "assistant" }
        if (usable.size <= KEEP_RECENT_TURNS) return Pair(usable, emptyList())
        val splitAt = (usable.size - KEEP_RECENT_TURNS).coerceAtLeast(1)
        return Pair(usable.drop(splitAt), usable.take(splitAt))
    }

    /**
     * Builds a short extractive summary without running the model, so it can happen in the
     * background without RAM spikes. Every archived turn leaves a short line with the key text.
     */
    fun summarise(turns: List<ChatTurn>, maxChars: Int = 1200): String {
        if (turns.isEmpty() || maxChars <= 0) return ""
        val limit = max(200, maxChars)
        val lines = ArrayList<String>()
        for (turn in turns) {
            val clean = turn.content.replace(Regex("\\s+"), " ").trim()
            if (clean.isEmpty()) continue
            val who = if (turn.role == "user") "User" else "Assistant"
            lines += "- $who: ${shorten(clean, 140)}"
        }
        val out = StringBuilder()
        for (line in lines) {
            if (out.length + line.length + 1 > limit) break
            if (out.isNotEmpty()) out.append('\n')
            out.append(line)
        }
        if (out.isEmpty() && lines.isNotEmpty()) out.append(shorten(lines.last(), limit))
        return out.toString()
    }

    private fun shorten(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        val cut = text.take(maxChars)
        val sentenceEnd = cut.lastIndexOfAny(charArrayOf('.', '!', '?', '\n'))
        val body = if (sentenceEnd > maxChars / 2) cut.take(sentenceEnd + 1) else cut
        return body.trimEnd() + " …"
    }
}
