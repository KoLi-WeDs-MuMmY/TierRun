package com.tierrun.app.data

import android.content.Context
import com.tierrun.app.core.DeviceProfiler
import com.tierrun.app.core.GgufFormatException
import com.tierrun.app.core.GgufParser
import com.tierrun.app.model.ModelRecord
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Small JSON-backed library of downloaded models. Tensor data stays on disk, never in this store. */
class ModelStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun modelsDir(): File {
        val dir = DeviceProfiler.modelDirectory(appContext)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    @Synchronized
    fun list(): List<ModelRecord> {
        val raw = prefs.getString(KEY_MODELS, null) ?: return emptyList()
        val out = ArrayList<ModelRecord>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val record = fromJson(obj)
                if (File(record.path).isFile) out += record
            }
        }
        return out.sortedByDescending { it.addedAt }
    }

    @Synchronized
    fun get(id: String): ModelRecord? = list().firstOrNull { it.id == id }

    @Synchronized
    fun upsert(record: ModelRecord) {
        val all = list().filter { it.id != record.id }.toMutableList()
        all.add(record)
        save(all)
    }

    @Synchronized
    fun remove(record: ModelRecord) {
        runCatching { File(record.path).delete() }
        runCatching { File(record.path + ".part").delete() }
        save(list().filter { it.id != record.id })
    }

    /** Parses the GGUF directory and creates a library record. Throws if the file is not a valid GGUF. */
    fun importFile(file: File, repoId: String?, sourceUrl: String, displayName: String? = null): ModelRecord {
        val info = GgufParser.parse(file)
        if (info.tensorCount == 0) throw GgufFormatException("The GGUF file has no tensors.")
        val quant = info.quant.takeUnless { it == "unknown" || it.isBlank() }
            ?: GgufParser.quantFromFileName(file.name)
            ?: "GGUF"
        val base = file.nameWithoutExtension
        val title = displayName?.takeIf { it.isNotBlank() } ?: info.modelName.takeIf { it.isNotBlank() } ?: base
        val record = ModelRecord(
            id = sha256("${file.absolutePath}:${file.length()}:${file.lastModified()}"),
            displayName = title,
            fileName = file.name,
            path = file.absolutePath,
            sizeBytes = file.length(),
            repoId = repoId,
            sourceUrl = sourceUrl,
            quant = quant,
            architecture = info.architecture,
            isMoE = info.isMoE,
            blockCount = info.blockCount,
            embeddingLength = info.embeddingLength,
            headCount = info.headCount,
            headCountKv = info.headCountKv,
            keyLength = info.keyLength,
            valueLength = info.valueLength,
            expertCount = info.expertCount,
            expertUsedCount = info.expertUsedCount,
            contextLength = info.contextLength,
            tensorBytes = info.tensorBytes,
            hotTensorBytes = info.hotTensorBytes,
            coldTensorBytes = info.coldTensorBytes,
            otherBytes = info.otherBytes,
            tensorCount = info.tensorCount,
            hotTensorCount = info.hotTensorCount,
            coldTensorCount = info.coldTensorCount,
            addedAt = System.currentTimeMillis(),
        )
        upsert(record)
        return record
    }

    private fun save(records: List<ModelRecord>) {
        val array = JSONArray()
        records.sortedBy { it.addedAt }.forEach { array.put(toJson(it)) }
        prefs.edit().putString(KEY_MODELS, array.toString()).apply()
    }

    private fun toJson(r: ModelRecord): JSONObject = JSONObject()
        .put("id", r.id)
        .put("displayName", r.displayName)
        .put("fileName", r.fileName)
        .put("path", r.path)
        .put("sizeBytes", r.sizeBytes)
        .put("repoId", r.repoId ?: JSONObject.NULL)
        .put("sourceUrl", r.sourceUrl)
        .put("quant", r.quant)
        .put("architecture", r.architecture)
        .put("isMoE", r.isMoE)
        .put("blockCount", r.blockCount)
        .put("embeddingLength", r.embeddingLength)
        .put("headCount", r.headCount)
        .put("headCountKv", r.headCountKv)
        .put("keyLength", r.keyLength)
        .put("valueLength", r.valueLength)
        .put("expertCount", r.expertCount)
        .put("expertUsedCount", r.expertUsedCount)
        .put("contextLength", r.contextLength)
        .put("tensorBytes", r.tensorBytes)
        .put("hotTensorBytes", r.hotTensorBytes)
        .put("coldTensorBytes", r.coldTensorBytes)
        .put("otherBytes", r.otherBytes)
        .put("tensorCount", r.tensorCount)
        .put("hotTensorCount", r.hotTensorCount)
        .put("coldTensorCount", r.coldTensorCount)
        .put("addedAt", r.addedAt)

    private fun fromJson(o: JSONObject): ModelRecord = ModelRecord(
        id = o.getString("id"),
        displayName = o.optString("displayName"),
        fileName = o.getString("fileName"),
        path = o.getString("path"),
        sizeBytes = o.optLong("sizeBytes"),
        repoId = if (o.isNull("repoId")) null else o.optString("repoId").takeIf { it.isNotBlank() },
        sourceUrl = o.optString("sourceUrl"),
        quant = o.optString("quant", "GGUF"),
        architecture = o.optString("architecture", "unknown"),
        isMoE = o.optBoolean("isMoE", false),
        blockCount = o.optInt("blockCount"),
        embeddingLength = o.optInt("embeddingLength"),
        headCount = o.optInt("headCount"),
        headCountKv = o.optInt("headCountKv"),
        keyLength = o.optInt("keyLength"),
        valueLength = o.optInt("valueLength"),
        expertCount = o.optInt("expertCount"),
        expertUsedCount = o.optInt("expertUsedCount"),
        contextLength = o.optInt("contextLength"),
        tensorBytes = o.optLong("tensorBytes"),
        hotTensorBytes = o.optLong("hotTensorBytes"),
        coldTensorBytes = o.optLong("coldTensorBytes"),
        otherBytes = o.optLong("otherBytes"),
        tensorCount = o.optInt("tensorCount"),
        hotTensorCount = o.optInt("hotTensorCount"),
        coldTensorCount = o.optInt("coldTensorCount"),
        addedAt = o.optLong("addedAt"),
    )

    private fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    companion object {
        private const val PREFS = "tierrun_library"
        private const val KEY_MODELS = "models_v1"
    }
}
