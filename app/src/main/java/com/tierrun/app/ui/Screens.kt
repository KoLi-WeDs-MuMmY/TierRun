package com.tierrun.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tierrun.app.core.DeviceProfiler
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
            modifier = Modifier.fillMaxSize().padding(24.dp),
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
                    color = TierColors.Teal,
                    trackColor = TierColors.SurfaceHigher,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Loading model… ${(engine.loadProgress * 100).toInt().coerceIn(0, 100)}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = TierColors.Teal,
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
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(4.dp))
        ElevatedCard(colors = CardDefaults.elevatedCardColors(containerColor = TierColors.Surface)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            info.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                        )
                        Text(
                            "mmap · ctx ${info.contextSize} · ${info.threads} threads · KV ${info.kvPrecision} · lazy ${info.lazyMode}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TierColors.TextMuted,
                        )
                    }
                    if (plan != null) {
                        Spacer(Modifier.width(8.dp))
                        StatusPill(plan.fit.label, fitColor(plan.fit))
                    }
                }
                if (plan != null) {
                    Text(
                        "Planned RAM ${Formatters.bytes(plan.plannedRamBytes)} of ${Formatters.bytes(plan.safeBudgetBytes)} safe budget. " +
                            "Reload after changing the context cap or if free RAM drops.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TierColors.TextFaint,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
        if (engine.memoryNotice != null) {
            Spacer(Modifier.height(8.dp))
            ErrorText(engine.memoryNotice ?: "")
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
                    Text("Ask anything", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Replies are generated on this phone. Only the weight pages needed for the current token come into RAM; " +
                            "cold expert pages stay on storage. Measured speed appears under each reply.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TierColors.TextMuted,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(chat) { index, turn ->
                        ChatBubble(turn = turn, pending = engine.generating && index == chat.lastIndex)
                    }
                }
            }
        }
        if (engine.generating) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                color = TierColors.Teal,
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
                placeholder = { Text("Message") },
                enabled = !engine.generating && !engine.loading,
                maxLines = 4,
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
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Icon(
                    if (engine.generating) Icons.Default.Close else Icons.Default.Send,
                    contentDescription = null,
                    modifier = Modifier.width(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(if (engine.generating) "Stop" else "Send")
            }
        }
    }
}

@Composable
private fun ChatBubble(turn: ChatTurn, pending: Boolean) {
    val isUser = turn.role == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(0.9f)
                .clip(
                    RoundedCornerShape(
                        topStart = 14.dp,
                        topEnd = 14.dp,
                        bottomStart = if (isUser) 14.dp else 4.dp,
                        bottomEnd = if (isUser) 4.dp else 14.dp,
                    ),
                )
                .background(if (isUser) TierColors.TealDark.copy(alpha = 0.55f) else TierColors.SurfaceHigh)
                .padding(10.dp),
        ) {
            val text = if (turn.content.isEmpty() && pending) "…" else turn.content
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (turn.isError) TierColors.Red else TierColors.Text,
            )
            if (!turn.stats.isNullOrBlank()) {
                Text(
                    turn.stats ?: "",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (turn.isError) TierColors.Red else TierColors.TextMuted,
                    modifier = Modifier.padding(top = 4.dp),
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

        DeviceCard("CPU and native engine") {
            PlanRow("Device", d.deviceName)
            PlanRow("Android", "${d.androidRelease} (API ${d.sdkInt})")
            PlanRow("CPU ABI", d.abi)
            PlanRow("Native ABI supported", if (d.nativeAbiSupported) "Yes" else "No · arm64-v8a / x86_64 required", if (d.nativeAbiSupported) TierColors.Green else TierColors.Red)
            PlanRow("CPU cores", "${d.cpuCount}")
            PlanRow("Fast cores (frequency guess)", "${d.bigCoreCount}")
            PlanRow("SoC", d.soc)
            PlanRow("CPU features read", d.cpuFeatures.joinToString(", ").ifBlank { "Not readable on this device" })
        }

        DeviceCard("Storage") {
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
                "Android has no public API for UFS versus eMMC, so the bus line is a sysfs guess. Model files live in " +
                    "app-specific external storage, need no storage permission, and are removed when you uninstall the app.",
                style = MaterialTheme.typography.labelSmall,
                color = TierColors.TextFaint,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        DeviceCard("Inference engine") {
            PlanRow("Engine", "llama.cpp via net.ladenthin:llama-android 6.0.0")
            PlanRow("Backends in this build", "CPU only · arm64-v8a + x86_64")
            PlanRow("Weight load mode", "mmap on · mlock off")
            PlanRow("Prompt RAM cache", "Off (cache-ram = 0)")
            PlanRow("Parallel sequences", "1")
            PlanRow("Minimum Android", "9 (API 28)")
        }

        DeviceCard("How TierRun uses memory") {
            Bullet("1. Download: the GGUF file goes to storage. TierRun reads its header and tensor list, not the weights.")
            Bullet("2. Plan: the always-used core, cold expert weights, KV cache, compute buffers and app overhead are sized for this phone.")
            Bullet("3. Load: llama.cpp memory-maps the file. Android loads weight pages on demand, so cold experts stay on storage until a token needs them.")
            Bullet("4. Guard: normal RAM must hold the KV cache, compute buffers and app overhead. Android can drop clean mapped weight pages, so TierRun blocks loads when that anonymous part will not fit.")
            Bullet("Dense models use every weight for every token. They can still run through mmap, but larger-than-RAM dense models will be slow and land in the tight plan.")
            Bullet("Speed is not fixed. It depends on the phone, RAM speed, storage, heat, context length and model. TierRun reports the measured rate under each reply.")
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun DeviceCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(colors = CardDefaults.elevatedCardColors(containerColor = TierColors.Surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            content()
        }
    }
}

@Composable
private fun Bullet(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text("•", color = TierColors.Teal, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(7.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = TierColors.TextMuted)
    }
}
