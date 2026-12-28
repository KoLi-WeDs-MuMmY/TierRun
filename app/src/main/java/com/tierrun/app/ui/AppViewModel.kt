package com.tierrun.app.ui

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tierrun.app.core.AppTrimmer
import com.tierrun.app.core.ContextCompactor
import com.tierrun.app.core.ContextStore
import com.tierrun.app.core.DeviceProfiler
import com.tierrun.app.core.Formatters
import com.tierrun.app.core.MemoryPlanner
import com.tierrun.app.core.ModelSizeCheck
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

data class ContextStatus(
    val usedTokens: Int = 0,
    val limitTokens: Int = 0,
    val fraction: Double = 0.0,
    val ramBudgetTokens: Int = 0,
    val romBudgetTokens: Int = 0,
    val summary: String = "",
    val archivedTurns: Int = 0,
    val romBytes: Long = 0L,
    val summarising: Boolean = false,
) {
    val triggerFraction: Double get() = ContextCompactor.SUMMARY_TRIGGER_FRACTION
}

data class ChatSettings(
    val turbo: Boolean = false,
    val replyLength: Int = 512,
    val temperature: Float = 0.7f,
    val customInstructions: String = "",
)

data class UsageStats(
    val replies: Int = 0,
    val tokens: Long = 0L,
    val seconds: Double = 0.0,
    val bestTps: Double = 0.0,
) {
    val averageTps: Double get() = if (seconds > 0.0) tokens / seconds else 0.0
}

data class BenchmarkResult(
    val promptTps: Double = 0.0,
    val replyTps: Double = 0.0,
    val tokens: Int = 0,
    val firstTokenMs: Long = 0L,
    val whenText: String = "",
)

class AppViewModel(application: Application) : AndroidViewModel(application), ComponentCallbacks2 {
    private val appContext: Context = application.applicationContext
    private val store = ModelStore(appContext)
    private val hf = HuggingFaceClient()
    private val engine = LlamaEngine()
    private val contextStore = ContextStore(appContext)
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

    private val _chatMode = MutableStateFlow(ChatMode.fromId(settings.getString(KEY_CHAT_MODE, null)))
    val chatMode: StateFlow<ChatMode> = _chatMode.asStateFlow()

    private val _contextStatus = MutableStateFlow(ContextStatus())
    val contextStatus: StateFlow<ContextStatus> = _contextStatus.asStateFlow()

    private val _chatSettings = MutableStateFlow(
        ChatSettings(
            turbo = settings.getBoolean(KEY_TURBO, false),
            replyLength = settings.getInt(KEY_REPLY_LENGTH, 512).let { if (it in listOf(128, 512, 1024)) it else 512 },
            temperature = settings.getFloat(KEY_TEMPERATURE, 0.7f),
            customInstructions = settings.getString(KEY_CUSTOM_INSTRUCTIONS, "") ?: "",
        ),
    )
    val chatSettings: StateFlow<ChatSettings> = _chatSettings.asStateFlow()

    private val _benchmark = MutableStateFlow<BenchmarkResult?>(null)
    val benchmark: StateFlow<BenchmarkResult?> = _benchmark.asStateFlow()

    private val _usageStats = MutableStateFlow(
        UsageStats(
            replies = settings.getInt(KEY_STAT_REPLIES, 0),
            tokens = settings.getLong(KEY_STAT_TOKENS, 0L),
            seconds = java.lang.Double.longBitsToDouble(settings.getLong(KEY_STAT_SECONDS, 0L)),
            bestTps = java.lang.Double.longBitsToDouble(settings.getLong(KEY_STAT_BEST_TPS, 0L)),
        ),
    )
    val usageStats: StateFlow<UsageStats> = _usageStats.asStateFlow()

    @Volatile
    private var stopRequest: String? = null

