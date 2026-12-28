package com.tierrun.app.ui

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tierrun.app.core.DeviceProfiler
import com.tierrun.app.core.Formatters
import com.tierrun.app.core.MemoryPlanner
import com.tierrun.app.data.DownloadRepository
import com.tierrun.app.data.HuggingFaceClient
import com.tierrun.app.data.ModelStore
import com.tierrun.app.download.DownloadService
import com.tierrun.app.engine.GenerationResult
import com.tierrun.app.engine.LlamaEngine
import com.tierrun.app.engine.LoadedModelInfo
import com.tierrun.app.model.ChatTurn
import com.tierrun.app.model.DeviceProfile
import com.tierrun.app.model.DownloadStatus
import com.tierrun.app.model.DownloadTask
import com.tierrun.app.model.HfFile
import com.tierrun.app.model.HfRepo
import com.tierrun.app.model.MemoryPlan
import com.tierrun.app.model.ModelRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

data class EngineUiState(
    val loading: Boolean = false,
    val loadingModelId: String? = null,
    val loadProgress: Float = 0f,
    val loadError: String? = null,
    val memoryNotice: String? = null,
    val generating: Boolean = false,
)

class AppViewModel(application: Application) : AndroidViewModel(application), ComponentCallbacks2 {
    private val appContext: Context = application.applicationContext
    private val store = ModelStore(appContext)
    private val hf = HuggingFaceClient()
    private val engine = LlamaEngine()
    private val settings = appContext.getSharedPreferences("tierrun_settings", Context.MODE_PRIVATE)

    private val _tab = MutableStateFlow(0)
    val tab: StateFlow<Int> = _tab.asStateFlow()

    private val _device = MutableStateFlow(DeviceProfiler.scan(appContext))
    val device: StateFlow<DeviceProfile> = _device.asStateFlow()

    private val _models = MutableStateFlow(store.list())
    val models: StateFlow<List<ModelRecord>> = _models.asStateFlow()

    val downloads: StateFlow<Map<String, DownloadTask>> = DownloadRepository.tasks

    private val _plans = MutableStateFlow<Map<String, MemoryPlan>>(emptyMap())
    val plans: StateFlow<Map<String, MemoryPlan>> = _plans.asStateFlow()

    private val _contextLimit = MutableStateFlow(validatedContext(settings.getInt(KEY_CONTEXT, 2048)))
    val contextLimit: StateFlow<Int> = _contextLimit.asStateFlow()

    private val _hfQuery = MutableStateFlow("Qwen2.5-0.5B-Instruct-GGUF")
    val hfQuery: StateFlow<String> = _hfQuery.asStateFlow()

    private val _hfResults = MutableStateFlow<List<HfRepo>>(emptyList())
    val hfResults: StateFlow<List<HfRepo>> = _hfResults.asStateFlow()

    private val _hfLoading = MutableStateFlow(false)
    val hfLoading: StateFlow<Boolean> = _hfLoading.asStateFlow()

    private val _hfError = MutableStateFlow<String?>(null)
    val hfError: StateFlow<String?> = _hfError.asStateFlow()

    private val _selectedRepo = MutableStateFlow<String?>(null)
    val selectedRepo: StateFlow<String?> = _selectedRepo.asStateFlow()

    private val _repoFiles = MutableStateFlow<List<HfFile>>(emptyList())
    val repoFiles: StateFlow<List<HfFile>> = _repoFiles.asStateFlow()

    private val _filesLoading = MutableStateFlow(false)
    val filesLoading: StateFlow<Boolean> = _filesLoading.asStateFlow()

    private val _filesError = MutableStateFlow<String?>(null)
    val filesError: StateFlow<String?> = _filesError.asStateFlow()

    private val _directUrl = MutableStateFlow("")
    val directUrl: StateFlow<String> = _directUrl.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _loaded = MutableStateFlow<LoadedModelInfo?>(null)
    val loaded: StateFlow<LoadedModelInfo?> = _loaded.asStateFlow()

    private val _engineState = MutableStateFlow(EngineUiState())
    val engineState: StateFlow<EngineUiState> = _engineState.asStateFlow()

