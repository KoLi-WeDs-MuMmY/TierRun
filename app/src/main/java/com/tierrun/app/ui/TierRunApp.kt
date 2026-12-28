package com.tierrun.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tierrun.app.core.Formatters
import com.tierrun.app.data.HuggingFaceClient
import com.tierrun.app.core.MemoryPlanner
import com.tierrun.app.core.ModelSizeCheck
import com.tierrun.app.model.DeviceProfile
import com.tierrun.app.model.DownloadStatus
import com.tierrun.app.model.DownloadTask
import com.tierrun.app.model.FitLevel
import com.tierrun.app.model.HfFile
import com.tierrun.app.model.HfRepo
import com.tierrun.app.model.MemoryPlan
import com.tierrun.app.model.ModelRecord

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TierRunApp(vm: AppViewModel) {
    val tab by vm.tab.collectAsStateWithLifecycle()
    val actionMessage by vm.actionMessage.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(actionMessage) {
        val message = actionMessage
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            vm.clearActionMessage()
        }
    }

    Scaffold(
        containerColor = TierColors.Obsidian,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.width(10.dp).height(26.dp).clip(RoundedCornerShape(4.dp))
                                .background(
                                    androidx.compose.ui.graphics.Brush.verticalGradient(
                                        listOf(TierColors.Violet, TierColors.Teal),
                                    ),
                                ),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                "TierRun",
                                fontWeight = FontWeight.Bold,
                                fontSize = 21.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                            Text(
                                "obsidian · local ai",
                                style = MaterialTheme.typography.labelSmall,
                                color = TierColors.TextFaint,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = TierColors.Obsidian,
                    titleContentColor = TierColors.Text,
                ),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = TierColors.Obsidian, tonalElevation = 0.dp) {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { vm.selectTab(0) },
                    icon = { Icon(Icons.Default.Search, contentDescription = null) },
                    label = { Text("Models") },
                    colors = obsidianNavColors(),
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { vm.selectTab(1) },
                    icon = { Icon(Icons.Default.Email, contentDescription = null) },
                    label = { Text("Chat") },
                    colors = obsidianNavColors(),
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { vm.selectTab(2) },
                    icon = { Icon(Icons.Default.Info, contentDescription = null) },
                    label = { Text("Device") },
                    colors = obsidianNavColors(),
                )
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize().background(TierColors.ObsidianGlow)) {
            when (tab) {
                0 -> ModelsScreen(vm)
                1 -> ChatScreen(vm)
                else -> DeviceScreen(vm)
            }
        }
    }
}

// ---------------------------------------------------------------------- shared UI helpers

@Composable
private fun obsidianNavColors() = NavigationBarItemDefaults.colors(
    selectedIconColor = TierColors.Violet,
    selectedTextColor = TierColors.Violet,
    indicatorColor = TierColors.Violet.copy(alpha = 0.16f),
    unselectedIconColor = TierColors.TextFaint,
    unselectedTextColor = TierColors.TextFaint,
)

fun fitColor(fit: FitLevel): Color = when (fit) {
    FitLevel.SAFE -> TierColors.Green
    FitLevel.STREAMING -> TierColors.Amber
    FitLevel.TIGHT -> TierColors.Red
    FitLevel.BLOCKED -> TierColors.Red
}

