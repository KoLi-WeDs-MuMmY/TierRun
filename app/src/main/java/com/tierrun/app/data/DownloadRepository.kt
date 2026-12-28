package com.tierrun.app.data

import com.tierrun.app.model.DownloadTask
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** In-process download state. The foreground service owns the transfer; the UI only observes it. */
object DownloadRepository {
    private val _tasks = MutableStateFlow<Map<String, DownloadTask>>(emptyMap())
    val tasks: StateFlow<Map<String, DownloadTask>> = _tasks.asStateFlow()

    fun put(task: DownloadTask) {
        _tasks.update { it + (task.id to task) }
    }

    fun get(id: String): DownloadTask? = _tasks.value[id]

    fun remove(id: String) {
        _tasks.update { it - id }
    }

    fun activeTask(): DownloadTask? = _tasks.value.values.firstOrNull {
        it.status == com.tierrun.app.model.DownloadStatus.QUEUED || it.status == com.tierrun.app.model.DownloadStatus.RUNNING
    }
}