    private val _chat = MutableStateFlow<List<ChatTurn>>(emptyList())
    val chat: StateFlow<List<ChatTurn>> = _chat.asStateFlow()

    @Volatile
    private var stopRequest: String? = null

    @Volatile
    private var loadCancelled: Boolean = false
    private var watchdogJob: Job? = null
    private val seenCompleted = HashSet<String>()

    init {
        application.registerComponentCallbacks(this)
        recomputePlans()
        viewModelScope.launch {
            DownloadRepository.tasks.collect { tasks ->
                val newlyCompleted = tasks.values.filter {
                    it.status == DownloadStatus.COMPLETED && it.modelId != null && seenCompleted.add(it.id)
                }
                if (newlyCompleted.isNotEmpty()) refreshModels()
            }
        }
        viewModelScope.launch {
            while (isActive) {
                delay(2000L)
                reconcileDownloads()
            }
        }
    }

    /**
     * Clears download tasks that claim to be queued or running but that no download service owns.
     * This keeps a task left behind by a stopped service from blocking new downloads.
     */
    private fun reconcileDownloads() {
        val now = System.currentTimeMillis()
        DownloadRepository.tasks.value.values.forEach { task ->
            val active = task.status == DownloadStatus.QUEUED || task.status == DownloadStatus.RUNNING
            if (active && !DownloadService.ownsTask(task.id) && now - task.updatedAt > STALE_TASK_MS) {
                DownloadRepository.put(
                    task.copy(
                        status = DownloadStatus.FAILED,
                        bytesPerSecond = 0L,
                        error = "The download stopped. Tap Retry to resume.",
                        updatedAt = now,
                    ),
                )
            }
        }
    }

    // ------------------------------------------------------------------ navigation and device

    fun selectTab(index: Int) {
        _tab.value = index.coerceIn(0, 2)
    }

    fun refreshDevice() {
        _device.value = DeviceProfiler.scan(appContext)
        recomputePlans()
    }

    fun refreshMemoryOnly() {
        _device.value = DeviceProfiler.refreshMemory(appContext, _device.value)
        recomputePlans()
    }

    private fun recomputePlans() {
        val device = _device.value
        val limit = _contextLimit.value
        _plans.value = _models.value.associate { record ->
            record.id to MemoryPlanner.plan(device, MemoryPlanner.shapeOf(record), limit, record.contextLength)
        }
    }

    fun setContextLimit(limit: Int) {
        val valid = validatedContext(limit)
        if (valid == _contextLimit.value) return
        _contextLimit.value = valid
        settings.edit().putInt(KEY_CONTEXT, valid).apply()
        recomputePlans()
        if (engine.isLoaded()) {
            _actionMessage.value = "Context limit saved. Reload the model to apply it."
        }
    }

    // ------------------------------------------------------------------ library

    fun refreshModels() {
        _models.value = store.list()
        recomputePlans()
    }

    fun deleteModel(record: ModelRecord) {
        if (_engineState.value.loading || _engineState.value.generating) {
            _actionMessage.value = "Stop generation and wait for the model to finish loading first."
            return
        }
        if (engine.loaded?.modelId == record.id) unloadModel()
        store.remove(record)
        refreshModels()
    }

    // ------------------------------------------------------------------ model discovery and downloads

    fun onHfQueryChange(value: String) {
        _hfQuery.value = value
    }

    fun searchHf() {
        val query = _hfQuery.value.trim()
        if (query.isEmpty()) {
            _hfError.value = "Type a model name to search."
            return
        }
        viewModelScope.launch {
            _hfLoading.value = true
            _hfError.value = null
            _hfResults.value = emptyList()
            _selectedRepo.value = null
            _repoFiles.value = emptyList()
            _filesError.value = null
            try {
                val results = hf.search(query)
                _hfResults.value = results
                _selectedRepo.value = null
                _repoFiles.value = emptyList()
                _filesError.value = null
                if (results.isEmpty()) _hfError.value = "No GGUF repositories found. Try another name."
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _hfError.value = friendly(t)
            } finally {
                _hfLoading.value = false
            }
        }
    }