@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.16f),
        contentColor = color,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun SectionTitle(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(4.dp).height(22.dp).clip(RoundedCornerShape(2.dp))
                .background(Brush.verticalGradient(listOf(TierColors.Violet, TierColors.Teal))),
        )
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TierColors.TextMuted,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
fun ErrorText(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(TierColors.Red.copy(alpha = 0.12f)).padding(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = TierColors.Red, modifier = Modifier.width(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = TierColors.Red, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun PlanRow(label: String, value: String, valueColor: Color = TierColors.Text) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TierColors.TextMuted, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = valueColor,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

// ---------------------------------------------------------------------- Models screen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen(vm: AppViewModel) {
    val device by vm.device.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()
    val plans by vm.plans.collectAsStateWithLifecycle()
    val tasks by vm.downloads.collectAsStateWithLifecycle()
    val contextLimit by vm.contextLimit.collectAsStateWithLifecycle()
    val loaded by vm.loaded.collectAsStateWithLifecycle()
    val engineState by vm.engineState.collectAsStateWithLifecycle()

    val hfQuery by vm.hfQuery.collectAsStateWithLifecycle()
    val hfResults by vm.hfResults.collectAsStateWithLifecycle()
    val hfLoading by vm.hfLoading.collectAsStateWithLifecycle()
    val hfError by vm.hfError.collectAsStateWithLifecycle()
    val selectedRepo by vm.selectedRepo.collectAsStateWithLifecycle()
    val repoFiles by vm.repoFiles.collectAsStateWithLifecycle()
    val filesLoading by vm.filesLoading.collectAsStateWithLifecycle()
    val filesError by vm.filesError.collectAsStateWithLifecycle()
    val directUrl by vm.directUrl.collectAsStateWithLifecycle()

    var downloadMode by rememberSaveable { mutableStateOf(0) }
    var planModelId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteModelId by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val askNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val activeTasks = tasks.values
        .filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RUNNING }
        .sortedBy { it.updatedAt }
    val endedTasks = tasks.values
        .filter { it.status != DownloadStatus.QUEUED && it.status != DownloadStatus.RUNNING }
        .sortedByDescending { it.updatedAt }
    val libraryNames = remember(models) { models.map { it.fileName }.toSet() }
    val budget = MemoryPlanner.safeBudget(device)
    val planModel = models.firstOrNull { it.id == planModelId }
    val deleteModel = models.firstOrNull { it.id == deleteModelId }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            ModelsHeader(
                loadedName = loaded?.displayName,
                budget = budget,
                freeStorage = device.storageFreeBytes,
                modelCount = models.size,
            )
        }
        // Live download progress stays at the top of the Models tab.
        if (activeTasks.isNotEmpty()) {
            item {
                SectionTitle(
                    "Downloading now",
                    "${activeTasks.size} active · one at a time, in order · progress updates live",
                )
            }
            items(activeTasks, key = { "active_${it.id}" }) { task ->
                DownloadRow(
                    task = task,
                    onCancel = { vm.cancelDownload(task.id) },
                    onRetry = {
                        askNotificationPermission()
                        vm.retryDownload(task)
                    },
                    onDismiss = { vm.dismissDownload(task.id) },
                )
            }
        }
        item {
            SectionTitle(
                "Downloaded models",
                if (models.isEmpty()) "No models yet. Download a GGUF file below."
                else "${models.size} ready on this device · load, chat or delete here",
            )
        }
        if (models.isEmpty()) {
            item {
                ElevatedCard(colors = CardDefaults.elevatedCardColors(containerColor = TierColors.Surface)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Start with a small model", fontWeight = FontWeight.SemiBold)
                        Text(
                            "On a phone, a 0.5B to 1B quantized model is the best first test. " +
                                "Larger Mixture-of-Experts models can stream cold experts from storage, but speed depends on free RAM and storage.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TierColors.TextMuted,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        } else {
            item { ContextSelector(contextLimit, vm::setContextLimit) }
            items(models, key = { "model_${it.id}" }) { model ->
                val fallbackPlan = remember(model, device, contextLimit, plans) {
                    plans[model.id] ?: MemoryPlanner.plan(device, MemoryPlanner.shapeOf(model), contextLimit, model.contextLength)
                }
                ModelCard(
                    model = model,
                    plan = plans[model.id] ?: fallbackPlan,
                    isLoaded = loaded?.modelId == model.id,
                    loadingThis = engineState.loading && engineState.loadingModelId == model.id,
                    loadProgress = if (engineState.loading && engineState.loadingModelId == model.id) engineState.loadProgress else 0f,
                    busy = engineState.loading || engineState.generating,
                    onLoad = { vm.loadModel(model) },
                    onUnload = { vm.unloadModel() },
                    onDetails = { planModelId = model.id },
                    onOpenChat = { vm.selectTab(1) },
                    onDelete = { deleteModelId = model.id },
                )
            }
        }
        item {
            SectionTitle(
                "Get a model",
                "Search Hugging Face or paste a direct link · RAM budget ${Formatters.bytes(budget)} · free storage ${Formatters.bytes(device.storageFreeBytes)}",
            )
        }
        item {
            DownloaderCard(
                mode = downloadMode,
                onMode = { downloadMode = it },
                hfQuery = hfQuery,
                onHfQuery = vm::onHfQueryChange,
                onSearch = {
                    vm.searchHf()
                    focusManager.clearFocus()
                },
                hfLoading = hfLoading,
                hfError = hfError,
                directUrl = directUrl,
                onDirectUrl = vm::onDirectUrlChange,
                onDirectDownload = {
                    askNotificationPermission()
                    vm.downloadDirectUrl()
                },
            )
        }
        items(hfResults, key = { "repo_${it.id}" }) { repo ->
            RepoCard(
                repo = repo,
                selected = selectedRepo == repo.id,
                files = if (selectedRepo == repo.id) repoFiles else emptyList(),
                filesLoading = selectedRepo == repo.id && filesLoading,
                filesError = if (selectedRepo == repo.id) filesError else null,
                device = device,
                contextLimit = contextLimit,
                tasks = tasks,
                libraryNames = libraryNames,
                onSelect = { vm.selectRepo(repo) },
                onDownload = { file ->
                    askNotificationPermission()
                    vm.downloadHfFile(repo, file)
                },
                onCancel = { id -> vm.cancelDownload(id) },
                onRetry = { task ->
                    askNotificationPermission()
                    vm.retryDownload(task)
                },
            )
        }
        if (endedTasks.isNotEmpty()) {
            item {
                SectionTitle(
                    "Download history",
                    "Finished, paused and failed downloads. Partial files stay on disk for resume.",
                )
            }
            items(endedTasks, key = { "ended_${it.id}" }) { task ->
                DownloadRow(
                    task = task,
                    onCancel = { vm.cancelDownload(task.id) },
                    onRetry = {
                        askNotificationPermission()
                        vm.retryDownload(task)
                    },
                    onDismiss = { vm.dismissDownload(task.id) },
                )
            }
        }
    }

    if (planModel != null) {
        val plan = plans[planModel.id] ?: MemoryPlanner.plan(device, MemoryPlanner.shapeOf(planModel), contextLimit, planModel.contextLength)
        PlanDialog(
            model = planModel,
            plan = plan,
            device = device,
            isLoaded = loaded?.modelId == planModel.id,
            loading = engineState.loading && engineState.loadingModelId == planModel.id,
            busy = engineState.loading || engineState.generating,
            onDismiss = { planModelId = null },
            onLoad = {
                planModelId = null
                vm.loadModel(planModel)
            },
        )
    }
    if (deleteModel != null) {
        AlertDialog(
            onDismissRequest = { deleteModelId = null },
            containerColor = TierColors.Surface,
            title = { Text("Delete model?") },
            text = {
                Text(
                    "This removes ${deleteModel.fileName} (${Formatters.bytes(deleteModel.sizeBytes)}) from this phone. " +
                        "You will need to download it again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TierColors.TextMuted,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        deleteModelId = null
                        vm.deleteModel(deleteModel)
                    },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = TierColors.Red,
                        contentColor = Color(0xFF450A0A),
                    ),
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteModelId = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloaderCard(
    mode: Int,
    onMode: (Int) -> Unit,
    hfQuery: String,
    onHfQuery: (String) -> Unit,
    onSearch: () -> Unit,
    hfLoading: Boolean,
    hfError: String?,
    directUrl: String,
    onDirectUrl: (String) -> Unit,
    onDirectDownload: () -> Unit,
) {
    ElevatedCard(colors = CardDefaults.elevatedCardColors(containerColor = TierColors.Surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mode == 0, onClick = { onMode(0) }, label = { Text("Hugging Face") })
                FilterChip(selected = mode == 1, onClick = { onMode(1) }, label = { Text("Direct URL") })
            }
            if (mode == 0) {
                OutlinedTextField(
                    value = hfQuery,
                    onValueChange = onHfQuery,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Search GGUF models") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    trailingIcon = {
                        IconButton(onClick = onSearch) {
                            Icon(Icons.Default.Search, contentDescription = "Search Hugging Face")
                        }
                    },
                )
                val examples = listOf(
                    "Qwen2.5-0.5B-Instruct-GGUF" to "Qwen 0.5B",
                    "Llama-3.2-1B-Instruct-GGUF" to "Llama 1B",
                    "SmolLM2-135M-Instruct-GGUF" to "SmolLM 135M",
                    "Qwen3-0.6B-GGUF" to "Qwen3 0.6B",
                )
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    examples.forEach { (query, label) ->
                        SuggestionChip(
                            onClick = {
                                onHfQuery(query)
                                onSearch()
                            },
                            label = { Text(label, maxLines = 1) },
                        )
                    }
                }
                if (hfLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(modifier = Modifier.width(90.dp), color = TierColors.Teal)
                        Spacer(Modifier.width(10.dp))
                        Text("Searching Hugging Face…", style = MaterialTheme.typography.bodySmall, color = TierColors.TextMuted)
                    }
                }
                if (hfError != null) ErrorText(hfError)
                if (!hfLoading && hfError == null && hfQuery.isNotBlank()) {
                    Text(
                        "Tap a repository to list its GGUF files. Split files and vision projectors are not listed.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TierColors.TextFaint,
                    )
                }
            } else {
                OutlinedTextField(
                    value = directUrl,
                    onValueChange = onDirectUrl,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Direct HTTPS link to a .gguf file") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onDirectDownload() }),
                )
                Button(onClick = onDirectDownload) {
                    Text("Download .gguf")
                }
                Text(
                    "Works with any HTTPS host that serves a direct GGUF link. Gated or login-only links are refused.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TierColors.TextFaint,
                )
            }
            HorizontalDivider(color = TierColors.Divider)
            Text(
                "Only full model files are listed. Split files, vision projectors, draft (MTP) files and imatrix files are skipped. " +
                    "Pre-download checks treat the whole file as used. After download, TierRun reads GGUF metadata and plans the real hot and cold tiers.",
                style = MaterialTheme.typography.labelSmall,
                color = TierColors.TextMuted,
            )
        }
    }
}

