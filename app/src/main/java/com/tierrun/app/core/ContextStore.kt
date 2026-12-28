package com.tierrun.app.core

import android.content.Context
import com.tierrun.app.model.ChatTurn
import java.io.File

data class StoredContext(
    val summary: String = "",
    val archivedTurns: Int = 0,
    val romBytes: Long = 0L,
)

/**
 * Keeps the summary and the archived part of the conversation on storage (ROM). Only the summary
 * and recent turns sit in RAM. The archive is plain text and is loaded only when needed.
 */
class ContextStore(context: Context) {
    private val dir = File(context.filesDir, "context").apply { mkdirs() }

    fun load(modelId: String): StoredContext {
        val summaryFile = File(dir, "$modelId.summary.txt")
        val archiveFile = File(dir, "$modelId.archive.txt")
        val summary = runCatching { summaryFile.readText() }.getOrDefault("")
        val archive = runCatching { archiveFile.readText() }.getOrDefault("")
        val turns = archive.lineSequence().count { it.isNotBlank() }
        return StoredContext(
            summary = summary,
            archivedTurns = turns,
            romBytes = (if (summaryFile.isFile) summaryFile.length() else 0L) +
                (if (archiveFile.isFile) archiveFile.length() else 0L),
        )
    }

    fun save(modelId: String, summary: String, archivedTurns: List<ChatTurn>) {
        runCatching {
            if (summary.isBlank() && archivedTurns.isEmpty()) {
                clearFiles(modelId)
                return
            }
            if (summary.isNotBlank()) {
                File(dir, "$modelId.summary.txt").writeText(summary)
            }
            if (archivedTurns.isNotEmpty()) {
                val archiveFile = File(dir, "$modelId.archive.txt")
                val text = archivedTurns.joinToString("\n") { turn ->
                    "${turn.role}\t${turn.content.replace('\n', ' ')}"
                }
                archiveFile.appendText(if (archiveFile.exists() && archiveFile.length() > 0L) "\n$text" else text)
            }
        }
    }

    /** Reads the archived turns back from ROM. Call this only when the history is needed. */
    fun loadArchive(modelId: String): List<ChatTurn> {
        val file = File(dir, "$modelId.archive.txt")
        if (!file.isFile) return emptyList()
        return runCatching {
            file.readLines().filter { it.isNotBlank() }.mapNotNull { line ->
                val role = line.substringBefore('\t', "")
                val content = line.substringAfter('\t', "")
                if ((role == "user" || role == "assistant") && content.isNotBlank()) ChatTurn(role, content) else null
            }
        }.getOrDefault(emptyList())
    }

    fun clear(modelId: String) {
        runCatching { clearFiles(modelId) }
    }

    private fun clearFiles(modelId: String) {
        File(dir, "$modelId.summary.txt").delete()
        File(dir, "$modelId.archive.txt").delete()
    }
}