    fun selectRepo(repo: HfRepo) {
        if (_selectedRepo.value == repo.id) {
            _selectedRepo.value = null
            _repoFiles.value = emptyList()
            _filesError.value = null
            return
        }
        _selectedRepo.value = repo.id
        _repoFiles.value = emptyList()
        _filesError.value = null
        _filesLoading.value = true
        viewModelScope.launch {
            try {
                val files = hf.files(repo.id)
                if (_selectedRepo.value == repo.id) {
                    _repoFiles.value = files
                    if (files.isEmpty()) {
                        _filesError.value = "No single-file .gguf model found. Split files and mmproj files are not listed."
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (_selectedRepo.value == repo.id) _filesError.value = friendly(t)
            } finally {
                if (_selectedRepo.value == repo.id) _filesLoading.value = false
            }
        }
    }

    fun downloadHfFile(repo: HfRepo, file: HfFile) {
        val fileName = HuggingFaceClient.hfFileName(repo.id, file.path)
        val display = file.path.substringAfterLast('/').removeSuffix(".gguf").removeSuffix(".GGUF")
        startDownload(
            url = file.downloadUrl,
            fileName = fileName,
            displayName = display,
            repoId = repo.id,
            totalBytes = file.sizeBytes,
        )
    }

    fun onDirectUrlChange(value: String) {
        _directUrl.value = value
    }

    fun downloadDirectUrl() {
        val direct = try {
            HuggingFaceClient.parseDirectUrl(_directUrl.value)
        } catch (e: IllegalArgumentException) {
            _actionMessage.value = e.message ?: "Invalid URL."
            return
        }
        if (startDownload(direct.url, direct.fileName, direct.displayName, null, -1L)) {
            _directUrl.value = ""
        }
    }

    private fun startDownload(
        url: String,
        fileName: String,
        displayName: String,
        repoId: String?,
        totalBytes: Long,
    ): Boolean {
        reconcileDownloads()
        val safeName = HuggingFaceClient.sanitizeFileName(fileName)
        val dir = store.modelsDir()
        val dest = File(dir, safeName)
        val existing = store.list().firstOrNull { it.fileName == safeName || it.path == dest.absolutePath }
        if (existing != null) {
            _actionMessage.value = "This file is already in your library. Delete it first to download it again."
            return false
        }
        val inFlight = DownloadRepository.tasks.value.values.firstOrNull {
            it.id == url && (it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RUNNING)
        }
        if (inFlight != null) {
            _actionMessage.value = "This file is already in the download queue."
            return false
        }
        if (totalBytes > 0L) {
            val needed = totalBytes + STORAGE_RESERVE_BYTES
            val free = dir.usableSpace
            if (free in 1L until needed) {
                _actionMessage.value = "Not enough free storage. Need ${Formatters.bytes(needed - free)} more."
                return false
            }
        }
        val id = url
        val task = DownloadTask(
            id = id,
            url = url,
            destPath = dest.absolutePath,
            fileName = safeName,
            displayName = displayName.ifBlank { safeName.removeSuffix(".gguf") },
            repoId = repoId,
            totalBytes = totalBytes.coerceAtLeast(0L),
            downloadedBytes = 0L,
            status = DownloadStatus.QUEUED,
            updatedAt = System.currentTimeMillis(),
        )
        DownloadRepository.put(task)
        runCatching {
            DownloadService.start(
                context = appContext,
                id = task.id,
                url = task.url,
                destPath = task.destPath,
                fileName = task.fileName,
                displayName = task.displayName,
                repoId = task.repoId,
                totalBytes = totalBytes,
            )
        }.onFailure { error ->
            DownloadRepository.put(
                task.copy(
                    status = DownloadStatus.FAILED,
                    error = "Android could not start the download service: ${friendly(error)}",
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            _actionMessage.value = "Android could not start the download service."
        }
        _actionMessage.value = null
        return true
    }

    fun cancelDownload(id: String) {
        DownloadService.cancel(appContext, id)
    }

    fun retryDownload(task: DownloadTask) {
        val existing = task.totalBytes.takeIf { it > 0L } ?: -1L
        startDownload(task.url, task.fileName, task.displayName, task.repoId, existing)
    }

    fun dismissDownload(id: String) {
        val task = DownloadRepository.get(id) ?: return
        if (task.status == DownloadStatus.QUEUED || task.status == DownloadStatus.RUNNING) return
        DownloadRepository.remove(id)
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    // ------------------------------------------------------------------ engine

    fun loadModel(record: ModelRecord) {
        if (_engineState.value.loading || _engineState.value.generating) {
            _actionMessage.value = "Wait for the current load or stop generation first."
            return
        }
        if (!File(record.path).isFile) {
            _actionMessage.value = "Model file is missing. Download it again."
            refreshModels()
            return
        }
        val fresh = DeviceProfiler.refreshMemory(appContext, _device.value)
        _device.value = fresh
        val plan = MemoryPlanner.plan(fresh, MemoryPlanner.shapeOf(record), _contextLimit.value, record.contextLength)
        _plans.update { it + (record.id to plan) }
        if (!plan.canLoad) {
            _actionMessage.value = plan.reasons.firstOrNull() ?: "Not safe to load on this device right now."
            return
        }
        loadCancelled = false
        stopRequest = null
        _engineState.value = EngineUiState(loading = true, loadingModelId = record.id, loadProgress = 0f)
        _actionMessage.value = null
        viewModelScope.launch {
            try {
                val info = withContext(Dispatchers.IO) {
                    engine.load(
                        record = record,
                        plan = plan,
                        isCancelled = { loadCancelled },
                        onProgress = { progress ->
                            _engineState.update { if (it.loading) it.copy(loadProgress = progress) else it }
                        },
                    )
                }
                _loaded.value = info
                _chat.value = emptyList()
                _engineState.value = EngineUiState()
                _tab.value = 1
            } catch (c: CancellationException) {
                _engineState.value = EngineUiState()
                throw c
            } catch (t: Throwable) {
                _loaded.value = null
                val message = if (loadCancelled) {
                    "Load stopped because Android reported low memory. Close other apps and try again."
                } else {
                    describeEngineError(t)
                }
                _engineState.value = EngineUiState(loadError = message)
                _actionMessage.value = message
            }
        }
    }

    fun unloadModel() {
        if (_engineState.value.generating) {
            _actionMessage.value = "Stop generation before unloading the model."
            return
        }
        if (_engineState.value.loading) {
            loadCancelled = true
            return
        }
        engine.close()
        _loaded.value = null
        _chat.value = emptyList()
        _engineState.value = EngineUiState()
        stopRequest = null
    }

    fun clearChat() {
        if (_engineState.value.generating) {
            _actionMessage.value = "Stop generation before clearing the chat."
            return
        }
        _chat.value = emptyList()
    }

    fun stopGeneration() {
        if (_engineState.value.generating) stopRequest = "user"
    }

    fun sendMessage(raw: String) {
        val text = raw.trim()
        if (text.isEmpty() || _engineState.value.generating || _engineState.value.loading) return
        val info = engine.loaded ?: return
        val snapshot = DeviceProfiler.memorySnapshot(appContext)
        val plan = _plans.value[info.modelId]
        val low = snapshot.lowMemory || (snapshot.thresholdBytes > 0L && snapshot.availRamBytes <= snapshot.thresholdBytes)
        val tooLittleForBuffers = plan != null && snapshot.availRamBytes < plan.anonymousBytes + 64L * MemoryPlanner.MIB
        if (low || tooLittleForBuffers) {
            _engineState.update {
                it.copy(memoryNotice = "Not enough free RAM to generate safely. Close other apps, then try again.")
            }
            return
        }
        _engineState.update { it.copy(memoryNotice = null) }
        _chat.update { it + ChatTurn("user", text) + ChatTurn("assistant", "", stats = "thinking…") }

        val contextSize = plan?.contextSize ?: info.contextSize
        val maxNew = minOf(512, max(32, contextSize / 2))
        val promptBudget = max(64, contextSize - maxNew - 24)
        val (promptTurns, dropped) = buildPromptPairs(_chat.value.dropLast(1), promptBudget)
        stopRequest = null
        _engineState.update { it.copy(generating = true, memoryNotice = null) }

        watchdogJob?.cancel()
        watchdogJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(1000L)
                val snap = DeviceProfiler.memorySnapshot(appContext)
                if (snap.lowMemory || (snap.thresholdBytes > 0L && snap.availRamBytes <= snap.thresholdBytes)) {
                    stopRequest = "memory"
                    _engineState.update {
                        it.copy(memoryNotice = "Android reports low memory. Generation is stopping safely.")
                    }
                    break
                }
            }
        }

        viewModelScope.launch {
            var result: GenerationResult? = null
            var failure: String? = null
            try {
                result = withContext(Dispatchers.IO) {
                    engine.generate(
                        history = promptTurns,
                        maxNewTokens = maxNew,
                        stopReason = { stopRequest },
                        onToken = { piece -> appendToAssistant(piece) },
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                failure = describeEngineError(t)
            }
            watchdogJob?.cancel()
            watchdogJob = null
            finishGeneration(result, failure, dropped)
        }
    }

    private fun appendToAssistant(piece: String) {
        _chat.update { list ->
            if (list.isEmpty()) return@update list
            val last = list.last()
            if (last.role != "assistant") return@update list
            list.dropLast(1) + last.copy(content = last.content + piece)
        }
    }

    private fun finishGeneration(result: GenerationResult?, failure: String?, droppedTurns: Int) {
        val last = _chat.value.lastOrNull()
        if (result == null) {
            val message = failure ?: "Generation failed."
            if (last != null && last.role == "assistant") {
                val updated = if (last.content.isBlank()) {
                    last.copy(content = message, stats = "Error", isError = true)
                } else {
                    last.copy(stats = "Stopped by error", isError = true)
                }
                _chat.update { it.dropLast(1) + updated }
            }
        } else {
            val stats = buildString {
                if (result.outputs > 0) {
                    append(Formatters.speed(result.tokensPerSecond))
                    append(" · approx. ")
                    append(result.outputs)
                    append(if (result.outputs == 1) " token" else " tokens")
                }
                when {
                    result.stoppedByMemoryGuard -> append(" · stopped: low memory")
                    result.stoppedByUser -> append(" · stopped")
                }
                if (droppedTurns > 0) append(" · $droppedTurns old turns over context budget")
            }
            if (last != null && last.role == "assistant") {
                val updated = when {
                    last.content.isBlank() && result.stoppedByMemoryGuard ->
                        last.copy(
                            content = "Stopped before the first token because Android reported low memory. " +
                                "Close other apps and try again.",
                            stats = "Low memory guard",
                            isError = true,
                        )
                    last.content.isBlank() && result.stoppedByUser ->
                        last.copy(content = "Stopped before the first token.", stats = "Stopped", isError = false)
                    last.content.isBlank() ->
                        last.copy(content = "The model returned an empty reply.", stats = "Empty reply", isError = true)
                    else -> last.copy(stats = stats, isError = false)
                }
                _chat.update { it.dropLast(1) + updated }
            }
        }
        _engineState.update { it.copy(generating = false) }
        stopRequest = null
    }

    private fun buildPromptPairs(all: List<ChatTurn>, promptBudget: Int): Pair<List<ChatTurn>, Int> {
        val raw = all
            .filter { it.role == "user" || (it.role == "assistant" && !it.isError && it.content.isNotBlank()) }
            .map { it.copy(stats = null, isError = false) }
        val pairs = ArrayList<ChatTurn>()
        for (turn in raw) {
            val previous = pairs.lastOrNull()
            if (previous != null && previous.role == turn.role) {
                // Merge consecutive turns of the same role. This keeps strict chat templates valid
                // after a failed reply leaves a user turn without an assistant answer.
                val joined = previous.content + (if (turn.role == "user") "\n\n" else "\n") + turn.content
                pairs[pairs.size - 1] = previous.copy(content = joined)
            } else {
                pairs += turn
            }
        }
        if (pairs.isEmpty()) return Pair(emptyList(), 0)
        var dropped = 0
        while (pairs.size > 1 && estimateTokens(pairs) > promptBudget) {
            pairs.removeAt(0)
            dropped++
            if (pairs.isNotEmpty() && pairs.first().role == "assistant") {
                pairs.removeAt(0)
                dropped++
            }
        }
        if (estimateTokens(pairs) > promptBudget) {
            val last = pairs.last()
            val usedByOthers = estimateTokens(pairs.dropLast(1)) + 16
            val availableChars = ((promptBudget - usedByOthers).coerceAtLeast(32) * 4)
            pairs[pairs.size - 1] = last.copy(content = last.content.take(availableChars.coerceAtLeast(256)))
        }
        // The last turn must be the new user message for the chat template.
        if (pairs.last().role != "user") {
            pairs.removeAt(pairs.size - 1)
            dropped++
        }
        return Pair(pairs, dropped)
    }

    private fun estimateTokens(turns: List<ChatTurn>): Int {
        return 28 + turns.sumOf { it.content.length / 4 + 8 }
    }

    private fun describeEngineError(t: Throwable): String {
        val raw = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
        return when {
            t is OutOfMemoryError ->
                "Out of memory. Android could not give the app more RAM. Unload the model and close other apps."
            t is UnsatisfiedLinkError ->
                "The native inference library could not load on this device. This build supports " +
                    "arm64-v8a and x86_64 only. Details: ${raw.take(300)}"
            raw.contains("context", true) && (raw.contains("exceed", true) || raw.contains("too long", true)) ->
                "The prompt is too long for the loaded context. Clear the chat, shorten the message, " +
                    "or reload with a larger context."
            raw.contains("failed to load model", true) || raw.contains("unable to load model", true) ->
                "The model could not be loaded. It may be corrupt, unsupported, or need more RAM. Details: ${raw.take(400)}"
            else -> raw.take(600)
        }
    }

    private fun friendly(t: Throwable): String {
        val raw = t.message?.takeIf { it.isNotBlank() }
        return raw ?: "Network error. Check your connection and try again."
    }

    // ------------------------------------------------------------------ memory callbacks

    override fun onTrimMemory(level: Int) {
        val pressure = when (level) {
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
            -> 2
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            -> 1
            else -> 0
        }
        if (pressure == 0) return
        if (_engineState.value.generating) stopRequest = "memory"
        if (_engineState.value.loading && pressure >= 1) loadCancelled = true
        if (pressure >= 1) {
            _engineState.update {
                it.copy(
                    memoryNotice = if (it.generating) {
                        "Android reports memory pressure. Generation is stopping safely."
                    } else {
                        "Android reports memory pressure. RAM plans were refreshed."
                    },
                )
            }
            refreshMemoryOnly()
        }
        if (pressure >= 2 && _engineState.value.loading) loadCancelled = true
    }

    override fun onLowMemory() {
        if (_engineState.value.generating) stopRequest = "memory"
        if (_engineState.value.loading) loadCancelled = true
        _engineState.update {
            it.copy(
                memoryNotice = if (it.generating) {
                    "Android reports low memory. Generation is stopping safely."
                } else {
                    "Android reports low memory. Close other apps before loading or chatting."
                },
            )
        }
        refreshMemoryOnly()
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    override fun onCleared() {
        getApplication<Application>().unregisterComponentCallbacks(this)
        watchdogJob?.cancel()
        if (_engineState.value.loading) loadCancelled = true
        if (_engineState.value.generating) stopRequest = "user"
        if (engine.isGenerating || engine.isLoading) {
            // Never block the main thread or close native memory while a native call is running.
            // Wait for the native loop/load to stop, then release in the background.
            val cleanup = Thread {
                val deadline = System.currentTimeMillis() + 15_000L
                while ((engine.isGenerating || engine.isLoading) && System.currentTimeMillis() < deadline) {
                    runCatching { Thread.sleep(100L) }
                }
                if (!engine.isGenerating && !engine.isLoading) runCatching { engine.close() }
            }
            cleanup.isDaemon = true
            cleanup.start()
        } else {
            runCatching { engine.close() }
        }
        super.onCleared()
    }

    companion object {
        private const val KEY_CONTEXT = "context_limit"
        private const val STORAGE_RESERVE_BYTES = 128L * MemoryPlanner.MIB
        private const val STALE_TASK_MS = 6_000L

        fun validatedContext(value: Int): Int = when (value) {
            512, 1024, 2048, 4096 -> value
            else -> 2048
        }
    }
}