@Composable
private fun RepoCard(
    repo: HfRepo,
    selected: Boolean,
    files: List<HfFile>,
    filesLoading: Boolean,
    filesError: String?,
    device: DeviceProfile,
    contextLimit: Int,
    tasks: Map<String, DownloadTask>,
    libraryNames: Set<String>,
    onSelect: () -> Unit,
    onDownload: (HfFile) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (DownloadTask) -> Unit,
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = if (selected) TierColors.SurfaceHigh else TierColors.Surface),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        repo.id,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${Formatters.count(repo.downloads)} downloads · ${Formatters.count(repo.likes)} likes" +
                            (repo.pipelineTag?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = TierColors.TextMuted,
                    )
                }
                if (repo.gated) {
                    Spacer(Modifier.width(8.dp))
                    StatusPill("Gated", TierColors.Amber)
                }
            }
            if (selected) {
                HorizontalDivider(color = TierColors.Divider)
                if (filesLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(modifier = Modifier.width(90.dp), color = TierColors.Teal)
                        Spacer(Modifier.width(10.dp))
                        Text("Reading file list…", style = MaterialTheme.typography.bodySmall, color = TierColors.TextMuted)
                    }
                }
                if (filesError != null) ErrorText(filesError)
                files.forEach { file ->
                    val fileName = HuggingFaceClient.hfFileName(repo.id, file.path)
                    FileRow(
                        file = file,
                        device = device,
                        contextLimit = contextLimit,
                        task = tasks[file.downloadUrl],
                        downloaded = libraryNames.contains(fileName),
                        onDownload = { onDownload(file) },
                        onCancel = { onCancel(file.downloadUrl) },
                        onRetry = { task -> onRetry(task) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FileRow(
    file: HfFile,
    device: DeviceProfile,
    contextLimit: Int,
    task: DownloadTask?,
    downloaded: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onRetry: (DownloadTask) -> Unit,
) {
    val quick = remember(file.sizeBytes, device, contextLimit) {
        MemoryPlanner.quickEstimate(device, file.sizeBytes, contextLimit)
    }
    val sizeWarning = remember(file.path, file.sizeBytes) { ModelSizeCheck.warning(file.path, file.sizeBytes) }
    val color = if (quick.fit == FitLevel.SAFE) TierColors.Green else TierColors.Amber
    val active = task != null && (task.status == DownloadStatus.RUNNING || task.status == DownloadStatus.QUEUED)
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusPill(file.quant, TierColors.Teal)
            Spacer(Modifier.width(8.dp))
            Text(Formatters.bytes(file.sizeBytes), style = MaterialTheme.typography.bodySmall, color = TierColors.Text)
            Spacer(Modifier.weight(1f))
            when {
                downloaded -> StatusPill("Downloaded", TierColors.Green)
                active -> TextButton(onClick = onCancel) { Text("Cancel") }
                task != null && (task.status == DownloadStatus.FAILED || task.status == DownloadStatus.CANCELLED) ->
                    Button(
                        onClick = { onRetry(task) },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) { Text(if (task.downloadedBytes > 0L) "Resume" else "Retry") }
                else -> Button(
                    onClick = onDownload,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) { Text("Download") }
            }
        }
        Text(
            file.path.substringAfterLast('/'),
            style = MaterialTheme.typography.bodySmall,
            color = TierColors.TextMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (task != null && task.status == DownloadStatus.RUNNING) {
            LinearProgressIndicator(
                progress = task.fraction,
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = TierColors.Teal,
                trackColor = TierColors.SurfaceHigher,
            )
            val detail = buildString {
                append((task.fraction * 100).toInt().coerceIn(0, 100)).append("%")
                if (task.totalBytes > 0L) {
                    append(" · ").append(Formatters.bytes(task.downloadedBytes))
                    append(" / ").append(Formatters.bytes(task.totalBytes))
                }
                if (task.bytesPerSecond > 0L) {
                    append(" · ").append(Formatters.speedShort(task.bytesPerSecond))
                    if (task.totalBytes > task.downloadedBytes) {
                        append(" · ").append(Formatters.duration((task.totalBytes - task.downloadedBytes) / task.bytesPerSecond)).append(" left")
                    }
                }
            }
            Text(detail, style = MaterialTheme.typography.labelSmall, color = TierColors.Teal)
        } else if (task != null && task.status == DownloadStatus.QUEUED) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = TierColors.Teal,
                trackColor = TierColors.SurfaceHigher,
            )
            Text("Queued · waits for the current download", style = MaterialTheme.typography.labelSmall, color = TierColors.Teal)
        } else if (task != null && !downloaded && (task.status == DownloadStatus.FAILED || task.status == DownloadStatus.CANCELLED)) {
            Text(
                task.error ?: if (task.status == DownloadStatus.CANCELLED) "Paused · partial file kept for resume" else "Download failed",
                style = MaterialTheme.typography.labelSmall,
                color = if (task.status == DownloadStatus.FAILED) TierColors.Red else TierColors.TextMuted,
            )
        }
        if (sizeWarning != null) {
            Text(sizeWarning, style = MaterialTheme.typography.labelSmall, color = TierColors.Red)
        } else {
            Text(
                if (quick.fit == FitLevel.SAFE) "Pre-check: fits in safe RAM if dense"
                else "Pre-check: larger than safe RAM (${Formatters.bytes(quick.safeBudgetBytes)} budget)",
                style = MaterialTheme.typography.labelSmall,
                color = color,
            )
        }
    }
}

