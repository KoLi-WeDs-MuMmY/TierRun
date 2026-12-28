package com.tierrun.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tierrun.app.core.ContextCompactor
import com.tierrun.app.core.Formatters
import com.tierrun.app.core.MemoryPlanner
import com.tierrun.app.model.ChatTurn
import com.tierrun.app.model.FitLevel
import com.tierrun.app.model.StorageKind

@Composable
fun ChatScreen(vm: AppViewModel) {
    val loaded by vm.loaded.collectAsStateWithLifecycle()
    val engine by vm.engineState.collectAsStateWithLifecycle()
    val chat by vm.chat.collectAsStateWithLifecycle()
    val plans by vm.plans.collectAsStateWithLifecycle()
    val device by vm.device.collectAsStateWithLifecycle()
    val mode by vm.chatMode.collectAsStateWithLifecycle()
    val ctx by vm.contextStatus.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val lastLength = chat.lastOrNull()?.content?.length ?: 0

    LaunchedEffect(chat.size, lastLength) {
        if (chat.isNotEmpty()) {
            runCatching { listState.scrollToItem(chat.lastIndex) }
        }
    }

    val info = loaded
    if (info == null) {
        Column(
            modifier = Modifier.fillMaxSize().background(TierColors.ObsidianGlow).padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("No model loaded", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Pick a model on the Models tab, open its plan, and load it. The plan warns you how much RAM the model will use.",
                style = MaterialTheme.typography.bodyMedium,
                color = TierColors.TextMuted,
                textAlign = TextAlign.Center,
            )
            if (engine.loading) {
                Spacer(Modifier.height(18.dp))
                LinearProgressIndicator(
                    progress = engine.loadProgress,
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = TierColors.Violet,
                    trackColor = TierColors.SurfaceHigher,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Loading model… ${(engine.loadProgress * 100).toInt().coerceIn(0, 100)}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = TierColors.Violet,
                )
            }
            if (engine.loadError != null) {
                Spacer(Modifier.height(14.dp))
                ErrorText(engine.loadError ?: "")
            }
            Spacer(Modifier.height(18.dp))
            Button(onClick = { vm.selectTab(0) }) { Text("Choose a model") }
        }
        return
    }

    val plan = plans[info.modelId]
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 12.dp)) {
        Spacer(Modifier.height(6.dp))
        // IDE-like model header with depth and a glow edge.
        Box(
            Modifier.fillMaxWidth()
                .shadow(18.dp, RoundedCornerShape(18.dp), ambientColor = mode.accent, spotColor = mode.accent)
                .clip(RoundedCornerShape(18.dp))
                .background(TierColors.AccentGlow)
                .border(1.dp, TierColors.Border, RoundedCornerShape(18.dp))
                .padding(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            info.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                        )
                        Text(
                            "llama.cpp · mmap · ctx ${info.contextSize} · ${info.threads} threads · KV ${info.kvPrecision}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TierColors.TextMuted,
                        )
                        Text(
                            "flash-attn ${if (info.flashAttention) "on" else "off"} · lazy ${info.lazyMode}" +
                                (if (info.moeCacheMib > 0) " · MoE cache ${info.moeCacheMib} MB" else "") +
                                " · CPU backend",
                            style = MaterialTheme.typography.labelSmall,
                            color = TierColors.TextFaint,
                        )
                    }
                    if (plan != null) {
                        Spacer(Modifier.width(8.dp))
                        StatusPill(plan.fit.label, fitColor(plan.fit))
                    }
                }
                // Context meter: RAM share, ROM share and the 35% auto-summary mark.
                ContextMeter(used = ctx.usedTokens, limit = info.contextSize, accent = mode.accent)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    OutlinedButton(
                        onClick = { vm.unloadModel() },
                        enabled = !engine.generating && !engine.loading,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) { Text("Unload") }
                    TextButton(onClick = { vm.clearChat() }, enabled = !engine.generating && chat.isNotEmpty()) { Text("Clear chat") }
                    TextButton(onClick = { vm.selectTab(0) }) { Text("Models") }
                }
            }
        }
        // Chat theme selector.
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ChatMode.entries.forEach { item ->
                FilterChip(
                    selected = mode == item,
                    onClick = { vm.setChatMode(item) },
                    label = { Text(item.label, fontFamily = if (item.mono) FontFamily.Monospace else null) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = item.accent.copy(alpha = 0.20f),
                        selectedLabelColor = item.accent,
                    ),
                )
            }
        }
        Text(
            mode.tagline,
            style = MaterialTheme.typography.labelSmall,
            color = TierColors.TextFaint,
            modifier = Modifier.padding(start = 4.dp, top = 2.dp),
        )
        if (engine.memoryNotice != null) {
            Spacer(Modifier.height(8.dp))
            ErrorText(engine.memoryNotice ?: "")
        }
        if (ctx.summary.isNotBlank() || ctx.archivedTurns > 0) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(TierColors.Violet.copy(alpha = 0.10f))
                    .border(1.dp, TierColors.Violet.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (ctx.summarising) "Summarising older messages in the background…"
                    else "Auto-summary active · ${ctx.archivedTurns} older turns on ROM (${Formatters.bytes(ctx.romBytes)}) · RAM keeps the recent turns (60/40 split)",
                    style = MaterialTheme.typography.labelSmall,
                    color = TierColors.Violet,
                )
            }
        }
        if (plan?.fit == FitLevel.TIGHT) {
            Text(
                "Tight RAM plan: replies can be slow, and generation stops if Android needs memory.",
                style = MaterialTheme.typography.labelSmall,
                color = TierColors.Amber,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (chat.isEmpty()) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (mode.mono) "// ready" else "Ask anything",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = mode.accent,
                        fontFamily = if (mode.mono) FontFamily.Monospace else null,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Replies are generated on this phone. Weight pages load from storage through mmap " +
                            "when a token needs them. Context is summarised after ${(ContextCompactor.SUMMARY_TRIGGER_FRACTION * 100).toInt()}% use. " +
                            "Measured speed appears under each reply.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TierColors.TextMuted,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(chat) { index, turn ->
                        ChatBubble(
                            turn = turn,
                            pending = engine.generating && index == chat.lastIndex,
                            mode = mode,
                        )
                    }
                }
            }
        }
        if (engine.generating) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                color = mode.accent,
                trackColor = TierColors.SurfaceHigher,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(if (mode.mono) "Ask for code…" else "Message", fontFamily = if (mode.mono) FontFamily.Monospace else null) },
                enabled = !engine.generating && !engine.loading,
                maxLines = 4,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = mode.accent,
                    unfocusedBorderColor = TierColors.Border,
                    focusedContainerColor = TierColors.Surface,
                    unfocusedContainerColor = TierColors.Surface,
                ),
            )
            Button(
                onClick = {
                    if (engine.generating) {
                        vm.stopGeneration()
                    } else {
                        val text = input.trim()
                        if (text.isNotEmpty()) {
                            vm.sendMessage(text)
                            input = ""
                        }
                    }
                },
                enabled = engine.generating || (input.isNotBlank() && !engine.loading),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (engine.generating) TierColors.Red else mode.accent,
                    contentColor = Color(0xFF07080B),
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Icon(
                    if (engine.generating) Icons.Default.Close else Icons.Default.Send,
                    contentDescription = null,
                    modifier = Modifier.width(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(if (engine.generating) "Stop" else "Send", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ContextMeter(used: Int, limit: Int, accent: Color) {
    val fraction = if (limit > 0) (used.toDouble() / limit.toDouble()).coerceIn(0.0, 1.0).toFloat() else 0f
    val trigger = ContextCompactor.SUMMARY_TRIGGER_FRACTION.toFloat()
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(
            Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(TierColors.SurfaceHigher),
        ) {
            Box(
                Modifier.fillMaxWidth(fraction.coerceAtLeast(0.01f)).height(6.dp)
                    .background(Brush.horizontalGradient(listOf(accent, TierColors.Violet))),
            )
            // 35% trigger mark.
            Box(
                Modifier.fillMaxWidth(trigger).height(6.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(Modifier.width(2.dp).height(6.dp).background(TierColors.Gold))
            }
        }
        Text(
            "ctx $used / $limit tokens (${(fraction * 100).toInt()}%) · auto-summary at ${(trigger * 100).toInt()}% · " +
                "RAM ${(ContextCompactor.RAM_SHARE * 100).toInt()}% / ROM ${(ContextCompactor.ROM_SHARE * 100).toInt()}%",
            style = MaterialTheme.typography.labelSmall,
            color = TierColors.TextFaint,
        )
    }
}

@Composable
private fun ChatBubble(turn: ChatTurn, pending: Boolean, mode: ChatMode) {
    val isUser = turn.role == "user"
    val shape = RoundedCornerShape(
        topStart = 16.dp,
        topEnd = 16.dp,
        bottomStart = if (isUser) 16.dp else 4.dp,
        bottomEnd = if (isUser) 4.dp else 16.dp,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(0.92f)
                .shadow(10.dp, shape, ambientColor = mode.accent, spotColor = Color.Black)
                .clip(shape)
                .background(
                    if (isUser) Brush.horizontalGradient(
                        listOf(mode.accent.copy(alpha = 0.22f), TierColors.SurfaceHigh),
                    ) else Brush.verticalGradient(listOf(mode.bubble, TierColors.Surface)),
                )
                .border(
                    1.dp,
                    if (isUser) mode.accent.copy(alpha = 0.45f) else TierColors.BorderSoft,
                    shape,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = if (isUser) "you ›" else when {
                    mode.mono -> "assistant ›"
                    else -> "assistant"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (isUser) mode.accent else TierColors.TextFaint,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(4.dp))
            val text = if (turn.content.isEmpty() && pending) "…" else turn.content
            if (isUser || !text.contains("```")) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (turn.isError) TierColors.Red else TierColors.Text,
                    fontFamily = if (!isUser && mode.mono) FontFamily.Monospace else null,
                    lineHeight = 21.sp,
                )
            } else {
                MarkdownishText(text = text, mode = mode)
            }
            if (!turn.stats.isNullOrBlank()) {
                Text(
                    turn.stats ?: "",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (turn.isError) TierColors.Red else TierColors.TextMuted,
                    modifier = Modifier.padding(top = 6.dp),
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

/** Small renderer that gives fenced code blocks an IDE-style panel and keeps prose readable. */
@Composable
private fun MarkdownishText(text: String, mode: ChatMode) {
    val parts = text.split("```")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        parts.forEachIndexed { index, part ->
            if (part.isBlank()) return@forEachIndexed
            if (index % 2 == 1) {
                val firstBreak = part.indexOf('\n')
                val lang = if (firstBreak in 1..24) part.substring(0, firstBreak).trim() else ""
                val code = if (firstBreak in 1..24) part.substring(firstBreak + 1) else part
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF06070A))
                        .border(1.dp, mode.accent.copy(alpha = 0.30f), RoundedCornerShape(10.dp)),
                ) {
                    Row(
                        Modifier.fillMaxWidth().background(TierColors.SurfaceHigh).padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("● ● ●", style = MaterialTheme.typography.labelSmall, color = TierColors.TextFaint)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            lang.ifBlank { "code" },
                            style = MaterialTheme.typography.labelSmall,
                            color = mode.accent,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Text(
                        code.trimEnd(),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFD7E2F7),
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 18.sp,
                        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(10.dp),
                    )
                }
            } else {
                Text(
                    part.trim(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TierColors.Text,
                    lineHeight = 21.sp,
                )
            }
        }
    }
}

@Composable
fun DeviceScreen(vm: AppViewModel) {
    val d by vm.device.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Device scan", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "TierRun re-reads RAM, CPU and storage each time you refresh.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TierColors.TextMuted,
                )
            }
            OutlinedButton(onClick = { vm.refreshDevice() }) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.width(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Refresh")
            }
        }

        DeviceCard("RAM") {
            PlanRow("Total RAM", Formatters.bytes(d.totalRamBytes))
            PlanRow("Available now", Formatters.bytes(d.availRamBytes), if (d.lowMemory) TierColors.Red else TierColors.Text)
            PlanRow("Android low-memory threshold", Formatters.bytes(d.thresholdBytes))
            PlanRow("Low-memory flag", if (d.lowMemory) "YES · do not load" else "No", if (d.lowMemory) TierColors.Red else TierColors.Green)
            PlanRow("Low-RAM device", if (d.lowRamDevice) "Yes" else "No", if (d.lowRamDevice) TierColors.Amber else TierColors.Text)
            PlanRow("App memory class", "${d.memoryClassMb} MB (large heap ${d.largeMemoryClassMb} MB)")
            PlanRow("Java heap cap", Formatters.bytes(d.javaMaxHeapBytes))
            HorizontalDivider(color = TierColors.Divider, modifier = Modifier.padding(vertical = 4.dp))
            PlanRow("Safe model budget now", Formatters.bytes(MemoryPlanner.safeBudget(d)), TierColors.Teal)
            PlanRow("System reserve", Formatters.bytes(MemoryPlanner.systemReserve(d)))
            PlanRow("App overhead reserve", Formatters.bytes(MemoryPlanner.APP_OVERHEAD_BYTES))
        }

        DeviceCard("CPU, GPU and NPU") {
            PlanRow("Device", d.deviceName)
            PlanRow("Android", "${d.androidRelease} (API ${d.sdkInt})")
            PlanRow("CPU ABI", d.abi)
            PlanRow("Native ABI supported", if (d.nativeAbiSupported) "Yes" else "No · arm64-v8a / x86_64 required", if (d.nativeAbiSupported) TierColors.Green else TierColors.Red)
            PlanRow("CPU cores", "${d.cpuCount}")
            PlanRow("Fast cores (frequency guess)", "${d.bigCoreCount}")
            PlanRow("SoC", d.soc)
            PlanRow("CPU features read", d.cpuFeatures.joinToString(", ").ifBlank { "Not readable on this device" })
            HorizontalDivider(color = TierColors.Divider, modifier = Modifier.padding(vertical = 4.dp))
            PlanRow("GPU compute", "Not used · this engine build is CPU only", TierColors.Amber)
            PlanRow("NPU compute", "Not used · this engine build is CPU only", TierColors.Amber)
            Text(
                "The bundled llama.cpp library has CPU backends only. GPU (Vulkan/OpenCL) and NPU (vendor SDK) " +
                    "need a different native build, so TierRun does not claim to use them. Loads ask Android to " +
                    "close background apps and cancel automatically when the model does not fit free RAM.",
                style = MaterialTheme.typography.labelSmall,
                color = TierColors.TextFaint,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        DeviceCard("Storage (ROM)") {
            PlanRow("Free for models", if (d.storageFreeBytes >= 0L) Formatters.bytes(d.storageFreeBytes) else "Unknown")
            PlanRow("Total volume size", if (d.storageTotalBytes > 0L) Formatters.bytes(d.storageTotalBytes) else "Unknown")
            PlanRow(
                "Storage kind",
                when (d.storageKind) {
                    StorageKind.INTERNAL_FLASH -> "Internal flash (app-specific)"
                    StorageKind.REMOVABLE -> "Removable storage"
                    StorageKind.UNKNOWN -> "Unknown"
                },
            )
            PlanRow("Storage bus (best guess)", d.storageBus)
            Text(
                "Model files and the context archive (summary + old turns) live in app-specific storage and need no " +
                    "storage permission. They are removed when you uninstall the app.",
                style = MaterialTheme.typography.labelSmall,
                color = TierColors.TextFaint,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        DeviceCard("Inference engine") {
            PlanRow("Engine", "llama.cpp via net.ladenthin:llama-android 6.0.0")
            PlanRow("Backends in this build", "CPU only · arm64-v8a + x86_64")
            PlanRow("Weight load mode", "mmap on · mlock off")
            PlanRow("Flash attention", "On")
            PlanRow("MoE expert cache", "Spare RAM after core + context")
            PlanRow("Parallel sequences", "1")
            PlanRow("Minimum Android", "9 (API 28)")
        }

        DeviceCard("How TierRun uses memory") {
            Bullet("1. Download: the GGUF file goes to storage. TierRun reads its header and tensor list, not the weights.")
            Bullet("2. Plan: the always-used core, cold expert weights, KV cache, compute buffers and app overhead are sized for this phone.")
            Bullet("3. Load: other background apps are asked to close. If free RAM drops below the plan, the load cancels itself.")
            Bullet("4. Generate: Android loads weight pages through mmap on demand, and spare RAM caches part of the cold experts.")
            Bullet("5. Context: recent turns (60% share) stay in RAM. At 35% use, older turns are summarised in the background and saved to ROM (40% share), then dropped from RAM.")
            Bullet("Dense models use every weight for every token. Larger-than-RAM dense models will be slow and land in the tight plan.")
            Bullet("Speed depends on the phone, RAM speed, storage, heat, context length and model. TierRun reports the measured rate under each reply.")
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun DeviceCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(
        shape = RoundedCornerShape(18.dp),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 10.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = TierColors.Panel),
        modifier = Modifier.fillMaxWidth().border(1.dp, TierColors.BorderSoft, RoundedCornerShape(18.dp)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = TierColors.Teal,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(4.dp))
            content()
        }
    }
}

@Composable
private fun Bullet(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text("▸", color = TierColors.Violet, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(7.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = TierColors.TextMuted)
    }
}
