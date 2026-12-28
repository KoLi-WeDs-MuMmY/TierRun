package com.tierrun.app.data

import com.tierrun.app.core.GgufParser
import com.tierrun.app.model.HfFile
import com.tierrun.app.model.HfRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class DirectDownload(
    val url: String,
    val fileName: String,
    val displayName: String,
)

class HuggingFaceClient(
    private val client: OkHttpClient = defaultClient(),
) {
    suspend fun search(query: String): List<HfRepo> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) throw IllegalArgumentException("Type a model name to search.")
        val url = "https://huggingface.co/api/models".toHttpUrl().newBuilder()
            .addQueryParameter("search", q)
            .addQueryParameter("filter", "gguf")
            .addQueryParameter("sort", "downloads")
            .addQueryParameter("direction", "-1")
            .addQueryParameter("limit", "20")
            .addQueryParameter("full", "true")
            .build()
        val body = getJson(url.toString())
        val array = JSONArray(body)
        val out = ArrayList<HfRepo>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.optBoolean("private", false)) continue
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
            val gatedRaw = obj.opt("gated")
            val gated = gatedRaw != null && gatedRaw != JSONObject.NULL && gatedRaw != false && gatedRaw.toString() != "false"
            out += HfRepo(
                id = id,
                downloads = obj.optLong("downloads"),
                likes = obj.optLong("likes"),
                gated = gated,
                pipelineTag = obj.optString("pipeline_tag").takeIf { it.isNotBlank() },
            )
        }
        out
    }

    suspend fun files(repoId: String): List<HfFile> = withContext(Dispatchers.IO) {
        if (!REPO_RE.matches(repoId)) throw IllegalArgumentException("Invalid Hugging Face repository id.")
        val url = "https://huggingface.co/api/models".toHttpUrl().newBuilder()
            .addPathSegments(repoId)
            .addPathSegment("tree")
            .addPathSegment("main")
            .addQueryParameter("recursive", "true")
            .build()
        val body = getJson(url.toString())
        val array = JSONArray(body)
        val out = ArrayList<HfFile>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.optString("type", "file") != "file") continue
            val path = obj.optString("path")
            val lower = path.lowercase()
            if (!lower.endsWith(".gguf")) continue
            if (isAuxiliaryGguf(lower)) continue
            if (isSplitGguf(lower)) continue
            val lfs = obj.optJSONObject("lfs")
            val size = lfs?.optLong("size", 0L)?.takeIf { it > 0L } ?: obj.optLong("size", 0L)
            if (size <= 0L) continue
            out += HfFile(
                path = path,
                sizeBytes = size,
                downloadUrl = resolveUrl(repoId, path),
                quant = GgufParser.quantFromFileName(path.substringAfterLast('/')) ?: "GGUF",
            )
        }
        out.sortedBy { it.sizeBytes }
    }

    private fun getJson(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw httpError(response.code)
            return response.body?.string() ?: throw IOException("Hugging Face returned an empty response.")
        }
    }

    private fun httpError(code: Int): IOException = when (code) {
        401, 403 -> IOException("This repository is gated or private. TierRun does not send a Hugging Face token.")
        404 -> IOException("Repository or file was not found on Hugging Face.")
        429 -> IOException("Hugging Face rate limit reached. Wait a minute and try again.")
        else -> IOException("Hugging Face returned HTTP $code.")
    }

    companion object {
        const val USER_AGENT = "TierRun/1.0 (Android)"
        private val REPO_RE = Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$")
        private val SPLIT_RE = Regex("-\\d{5}-of-\\d{5}\\.gguf$")

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        fun isSplitGguf(path: String): Boolean = SPLIT_RE.containsMatchIn(path.lowercase())

        /**
         * Vision projectors, multi-token-prediction draft heads and calibration files are GGUF
         * files, but they are not full chat models. Listing them with "26B" and a small size
         * confuses users, so they are skipped.
         */
        fun isAuxiliaryGguf(path: String): Boolean {
            val lower = path.lowercase()
            val name = lower.substringAfterLast('/')
            if (lower.contains("mmproj") || lower.contains("projector")) return true
            if (lower.contains("/mtp/") || name.startsWith("mtp-") || name.contains("-mtp.") || name.contains("_mtp.")) return true
            if (name.contains("dflash") || name.contains("draft") || name.contains("imatrix") || name.contains("lora")) return true
            return false
        }

        fun resolveUrl(repoId: String, path: String): String {
            val builder = "https://huggingface.co".toHttpUrl().newBuilder()
            repoId.split('/').filter { it.isNotBlank() }.forEach { builder.addPathSegment(it) }
            builder.addPathSegment("resolve").addPathSegment("main")
            path.split('/').filter { it.isNotBlank() }.forEach { builder.addPathSegment(it) }
            return builder.build().toString()
        }

        /** Accepts only HTTPS links that point directly to a .gguf file. */
        fun parseDirectUrl(raw: String): DirectDownload {
            val url = raw.trim().toHttpUrlOrNull() ?: throw IllegalArgumentException("Enter a valid URL.")
            if (!url.isHttps) throw IllegalArgumentException("Use an HTTPS link. Plain HTTP is not allowed.")
            val last = url.pathSegments.lastOrNull { it.isNotBlank() }
                ?: throw IllegalArgumentException("The link has no file name.")
            if (!last.endsWith(".gguf", ignoreCase = true)) {
                throw IllegalArgumentException("The link must point directly to a .gguf file.")
            }
            val fileName = sanitizeFileName(last)
            return DirectDownload(
                url = url.toString(),
                fileName = fileName,
                displayName = last.removeSuffix(".gguf").removeSuffix(".GGUF"),
            )
        }

        fun sanitizeFileName(raw: String): String {
            var name = raw.substringAfterLast('/').substringAfterLast('\\')
            name = name.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.')
            if (name.isBlank()) name = "model.gguf"
            if (!name.endsWith(".gguf", ignoreCase = true)) name += ".gguf"
            if (name.length > 140) {
                val base = name.dropLast(5).take(120)
                name = base + ".gguf"
            }
            return name
        }

        fun hfFileName(repoId: String, path: String): String {
            val owner = repoId.substringBefore('/').ifBlank { "hf" }
            return sanitizeFileName("${owner}--${path.substringAfterLast('/')}")
        }
    }
}