@Composable
private fun DownloadRow(
    task: DownloadTask,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val color = when (task.status) {
        DownloadStatus.COMPLETED -> TierColors.Green
        DownloadStatus.FAILED -> TierColors.Red
        DownloadStatus.CANCELLED -> TierColors.TextMuted
        DownloadStatus.RUNNING, DownloadStatus.QUEUED -> TierColors.Teal
    }
    val label = when (task.status) {
        DownloadStatus.QUEUED -> "Queued"
        DownloadStatus.RUNNING -> "Downloading"
        DownloadStatus.COMPLETED -> "Added to library"
        DownloadStatus.FAILED -> "Failed"
        DownloadStatus.CANCELLED -> "Paused"
    }
    ElevatedCard(colors = CardDefaults.elevatedCardColors(containerColor = TierColors.Surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(task.displayName, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(task.fileName, style = MaterialTheme.typography.labelSmall, color = TierColors.TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                StatusPill(label, color)
            }
            if (task.status == DownloadStatus.RUNNING) {
                LinearProgressIndicator(
                    progress = task.fraction,
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = TierColors.Teal,
                    trackColor = TierColors.SurfaceHigher,
                )
            } else if (task.status == DownloadStatus.QUEUED) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = TierColors.Teal,
                    trackColor = TierColors.SurfaceHigher,
                )
            }
            val details = buildString {
                if (task.totalBytes > 0L) {
                    append(Formatters.bytes(task.downloadedBytes))
                    append(" / ")
                    append(Formatters.bytes(task.totalBytes))
                } else if (task.downloadedBytes > 0L) {
                    append(Formatters.bytes(task.downloadedBytes))
                    append(" downloaded")
                }
                if (task.status == DownloadStatus.RUNNING && task.bytesPerSecond > 0L) {
                    append(" · ")
                    append(Formatters.speedShort(task.bytesPerSecond))
                    if (task.totalBytes > task.downloadedBytes) {
                        val eta = (task.totalBytes - task.downloadedBytes) / task.bytesPerSecond
                        append(" · ")
                        append(Formatters.duration(eta))
                        append(" left")
                    }
                }
            }
            if (details.isNotBlank()) {
                Text(details, style = MaterialTheme.typography.labelSmall, color = TierColors.TextMuted)
            }
            if (task.error != null) {
                Text(task.error, style = MaterialTheme.typography.bodySmall, color = TierColors.Red)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                when (task.status) {
                    DownloadStatus.RUNNING, DownloadStatus.QUEUED -> {
                        TextButton(onClick = onCancel) { Text("Cancel") }
                    }
                    DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
                        TextButton(onClick = onDismiss) { Text("Dismiss") }
                        Spacer(Modifier.width(6.dp))
                        Button(onClick = onRetry) { Text(if (task.downloadedBytes > 0L) "Resume" else "Retry") }
                    }
                    DownloadStatus.COMPLETED -> {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = TierColors.Green, modifier = Modifier.width(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Model file is on storage", style = MaterialTheme.typography.labelSmall, color = TierColors.TextMuted)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onDismiss) { Text("Dismiss") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContextSelector(contextLimit: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Context cap for plans and the next load", style = MaterialTheme.typography.labelLarge, color = TierColors.Text)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(512, 1024, 2048, 4096).forEach { value ->
                FilterChip(
                    selected = contextLimit == value,
                    onClick = { onSelect(value) },
                    label = { Text(value.toString()) },
                )
            }
        }
        Text(
            "The planner lowers the context further when RAM is tight. Reload a loaded model to apply a change.",
            style = MaterialTheme.typography.labelSmall,
            color = TierColors.TextFaint,
        )
    }
}

@Composable
private fun ModelsHeader(
    loadedName: String?,
    budget: Long,
    freeStorage: Long,
    modelCount: Int,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.horizontalGradient(listOf(TierColors.Violet.copy(alpha = 0.16f), TierColors.Surface)))
            .border(1.dp, TierColors.BorderSoft, RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text("Models", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "Download, load and delete GGUF models on this phone. Weight files stay in app storage.",
            style = MaterialTheme.typography.bodySmall,
            color = TierColors.TextMuted,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StatusPill("$modelCount on device", TierColors.Teal)
            StatusPill("RAM budget ${Formatters.bytes(budget)}", TierColors.Violet)
            StatusPill("Free ${Formatters.bytes(freeStorage)}", TierColors.TextMuted)
        }
        if (loadedName != null) {
            Text(
                "Loaded now: $loadedName",
                style = MaterialTheme.typography.labelSmall,
                color = TierColors.Teal,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun ModelCard(
    model: ModelRecord,
    plan: MemoryPlan,
    isLoaded: Boolean,
    loadingThis: Boolean,
    loadProgress: Float,
    busy: Boolean,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onDetails: () -> Unit,
    onOpenChat: () -> Unit,
    onDelete: () -> Unit,
) {
    val color = fitColor(plan.fit)
    val cardShape = RoundedCornerShape(18.dp)
    ElevatedCard(
        modifier = Modifier.fillMaxWidth().border(
            1.dp,
            if (isLoaded) TierColors.Teal.copy(alpha = 0.60f) else color.copy(alpha = 0.22f),
            cardShape,
        ),
        shape = cardShape,
        colors = CardDefaults.elevatedCardColors(containerColor = TierColors.Surface),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(model.displayName, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${model.quant} · ${model.architecture} · ${if (model.isMoE) "Mixture-of-Experts" else "dense"} · ${Formatters.bytes(model.sizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TierColors.TextMuted,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    StatusPill(plan.fit.label, color)
                    if (isLoaded) {
                        Spacer(Modifier.height(4.dp))
                        StatusPill("Loaded", TierColors.Teal)
                    }
                }
            }
            TierBar(hotPercent = plan.hotPercent, isMoE = model.isMoE && model.coldTensorBytes > 0L)
            Text(
                if (model.isMoE) "Always-used core ${Formatters.percent(plan.hotPercent)} · cold expert weights ${Formatters.percent(1.0 - plan.hotPercent)}"
                else "Dense: all weights are used for each token",
                style = MaterialTheme.typography.labelSmall,
                color = TierColors.TextMuted,
            )
            Text(plan.summary, style = MaterialTheme.typography.bodySmall, color = TierColors.TextMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(
                "Planned RAM ${Formatters.bytes(plan.plannedRamBytes)} · budget ${Formatters.bytes(plan.safeBudgetBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = if (plan.plannedRamBytes <= plan.safeBudgetBytes) TierColors.Text else TierColors.Amber,
            )
            if (loadingThis) {
                LinearProgressIndicator(
                    progress = loadProgress,
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = TierColors.Teal,
                    trackColor = TierColors.SurfaceHigher,
                )
                Text("Loading model… ${(loadProgress * 100).toInt().coerceIn(0, 100)}%", style = MaterialTheme.typography.labelSmall, color = TierColors.Teal)
            }
            // Clear main actions: load or unload, chat, details and delete.
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        when {
                            isLoaded -> onUnload()
                            !plan.canLoad -> onDetails()
                            else -> onLoad()
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !loadingThis && !busy,
                    colors = if (isLoaded) ButtonDefaults.buttonColors(
                        containerColor = TierColors.SurfaceHigher,
                        contentColor = TierColors.Text,
                    ) else ButtonDefaults.buttonColors(),
                ) {
                    Text(
                        when {
                            loadingThis -> "Loading…"
                            isLoaded -> "Unload model"
                            !plan.canLoad -> "View plan"
                            plan.fit == FitLevel.TIGHT -> "Load anyway"
                            else -> "Load model"
                        },
                    )
                }
                if (isLoaded) {
                    OutlinedButton(onClick = onOpenChat, enabled = !busy) { Text("Chat") }
                }
                OutlinedButton(onClick = onDetails, enabled = !loadingThis) { Text("Details") }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    model.fileName,
                    style = MaterialTheme.typography.labelSmall,
                    color = TierColors.TextFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDelete, enabled = !busy) {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = TierColors.Red, modifier = Modifier.width(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Delete", color = TierColors.Red)
                }
            }
        }
    }
}

@Composable
private fun TierBar(hotPercent: Double, isMoE: Boolean) {
    val hot = hotPercent.toFloat().coerceIn(0f, 1f)
    Row(
        Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(TierColors.SurfaceHigher),
    ) {
        if (hot > 0f) {
            Box(Modifier.weight(hot).fillMaxSize().background(if (isMoE) TierColors.Teal else TierColors.Sky))
        }
        if (hot < 1f) {
            Box(Modifier.weight(1f - hot).fillMaxSize().background(TierColors.TextFaint.copy(alpha = 0.55f)))
        }
    }
}

@Composable
private fun PlanDialog(
    model: ModelRecord,
    plan: MemoryPlan,
    device: DeviceProfile,
    isLoaded: Boolean,
    loading: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onLoad: () -> Unit,
) {
    val color = fitColor(plan.fit)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TierColors.Surface,
        title = {
            Column {
                Text(model.displayName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${model.fileName} · ${model.quant} · ${Formatters.bytes(model.sizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TierColors.TextMuted,
                    fontFamily = FontFamily.Monospace,
                )
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(plan.fit.label, color)
                Text(plan.summary, style = MaterialTheme.typography.bodySmall, color = TierColors.Text)
                plan.reasons.forEach { reason ->
                    Text("• $reason", style = MaterialTheme.typography.bodySmall, color = TierColors.Red)
                }
                HorizontalDivider(color = TierColors.Divider, modifier = Modifier.padding(vertical = 4.dp))
                Text("RAM plan for this device", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                PlanRow("Safe RAM budget", Formatters.bytes(plan.safeBudgetBytes))
                PlanRow(
                    if (plan.fit == FitLevel.TIGHT) "Planned RAM use (above budget)" else "Planned RAM use",
                    Formatters.bytes(plan.plannedRamBytes),
                    if (plan.plannedRamBytes <= plan.safeBudgetBytes) TierColors.Green else TierColors.Amber,
                )
                PlanRow("Minimum working set", Formatters.bytes(plan.minimumRamBytes))
                PlanRow("Worst case: all file pages cached", Formatters.bytes(plan.worstCaseRamBytes))
                PlanRow("Always-used core", "${Formatters.bytes(plan.hotBytes)} (${Formatters.percent(plan.hotPercent)})")
                PlanRow("Cold expert weights", Formatters.bytes(plan.coldBytes))
                PlanRow("Cold weights cached in RAM", Formatters.bytes(plan.coldResidentBytes))
                PlanRow("Cold weights read on demand", Formatters.bytes(plan.storageStreamedBytes))
                PlanRow("KV cache (${plan.contextSize} tokens)", Formatters.bytes(plan.kvBytes))
                PlanRow("Compute buffers + app overhead", Formatters.bytes(plan.computeBytes + plan.appOverheadBytes))
                HorizontalDivider(color = TierColors.Divider, modifier = Modifier.padding(vertical = 4.dp))
                Text("Tuning chosen for this device", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                PlanRow(
                    "Context length",
                    "${plan.contextSize} tokens (requested ${plan.requestedContextSize}" +
                        (if (model.contextLength > 0) ", model max ${model.contextLength}" else "") + ")",
                )
                PlanRow("CPU threads", "${plan.threads} (${device.bigCoreCount} fast of ${device.cpuCount} cores)")
                PlanRow("Batch / micro-batch", "${plan.batchSize} / ${plan.ubatchSize}")
                PlanRow("Weight load mode", if (plan.useMmap) "mmap on · mlock off" else "copy into RAM")
                PlanRow("On-demand tensor reads", plan.lazyMode)
                PlanRow("KV cache precision", plan.kvPrecision.label)
                HorizontalDivider(color = TierColors.Divider, modifier = Modifier.padding(vertical = 4.dp))
                Text("How the tiers move", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "The GGUF file stays on storage. Android loads weight pages when the engine reads them and can drop clean " +
                        "pages when RAM is needed. Experts not chosen for the current token are not read. Context, compute " +
                        "buffers and app overhead use normal RAM and must fit the budget. File-backed weight pages are " +
                        "reclaimable; anonymous memory is not.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TierColors.TextMuted,
                )
                if (plan.warnings.isNotEmpty()) {
                    HorizontalDivider(color = TierColors.Divider, modifier = Modifier.padding(vertical = 4.dp))
                    Text("Warnings", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = TierColors.Amber)
                    plan.warnings.forEach { warning ->
                        Text("• $warning", style = MaterialTheme.typography.bodySmall, color = TierColors.TextMuted)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onLoad, enabled = plan.canLoad && !busy) {
                Text(
                    when {
                        loading -> "Loading…"
                        isLoaded && plan.canLoad -> "Reload model"
                        plan.fit == FitLevel.TIGHT -> "Load anyway"
                        else -> "Load model"
                    },
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
