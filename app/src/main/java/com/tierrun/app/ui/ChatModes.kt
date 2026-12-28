package com.tierrun.app.ui

import androidx.compose.ui.graphics.Color

/**
 * Chat themes for different kinds of work. Each mode sets the system prompt and the accent and
 * surface of the chat, so code work looks like a small IDE and writing work looks like a page.
 */
enum class ChatMode(
    val id: String,
    val label: String,
    val tagline: String,
    val systemPrompt: String,
    val accent: Color,
    val bubble: Color,
    val mono: Boolean,
) {
    GENERAL(
        id = "general",
        label = "General",
        tagline = "Short answers for daily use",
        systemPrompt = "You are a helpful, concise assistant running locally on the user's phone. " +
            "Give clear answers. If you are unsure, say so.",
        accent = TierColors.Teal,
        bubble = Color(0xFF10131A),
        mono = false,
    ),
    CODE(
        id = "code",
        label = "Code",
        tagline = "IDE theme · code blocks and terse notes",
        systemPrompt = "You are a coding assistant running locally on the user's phone. " +
            "Answer like an IDE helper: short steps, exact code in fenced blocks, mention the language. " +
            "Do not repeat the question. If unsure, say so.",
        accent = TierColors.Violet,
        bubble = Color(0xFF0D1018),
        mono = true,
    ),
    WRITE(
        id = "write",
        label = "Write",
        tagline = "Clean prose · letters, notes, drafts",
        systemPrompt = "You are a writing assistant running locally on the user's phone. " +
            "Write clear, natural text. Use short sentences. Ask for the tone if it is not clear.",
        accent = TierColors.Gold,
        bubble = Color(0xFF14110D),
        mono = false,
    ),
    STUDY(
        id = "study",
        label = "Study",
        tagline = "Explain, quiz, and list key points",
        systemPrompt = "You are a study helper running locally on the user's phone. " +
            "Explain ideas step by step with simple words. Use short lists. End with one quick check question.",
        accent = TierColors.Sky,
        bubble = Color(0xFF0B1318),
        mono = false,
    );

    companion object {
        fun fromId(id: String?): ChatMode = entries.firstOrNull { it.id == id } ?: GENERAL
    }
}
