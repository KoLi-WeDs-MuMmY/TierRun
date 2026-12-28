package com.tierrun.app.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.tierrun.app.MainActivity
import com.tierrun.app.R
import com.tierrun.app.core.Formatters
import com.tierrun.app.data.DownloadRepository
import com.tierrun.app.data.HuggingFaceClient
import com.tierrun.app.data.ModelStore
import com.tierrun.app.model.DownloadStatus
import com.tierrun.app.model.DownloadTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Resumable model downloads, kept alive by a foreground data-sync notification.
 * Requests run one at a time in arrival order; extra requests wait in a queue.
 * Completed files are parsed as GGUF and added to the library. Partial files stay as .part for resume.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient: OkHttpClient = HuggingFaceClient.defaultClient().newBuilder()
        .readTimeout(120, TimeUnit.SECONDS)
        .build()
    private val lock = Any()
    private val pending = ArrayDeque<DownloadRequest>()
    private var workerJob: Job? = null
    private var activeJob: Job? = null
    private var activeCall: Call? = null
    private var activeId: String? = null
    private var inForeground: Boolean = false

    @Volatile
    private var cancelRequested: Boolean = false

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val request = parseRequest(intent)
                if (request == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val alreadyKnown = synchronized(lock) {
                    activeId == request.id || pending.any { it.id == request.id }
                }
                if (alreadyKnown) {
                    // Mark the task as queued/running again so it never looks lost, and keep
                    // the foreground promise made by startForegroundService().
                    if (!inForeground) {
                        startForegroundNow(
                            title = "Preparing download",
                            text = request.displayName,
                            downloaded = 0L,
                            total = request.totalBytes,
                            indeterminate = true,
                        )
                        inForeground = true
                    }
                    return START_NOT_STICKY
                }
                enqueue(request)
            }
            ACTION_CANCEL -> {
                val id = intent.getStringExtra(EXTRA_ID)
                if (id != null) cancelDownload(id)
            }
            else -> {
                if (!isWorking()) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        activeCall?.cancel()
        activeJob?.cancel()
        workerJob?.cancel()
        val now = System.currentTimeMillis()
        DownloadRepository.tasks.value.values
            .filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RUNNING }
            .forEach { task ->
                DownloadRepository.put(
                    task.copy(
                        status = DownloadStatus.FAILED,
                        bytesPerSecond = 0L,
                        error = "Android stopped the download service. Tap Retry to resume.",
                        updatedAt = now,
                    ),
                )
            }
        synchronized(lock) {
            pending.clear()
            activeId = null
        }
        currentTaskId = null
        queuedTaskIds.clear()
        inForeground = false
        scope.cancel()
        super.onDestroy()
    }

    private fun isWorking(): Boolean = synchronized(lock) { activeId != null || pending.isNotEmpty() }

    private fun enqueue(request: DownloadRequest) {
        synchronized(lock) { pending.addLast(request) }
        queuedTaskIds.add(request.id)
        DownloadRepository.put(
            taskOf(request, DownloadStatus.QUEUED, partLength(request.destPath), request.totalBytes, null),
        )
        if (!inForeground) {
            startForegroundNow(
                title = "Queued download",
                text = request.displayName,
                downloaded = 0L,
                total = request.totalBytes,
                indeterminate = true,
            )
            inForeground = true
        }
        if (workerJob?.isActive != true) {
            workerJob = scope.launch { processQueue() }
        }
    }

    private suspend fun processQueue() {
        try {
            while (true) {
                val next = synchronized(lock) { pending.pollFirst() } ?: break
                queuedTaskIds.remove(next.id)
                activeId = next.id
                currentTaskId = next.id
                cancelRequested = false
                val job = scope.launch { runDownload(next) }
                activeJob = job
                job.join()
                activeJob = null
                activeCall = null
                activeId = null
                currentTaskId = null
                cancelRequested = false
            }
        } finally {
            activeId = null
            currentTaskId = null
            if (inForeground) {
                inForeground = false
                withContext(NonCancellable) {
                    runCatching {
                        ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_DETACH)
                    }
                }
            }
            withContext(NonCancellable) { stopSelf() }
        }
    }

    private fun cancelDownload(id: String) {
        val removedQueued = synchronized(lock) { pending.removeAll { it.id == id } }
        if (removedQueued) {
            queuedTaskIds.remove(id)
            val task = DownloadRepository.get(id)
            if (task != null) {
                DownloadRepository.put(
                    task.copy(
                        status = DownloadStatus.CANCELLED,
                        bytesPerSecond = 0L,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
            }
            if (!isWorking()) stopSelf()
            return
        }
        if (activeId == id) {
            cancelRequested = true
            activeCall?.cancel()
            activeJob?.cancel()
            return
        }
        val existing = DownloadRepository.get(id)
        if (existing != null && existing.status != DownloadStatus.COMPLETED) {
            DownloadRepository.put(
                existing.copy(
                    status = DownloadStatus.CANCELLED,
                    bytesPerSecond = 0L,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            if (!isWorking()) stopSelf()
        }
    }

    private suspend fun runDownload(request: DownloadRequest) {
        val store = ModelStore(this)
        val dest = File(request.destPath)
        val parent = dest.parentFile ?: filesDir
        parent.mkdirs()
        val part = File(dest.absolutePath + ".part")
        var finalized = false
        var finalNotificationShown = false
        var lastUpdate = 0L
        var lastNotify = 0L

        try {
            var existing = if (part.isFile) part.length() else 0L
            if (request.totalBytes > 0L && existing > request.totalBytes) {
                part.delete()
                existing = 0L
            }
            val builder = Request.Builder()
                .url(request.url)
                .header("User-Agent", HuggingFaceClient.USER_AGENT)
                .header("Accept", "*/*")
            if (existing > 0L) builder.header("Range", "bytes=$existing-")
            val call = httpClient.newCall(builder.build())
            activeCall = call

            call.execute().use { response ->
                val code = response.code
                var startOffset = 0L
                var total = request.totalBytes
                var alreadyComplete = false
                when (code) {
                    206 -> {
                        startOffset = existing
                        val totalFromRange = parseTotalFromContentRange(response.header("Content-Range"))
                        if (totalFromRange > 0L) {
                            total = totalFromRange
                        } else {
                            val len = response.body?.contentLength() ?: -1L
                            if (len > 0L) total = startOffset + len
                        }
                    }
                    200 -> {
                        startOffset = 0L
                        val len = response.body?.contentLength() ?: -1L
                        if (len > 0L) total = len
                    }
                    416 -> {
                        // A 416 often means the .part file is already complete. Content-Range is
                        // "bytes */total" in that case, so trust it when a local total is missing.
                        val totalFromRange = parseTotalFromContentRange(response.header("Content-Range"))
                        val expectedTotal = when {
                            totalFromRange > 0L -> totalFromRange
                            request.totalBytes > 0L -> request.totalBytes
                            else -> -1L
                        }
                        if (expectedTotal > 0L && existing == expectedTotal && part.isFile) {
                            startOffset = existing
                            total = expectedTotal
                            alreadyComplete = true
                        } else {
                            throw IOException("The server rejected the resume request. Tap Retry to start again.")
                        }
                    }
                    else -> if (!response.isSuccessful) throw IOException(httpMessage(code))
                }

                var downloaded = startOffset
                if (!alreadyComplete) {
                    val body = response.body ?: throw IOException("The server returned no data.")
                    if (total > 0L) {
                        val remaining = (total - startOffset).coerceAtLeast(0L)
                        val free = parent.usableSpace
                        if (free in 0L until remaining + MIN_FREE_RESERVE) {
                            throw IOException(
                                "Not enough free storage. Need ${Formatters.bytes(remaining + MIN_FREE_RESERVE - free)} more.",
                            )
                        }
                    }
                    var lastBytes = startOffset
                    var lastTime = System.currentTimeMillis()
                    updateTask(request, DownloadStatus.RUNNING, downloaded, total, 0L, null)
                    notifyProgress(request.displayName, downloaded, total, 0L)
                    lastNotify = lastTime
                    FileOutputStream(part, startOffset > 0L).use { out ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(256 * 1024)
                            while (true) {
                                if (!currentCoroutineContext().isActive) throw CancellationException("Download cancelled.")
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                downloaded += n
                                if (downloaded > total && total > 0L) total = downloaded
                                val now = System.currentTimeMillis()
                                if (now - lastUpdate >= 500L || (total > 0L && downloaded >= total)) {
                                    val dt = (now - lastTime).coerceAtLeast(1L)
                                    val speed = ((downloaded - lastBytes) * 1000L / dt).coerceAtLeast(0L)
                                    lastUpdate = now
                                    lastBytes = downloaded
                                    lastTime = now
                                    updateTask(request, DownloadStatus.RUNNING, downloaded, total, speed, null)
                                    if (now - lastNotify >= 1000L || (total > 0L && downloaded >= total)) {
                                        notifyProgress(request.displayName, downloaded, total, speed)
                                        lastNotify = now
                                    }
                                }
                            }
                        }
                        out.flush()
                    }
                    if (total > 0L && downloaded < total) {
                        throw IOException(
                            "Download stopped early at ${Formatters.bytes(downloaded)} of ${Formatters.bytes(total)}. Tap Retry to resume.",
                        )
                    }
                    if (total <= 0L) total = downloaded
                }

                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) throw IOException("Could not move the finished download into place.")
                finalized = true
                val record = store.importFile(dest, request.repoId, request.url, request.displayName)
                val finalSize = dest.length()
                updateTask(request, DownloadStatus.COMPLETED, finalSize, finalSize, 0L, null, record.id)
                notifyFinal("Download complete", request.displayName)
                finalNotificationShown = true
            }
        } catch (c: CancellationException) {
            val partLen = if (part.isFile) part.length() else 0L
            updateTask(request, DownloadStatus.CANCELLED, partLen, request.totalBytes, 0L, null)
            notifyFinal("Download cancelled", "${request.displayName} · partial file kept for resume")
            finalNotificationShown = true
        } catch (t: Throwable) {
            if (cancelRequested) {
                // Calling Call.cancel() can surface as IOException("Canceled") before the next
                // coroutine cancellation check. Treat that as a user cancel, not a failure.
                val partLen = if (part.isFile) part.length() else 0L
                updateTask(request, DownloadStatus.CANCELLED, partLen, request.totalBytes, 0L, null)
                notifyFinal("Download cancelled", "${request.displayName} · partial file kept for resume")
                finalNotificationShown = true
            } else {
                if (finalized) {
                    runCatching { dest.delete() }
                }
                val message = friendlyMessage(t)
                val partLen = if (part.isFile) part.length() else 0L
                updateTask(request, DownloadStatus.FAILED, partLen, request.totalBytes, 0L, message)
                notifyFinal("Download failed", request.displayName)
                finalNotificationShown = true
            }
        } finally {
            activeCall = null
        }
    }

    private fun updateTask(
        request: DownloadRequest,
        status: DownloadStatus,
        downloaded: Long,
        total: Long,
        speed: Long,
        error: String?,
        modelId: String? = null,
    ) {
        DownloadRepository.put(
            DownloadTask(
                id = request.id,
                url = request.url,
                destPath = request.destPath,
                fileName = request.fileName,
                displayName = request.displayName,
                repoId = request.repoId,
                totalBytes = total.coerceAtLeast(0L),
                downloadedBytes = downloaded.coerceAtLeast(0L),
                status = status,
                error = error,
                bytesPerSecond = speed,
                modelId = modelId,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    private fun taskOf(
        request: DownloadRequest,
        status: DownloadStatus,
        downloaded: Long,
        total: Long,
        error: String?,
    ): DownloadTask = DownloadTask(
        id = request.id,
        url = request.url,
        destPath = request.destPath,
        fileName = request.fileName,
        displayName = request.displayName,
        repoId = request.repoId,
        totalBytes = total.coerceAtLeast(0L),
        downloadedBytes = downloaded.coerceAtLeast(0L),
        status = status,
        error = error,
        updatedAt = System.currentTimeMillis(),
    )

    private fun partLength(destPath: String): Long {
        val part = File(destPath + ".part")
        return if (part.isFile) part.length() else 0L
    }

    private fun friendlyMessage(t: Throwable): String = when (t) {
        is IOException -> t.message?.takeIf { it.isNotBlank() } ?: "Network error. Check your connection and retry."
        is SecurityException -> "Android denied storage or network access for this download."
        is OutOfMemoryError -> "The device ran out of memory while checking the model. The file was removed."
        else -> "Download failed: ${t.javaClass.simpleName}: ${t.message ?: "unknown error"}"
    }

    private fun httpMessage(code: Int): String = when (code) {
        401, 403 -> "The server refused the download (HTTP $code). The file may be gated or need a login. TierRun does not send tokens."
        404 -> "File not found on the server (HTTP 404)."
        429 -> "Server rate limit reached (HTTP 429). Wait and retry."
        else -> "Server returned HTTP $code."
    }

    private fun parseRequest(intent: Intent): DownloadRequest? {
        val id = intent.getStringExtra(EXTRA_ID) ?: return null
        val url = intent.getStringExtra(EXTRA_URL) ?: return null
        val destPath = intent.getStringExtra(EXTRA_DEST) ?: return null
        val fileName = intent.getStringExtra(EXTRA_FILE_NAME) ?: File(destPath).name
        val displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME) ?: fileName
        val repoId = intent.getStringExtra(EXTRA_REPO_ID)
        val total = intent.getLongExtra(EXTRA_TOTAL, -1L)
        return DownloadRequest(id, url, destPath, fileName, displayName, repoId, total)
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Model downloads", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progress for model downloads"
                    setShowBadge(false)
                },
            )
        }
    }

    private fun baseBuilder(title: String, text: String): NotificationCompat.Builder {
        val open = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pending)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
    }

    private fun startForegroundNow(title: String, text: String, downloaded: Long, total: Long, indeterminate: Boolean) {
        val notification = baseBuilder(title, text)
            .setOngoing(true)
            .setProgress(100, percent(downloaded, total), indeterminate)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun notifyProgress(displayName: String, downloaded: Long, total: Long, speed: Long) {
        val text = if (total > 0L) {
            "${Formatters.bytes(downloaded)} / ${Formatters.bytes(total)}" +
                if (speed > 0L) " · ${Formatters.speedShort(speed)}" else ""
        } else {
            "${Formatters.bytes(downloaded)} downloaded" + if (speed > 0L) " · ${Formatters.speedShort(speed)}" else ""
        }
        val notification = baseBuilder("Downloading model", "$displayName · $text")
            .setOngoing(true)
            .setProgress(100, percent(downloaded, total), total <= 0L)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
        runCatching { getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification) }
    }

    private fun notifyFinal(title: String, text: String) {
        val notification = baseBuilder(title, text)
            .setOngoing(false)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        runCatching { getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification) }
    }

    private fun percent(downloaded: Long, total: Long): Int {
        if (total <= 0L) return 0
        return ((downloaded.toDouble() / total.toDouble()) * 100.0).coerceIn(0.0, 100.0).toInt()
    }

    private fun parseTotalFromContentRange(header: String?): Long {
        if (header == null) return -1L
        val totalPart = header.substringAfterLast('/', "").trim()
        return totalPart.toLongOrNull() ?: -1L
    }

    private data class DownloadRequest(
        val id: String,
        val url: String,
        val destPath: String,
        val fileName: String,
        val displayName: String,
        val repoId: String?,
        val totalBytes: Long,
    )

    companion object {
        const val ACTION_START = "com.tierrun.app.action.START_DOWNLOAD"
        const val ACTION_CANCEL = "com.tierrun.app.action.CANCEL_DOWNLOAD"
        const val EXTRA_ID = "id"
        const val EXTRA_URL = "url"
        const val EXTRA_DEST = "dest"
        const val EXTRA_FILE_NAME = "file_name"
        const val EXTRA_DISPLAY_NAME = "display_name"
        const val EXTRA_REPO_ID = "repo_id"
        const val EXTRA_TOTAL = "total"

        private const val CHANNEL_ID = "tierrun_downloads"
        private const val NOTIFICATION_ID = 4101
        private const val MIN_FREE_RESERVE = 64L * 1024L * 1024L

        /** The task the service is downloading right now. Null when the service is not busy. */
        @Volatile
        private var currentTaskId: String? = null
        private val queuedTaskIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** True when the running service owns this task (current or waiting in its queue). */
        fun ownsTask(id: String): Boolean = id == currentTaskId || queuedTaskIds.contains(id)

        fun start(
            context: Context,
            id: String,
            url: String,
            destPath: String,
            fileName: String,
            displayName: String,
            repoId: String?,
            totalBytes: Long,
        ) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ID, id)
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_DEST, destPath)
                putExtra(EXTRA_FILE_NAME, fileName)
                putExtra(EXTRA_DISPLAY_NAME, displayName)
                putExtra(EXTRA_REPO_ID, repoId)
                putExtra(EXTRA_TOTAL, totalBytes)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context, id: String) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_ID, id)
            }
            runCatching { context.startService(intent) }
        }
    }
}