    @Volatile
    private var loadCancelled: Boolean = false
    private var watchdogJob: Job? = null
    private var loadWatchJob: Job? = null
    private var summariseJob: Job? = null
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
                        _filesError.value = "No full model .gguf found. Split files, vision projectors, draft (MTP) files and imatrix files are not listed."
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
        val sizeWarning = if (totalBytes > 0L) ModelSizeCheck.warning(displayName.ifBlank { fileName }, totalBytes) else null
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
        _actionMessage.value = sizeWarning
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
        // Ask Android to kill background apps of other apps first, so more RAM is free for the model.
        val trimmed = AppTrimmer.trimOtherApps(appContext)
        val fresh = DeviceProfiler.refreshMemory(appContext, _device.value)
        _device.value = fresh
        val plan = MemoryPlanner.plan(fresh, MemoryPlanner.shapeOf(record), _contextLimit.value, record.contextLength)
        _plans.update { it + (record.id to plan) }
        if (!plan.canLoad) {
            _actionMessage.value = plan.reasons.firstOrNull() ?: "Not safe to load on this device right now."
            return
        }
        // Turbo speed preset: use every fast core for generation (capped at 8) instead of the
        // cooler balanced thread count. It can be warmer and use a little more battery.
        val effectivePlan = if (_chatSettings.value.turbo) {
            val fast = fresh.bigCoreCount.coerceAtLeast(1)
            val turboThreads = minOf(8, max(plan.threads, fast), fresh.cpuCount.coerceAtLeast(1))
            plan.copy(threads = turboThreads)
        } else {
            plan
        }
        loadCancelled = false
        stopRequest = null
        _engineState.value = EngineUiState(loading = true, loadingModelId = record.id, loadProgress = 0f)
        _actionMessage.value = if (trimmed > 0) "Closed $trimmed background app${if (trimmed == 1) "" else "s"} to free RAM for the model." else null
        // Watch memory while the model loads. If the model is too big for the free RAM now,
        // cancel the load automatically instead of letting Android kill the app.
        loadWatchJob?.cancel()
        loadWatchJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive && _engineState.value.loading) {
                delay(1000L)
                val snap = DeviceProfiler.memorySnapshot(appContext)
                val low = snap.lowMemory || (snap.thresholdBytes > 0L && snap.availRamBytes <= snap.thresholdBytes)
                val dropped = plan.minimumRamBytes > 0L && snap.availRamBytes < plan.minimumRamBytes
                if (low || dropped) {
                    loadCancelled = true
                    _engineState.update {
                        it.copy(memoryNotice = "Model is too big for the free RAM right now. Load cancelled automatically.")
                    }
                    _actionMessage.value = "Model is too big for the free RAM right now. Load cancelled automatically."
                    break
                }
            }
        }
        viewModelScope.launch {
            try {
                val info = withContext(Dispatchers.IO) {
                    engine.load(
                        record = record,
                        plan = effectivePlan,
                        isCancelled = { loadCancelled },
                        onProgress = { progress ->
                            _engineState.update { if (it.loading) it.copy(loadProgress = progress) else it }
                        },
                    )
                }
                loadWatchJob?.cancel()
                loadWatchJob = null
                _loaded.value = info
                _chat.value = emptyList()
                resetContextForLoad(record.id, plan.contextSize)
                _engineState.value = EngineUiState()
                _tab.value = 1
            } catch (c: CancellationException) {
                loadWatchJob?.cancel()
                loadWatchJob = null
                _engineState.value = EngineUiState()
                throw c
            } catch (t: Throwable) {
                loadWatchJob?.cancel()
                loadWatchJob = null
                _loaded.value = null
                val message = if (loadCancelled) {
                    "Load cancelled: the model is too big for the free RAM right now. Close other apps and try again."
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
        loadWatchJob?.cancel()
        loadWatchJob = null
        summariseJob?.cancel()
        summariseJob = null
        engine.close()
        _loaded.value = null
        _chat.value = emptyList()
        _contextStatus.value = ContextStatus()
        _engineState.value = EngineUiState()
        stopRequest = null
    }

    fun clearChat() {
        if (_engineState.value.generating) {
            _actionMessage.value = "Stop generation before clearing the chat."
            return
        }
        summariseJob?.cancel()
        summariseJob = null
        engine.loaded?.modelId?.let { contextStore.clear(it) }
        _chat.value = emptyList()
        refreshContextStatus()
    }

    fun setChatMode(mode: ChatMode) {
        if (_chatMode.value == mode) return
        _chatMode.value = mode
        settings.edit().putString(KEY_CHAT_MODE, mode.id).apply()
    }

    fun setTurbo(on: Boolean) {
        if (_chatSettings.value.turbo == on) return
        _chatSettings.value = _chatSettings.value.copy(turbo = on)
        settings.edit().putBoolean(KEY_TURBO, on).apply()
        if (engine.isLoaded()) _actionMessage.value = "Speed preset saved. Reload the model to apply it."
    }

    fun setReplyLength(tokens: Int) {
        val valid = if (tokens in listOf(128, 512, 1024)) tokens else 512
        _chatSettings.value = _chatSettings.value.copy(replyLength = valid)
        settings.edit().putInt(KEY_REPLY_LENGTH, valid).apply()
    }

    fun setTemperature(value: Float) {
        val clamped = value.coerceIn(0.0f, 1.5f)
        _chatSettings.value = _chatSettings.value.copy(temperature = clamped)
        settings.edit().putFloat(KEY_TEMPERATURE, clamped).apply()
    }

    fun setCustomInstructions(text: String) {
        val clean = text.take(600)
        _chatSettings.value = _chatSettings.value.copy(customInstructions = clean)
        settings.edit().putString(KEY_CUSTOM_INSTRUCTIONS, clean).apply()
    }

    /** Deletes the summary and old-turn archive on ROM for the loaded model. */
    fun clearSavedContext() {
        if (_engineState.value.generating) {
            _actionMessage.value = "Stop generation before clearing the saved context."
            return
        }
        val modelId = engine.loaded?.modelId ?: return
        summariseJob?.cancel()
        summariseJob = null
        contextStore.clear(modelId)
        _contextStatus.update { it.copy(summary = "", archivedTurns = 0, romBytes = 0L, summarising = false) }
        _actionMessage.value = "Saved context on storage was cleared."
    }

    /** Writes the current chat to a Markdown file in app storage and reports the path. */
    fun exportChat() {
        val list = _chat.value.filter { it.content.isNotBlank() }
        if (list.isEmpty()) {
            _actionMessage.value = "There is no chat to export yet."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val dir = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "exports").apply { mkdirs() }
                val file = File(dir, "tierrun-chat-${System.currentTimeMillis()}.md")
                val modelName = engine.loaded?.displayName ?: "model"
                val md = buildString {
                    append("# TierRun chat\n\n")
                    append("- Model: ").append(modelName).append('\n')
                    append("- Mode: ").append(_chatMode.value.label).append('\n')
                    append("- Date: ").append(java.text.DateFormat.getDateTimeInstance().format(java.util.Date())).append("\n\n")
                    list.forEach { turn ->
                        append(if (turn.role == "user") "## You\n\n" else "## Assistant\n\n")
                        append(turn.content.trim()).append("\n\n")
                    }
                }
                file.writeText(md)
                file.absolutePath
            }
            result.onSuccess { path -> _actionMessage.value = "Chat saved: $path" }
                .onFailure { _actionMessage.value = "Could not save the chat: ${it.message ?: "storage error"}" }
        }
    }

    /** Runs a short fixed reply to measure prompt and reply speed on this phone. */
    fun runBenchmark() {
        if (_engineState.value.generating || _engineState.value.loading || engine.loaded == null) {
            _actionMessage.value = "Load a model and stop any reply first."
            return
        }
        val prompt = "Write one short paragraph about the ocean."
        val history = listOf(ChatTurn("user", prompt))
        val promptEstimate = ContextCompactor.estimateTokens(history) + ContextCompactor.estimateTokens(LlamaEngine.SYSTEM_PROMPT)
        stopRequest = null
        _engineState.update { it.copy(generating = true, memoryNotice = null) }
        viewModelScope.launch {
            var result: GenerationResult? = null
            var failure: String? = null
            try {
                result = withContext(Dispatchers.IO) {
                    engine.generate(
                        history = history,
                        maxNewTokens = 48,
                        temperature = 0.2f,
                        systemPrompt = LlamaEngine.SYSTEM_PROMPT,
                        stopReason = { stopRequest },
                        onToken = { },
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                failure = describeEngineError(t)
            }
            _engineState.update { it.copy(generating = false) }
            stopRequest = null
            val r = result
            if (r == null) {
                _actionMessage.value = failure ?: "Benchmark failed."
                return@launch
            }
            val promptTps = if (r.firstTokenSeconds > 0.0) promptEstimate / r.firstTokenSeconds else 0.0
            _benchmark.value = BenchmarkResult(
                promptTps = promptTps,
                replyTps = r.tokensPerSecond,
                tokens = r.outputs,
                firstTokenMs = (r.firstTokenSeconds * 1000).toLong(),
                whenText = java.text.DateFormat.getTimeInstance().format(java.util.Date()),
            )
            _actionMessage.value = "Benchmark: reply ${Formatters.speed(r.tokensPerSecond)} · prompt ~${promptTps.toInt()} tok/s"
        }
    }

    fun stopGeneration() {
        if (_engineState.value.generating) stopRequest = "user"
    }

    fun sendMessage(raw: String) {
        val text = raw.trim()
        if (text.isEmpty() || _engineState.value.generating || _engineState.value.loading) return
        _chat.update { it + ChatTurn("user", text) }
        startGeneration()
    }

    /** Removes the last reply and generates it again from the same user message. */
    fun regenerateLast() {
        if (_engineState.value.generating || _engineState.value.loading || engine.loaded == null) return
        val list = _chat.value
        val lastUserIndex = list.indexOfLast { it.role == "user" }
        if (lastUserIndex < 0) return
        _chat.value = list.take(lastUserIndex + 1)
        startGeneration()
    }

    private fun startGeneration() {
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
        _chat.update { it + ChatTurn("assistant", "", stats = "thinking…") }

        val contextSize = plan?.contextSize ?: info.contextSize
        val wantNew = _chatSettings.value.replyLength
        val maxNew = minOf(wantNew, max(32, contextSize / 2))
        // RAM share: recent turns use at most 60% of the context window. The older 40% lives on
        // ROM as a short summary, added to the system prompt below.
        val ramShareBudget = ContextCompactor.ramBudgetTokens(contextSize)
        val promptBudget = max(64, minOf(contextSize - maxNew - 24, ramShareBudget))
        val (promptTurns, dropped) = buildPromptPairs(_chat.value.dropLast(1), promptBudget)
        val promptTokensEstimate = ContextCompactor.estimateTokens(promptTurns) + ContextCompactor.estimateTokens(buildSystemPrompt())
        refreshContextStatus()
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
                        temperature = _chatSettings.value.temperature,
                        systemPrompt = buildSystemPrompt(),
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
            finishGeneration(result, failure, dropped, promptTokensEstimate)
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

    private fun finishGeneration(result: GenerationResult?, failure: String?, droppedTurns: Int, promptTokensEstimate: Int = 0) {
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
                    if (promptTokensEstimate > 0 && result.firstTokenSeconds > 0.0) {
                        append(" · prompt ~")
                        append((promptTokensEstimate / result.firstTokenSeconds).toInt())
                        append(" tok/s")
                    }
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
        refreshContextStatus()
        if (result != null) {
            recordUsage(result)
        }
        if (result != null && !result.stoppedByMemoryGuard) {
            launchBackgroundSummary()
        }
    }

    private fun recordUsage(result: GenerationResult) {
        if (result.outputs <= 0 || result.seconds <= 0.0) return
        val current = _usageStats.value
        val next = UsageStats(
            replies = current.replies + 1,
            tokens = current.tokens + result.outputs,
            seconds = current.seconds + result.seconds,
            bestTps = maxOf(current.bestTps, result.tokensPerSecond),
        )
        _usageStats.value = next
        settings.edit()
            .putInt(KEY_STAT_REPLIES, next.replies)
            .putLong(KEY_STAT_TOKENS, next.tokens)
            .putLong(KEY_STAT_SECONDS, java.lang.Double.doubleToLongBits(next.seconds))
            .putLong(KEY_STAT_BEST_TPS, java.lang.Double.doubleToLongBits(next.bestTps))
            .apply()
    }

    // ------------------------------------------------------------------ context RAM/ROM split

    private fun buildSystemPrompt(): String {
        val custom = _chatSettings.value.customInstructions.trim()
        val base = if (custom.isBlank()) _chatMode.value.systemPrompt
        else _chatMode.value.systemPrompt + "\n\nUser instructions:\n" + custom
        val summary = _contextStatus.value.summary
        if (summary.isBlank()) return base
        return base + "\n\nSummary of earlier conversation (older turns are saved on storage):\n" + summary
    }

    private fun resetContextForLoad(modelId: String, contextSize: Int) {
        val stored = contextStore.load(modelId)
        _contextStatus.value = ContextStatus(
            limitTokens = contextSize,
            ramBudgetTokens = ContextCompactor.ramBudgetTokens(contextSize),
            romBudgetTokens = ContextCompactor.romBudgetTokens(contextSize),
            summary = stored.summary,
            archivedTurns = stored.archivedTurns,
            romBytes = stored.romBytes,
        )
    }

    private fun refreshContextStatus() {
        val contextSize = engine.loaded?.contextSize ?: return
        val turns = _chat.value
        val current = _contextStatus.value
        _contextStatus.value = current.copy(
            usedTokens = ContextCompactor.estimateTokens(turns),
            limitTokens = contextSize,
            fraction = ContextCompactor.usageFraction(turns, contextSize),
            ramBudgetTokens = ContextCompactor.ramBudgetTokens(contextSize),
            romBudgetTokens = ContextCompactor.romBudgetTokens(contextSize),
        )
    }

    /**
     * After the 35% mark, the older half of the chat is summarised in the background on a worker
     * thread. The summary and raw archive go to ROM; RAM keeps only the summary and recent turns.
     */
    private fun launchBackgroundSummary() {
        val modelId = engine.loaded?.modelId ?: return
        val contextSize = engine.loaded?.contextSize ?: return
        val turns = _chat.value.filter { it.role == "user" || it.role == "assistant" }
        if (!ContextCompactor.shouldSummarise(turns, contextSize)) return
        if (summariseJob?.isActive == true) return
        _contextStatus.update { it.copy(summarising = true) }
        summariseJob = viewModelScope.launch(Dispatchers.Default) {
            try {
                val (recent, remaining) = ContextCompactor.split(turns)
                if (remaining.isEmpty()) return@launch
                val summaryBudgetChars = max(200, ContextCompactor.romBudgetTokens(contextSize) * 3)
                val previous = _contextStatus.value.summary
                val added = ContextCompactor.summarise(remaining, summaryBudgetChars)
                val merged = listOf(previous, added).filter { it.isNotBlank() }.joinToString("\n")
                    .let { if (it.length > summaryBudgetChars) it.takeLast(summaryBudgetChars) else it }
                contextStore.save(modelId, merged, remaining)
                val stored = contextStore.load(modelId)
                _contextStatus.update {
                    it.copy(
                        summary = merged,
                        archivedTurns = stored.archivedTurns,
                        romBytes = stored.romBytes,
                        summarising = false,
                    )
                }
                // Keep only the recent turns in RAM for the visible chat window.
                _chat.update { list ->
                    val keep = recent.size + 1
                    if (list.size > keep) list.takeLast(keep) else list
                }
                refreshContextStatus()
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                _contextStatus.update { it.copy(summarising = false) }
            }
        }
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
        private const val KEY_CHAT_MODE = "chat_mode"
        private const val KEY_TURBO = "speed_turbo"
        private const val KEY_REPLY_LENGTH = "reply_length"
        private const val KEY_TEMPERATURE = "temperature"
        private const val KEY_CUSTOM_INSTRUCTIONS = "custom_instructions"
        private const val KEY_STAT_REPLIES = "stat_replies"
        private const val KEY_STAT_TOKENS = "stat_tokens"
        private const val KEY_STAT_SECONDS = "stat_seconds"
        private const val KEY_STAT_BEST_TPS = "stat_best_tps"
        private const val STORAGE_RESERVE_BYTES = 128L * MemoryPlanner.MIB
        private const val STALE_TASK_MS = 6_000L

        fun validatedContext(value: Int): Int = when (value) {
            512, 1024, 2048, 4096 -> value
            else -> 2048
        }
    }
}
