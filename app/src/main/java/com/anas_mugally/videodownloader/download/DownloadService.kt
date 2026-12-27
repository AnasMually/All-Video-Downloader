package com.anas_mugally.videodownloader.download

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.annotation.RequiresApi
import com.anas_mugally.videodownloader.VideoDownloaderApp
import com.anas_mugally.videodownloader.data.ApiException
import com.anas_mugally.videodownloader.data.AppRepository
import com.anas_mugally.videodownloader.data.AppTelemetry
import com.anas_mugally.videodownloader.data.MediaStream
import com.anas_mugally.videodownloader.data.PlatformCookieManager
import com.anas_mugally.videodownloader.data.ResolvedDownload
import com.anas_mugally.videodownloader.data.VideoFlowApi
import com.anas_mugally.videodownloader.domain.AppSettings
import com.anas_mugally.videodownloader.domain.AudioOutputFormat
import com.anas_mugally.videodownloader.domain.DownloadFormatTools
import com.anas_mugally.videodownloader.domain.DownloadKind
import com.anas_mugally.videodownloader.domain.DownloadStatus
import com.anas_mugally.videodownloader.domain.DownloadTask
import com.anas_mugally.videodownloader.domain.QuickQualityMatcher
import com.anas_mugally.videodownloader.vault.PrivateVaultManager
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal data class ExpectedTransferSizes(
    val serverTotalBytes: Long?,
    val displayTotalBytes: Long?,
)

internal fun resolveExpectedBytes(
    responseCode: Int,
    contentLength: Long?,
    existingBytes: Long,
    apiDeclaredSize: Long?,
): ExpectedTransferSizes {
    val validContentLength = contentLength?.takeIf { it > 0L }
    val serverTotal = when {
        responseCode == HttpURLConnection.HTTP_PARTIAL && validContentLength != null -> existingBytes + validContentLength
        responseCode == HttpURLConnection.HTTP_OK && validContentLength != null -> validContentLength
        else -> null
    }
    return ExpectedTransferSizes(
        serverTotalBytes = serverTotal,
        displayTotalBytes = serverTotal ?: apiDeclaredSize?.takeIf { it > 0L },
    )
}

class DownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requestedStops = ConcurrentHashMap<String, DownloadStatus>()
    private val activeTaskJobs = ConcurrentHashMap<String, Job>()
    private val taskConnections = ConcurrentHashMap<String, MutableSet<HttpURLConnection>>()
    private val taskProcessors = ConcurrentHashMap<String, OnDeviceMediaProcessor>()
    private val aggregateProgressStates = ConcurrentHashMap<String, AggregateProgressState>()
    private val speedLimiter = DownloadSpeedLimiter()
    private val queueSignal = Channel<Unit>(Channel.CONFLATED)
    private val wakeLockGuard = Any()
    private val foregroundGuard = Any()

    private lateinit var repository: AppRepository
    private lateinit var api: VideoFlowApi
    private lateinit var vaultManager: PrivateVaultManager
    private lateinit var notificationManager: NotificationManager
    private lateinit var connectivityManager: ConnectivityManager
    private lateinit var downloadWakeLock: PowerManager.WakeLock

    private var queueJob: Job? = null
    @Volatile private var foregroundStarted = false
    private var recoveredInterruptedTasks = false

    override fun onCreate() {
        super.onCreate()
        val app = application as VideoDownloaderApp
        repository = app.repository
        api = app.api
        vaultManager = app.vaultManager
        notificationManager = getSystemService(NotificationManager::class.java)
        connectivityManager = getSystemService(ConnectivityManager::class.java)
        downloadWakeLock = getSystemService(PowerManager::class.java).newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "$packageName:active-download",
        ).apply { setReferenceCounted(false) }
        DownloadNotifications.createChannels(this)
        serviceScope.launch {
            repository.settings.collect { currentSettings ->
                speedLimiter.setLimitKbps(currentSettings.maxSpeedKbps)
                queueSignal.trySend(Unit)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promoteToForeground()
        val taskId = intent?.getStringExtra(EXTRA_TASK_ID)
        when (intent?.action) {
            ACTION_PAUSE -> taskId?.let(::pauseTask)
            ACTION_CANCEL -> taskId?.let(::cancelTask)
            ACTION_RESUME, ACTION_RETRY -> taskId?.let(::resumeTask)
            ACTION_ENQUEUE, null -> ensureQueueProcessing()
            else -> ensureQueueProcessing()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        disconnectAllConnections()
        taskProcessors.values.forEach { runCatching { it.cancelActive() } }
        taskProcessors.clear()
        synchronized(wakeLockGuard) {
            if (downloadWakeLock.isHeld) downloadWakeLock.release()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    override fun onTimeout(startId: Int, fgsType: Int) {
        val activeIds = activeTaskJobs.keys.toList()
        activeIds.forEach { activeId ->
            requestedStops[activeId] = DownloadStatus.FAILED
            disconnectTaskConnections(activeId)
            taskProcessors[activeId]?.cancelActive()
            serviceScope.launch {
                repository.updateTask(activeId) { task ->
                    task.copy(
                        status = DownloadStatus.FAILED,
                        error = getString(com.anas_mugally.videodownloader.R.string.download_failed_user),
                    )
                }
            }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        foregroundStarted = false
        stopSelf(startId)
    }

    private fun pauseTask(taskId: String) {
        requestedStops[taskId] = DownloadStatus.PAUSED
        if (activeTaskJobs.containsKey(taskId)) {
            disconnectTaskConnections(taskId)
            taskProcessors[taskId]?.cancelActive()
        }
        serviceScope.launch {
            repository.updateTask(taskId) { task -> task.copy(status = DownloadStatus.PAUSED, error = null) }
            queueSignal.trySend(Unit)
            refreshActiveNotification()
            stopIfQueueIsIdle()
        }
    }

    private fun cancelTask(taskId: String) {
        requestedStops[taskId] = DownloadStatus.CANCELLED
        val wasActive = activeTaskJobs.containsKey(taskId)
        if (wasActive) {
            disconnectTaskConnections(taskId)
            taskProcessors[taskId]?.cancelActive()
        }
        serviceScope.launch {
            repository.updateTask(taskId) { task -> task.copy(status = DownloadStatus.CANCELLED, error = null) }
            if (!wasActive) DownloadController.cleanTaskFiles(this@DownloadService, taskId)
            queueSignal.trySend(Unit)
            refreshActiveNotification()
            stopIfQueueIsIdle()
        }
    }

    private fun resumeTask(taskId: String) {
        requestedStops.remove(taskId)
        serviceScope.launch {
            repository.updateTask(taskId) { task -> task.copy(status = DownloadStatus.QUEUED, error = null) }
            ensureQueueProcessing()
        }
    }

    @Synchronized
    private fun ensureQueueProcessing() {
        queueSignal.trySend(Unit)
        if (queueJob?.isActive == true) return
        val newJob = serviceScope.launch {
            if (!recoveredInterruptedTasks) {
                repository.recoverInterruptedTasks()
                recoveredInterruptedTasks = true
            }
            processQueue()
        }
        queueJob = newJob
        newJob.invokeOnCompletion {
            if (serviceScope.isActive) {
                serviceScope.launch {
                    val hasRunnableTask = repository.tasks.first().any { task ->
                        task.status == DownloadStatus.QUEUED ||
                            task.status == DownloadStatus.WAITING_FOR_WIFI ||
                            task.status == DownloadStatus.DOWNLOADING
                    }
                    if (hasRunnableTask) ensureQueueProcessing()
                }
            }
        }
    }

    private suspend fun processQueue() {
        try {
            while (serviceScope.isActive) {
                val settings = repository.settings.first()
                speedLimiter.setLimitKbps(settings.maxSpeedKbps)
                val maxConcurrent = settings.maxConcurrentDownloads.coerceIn(
                    AppSettings.MIN_CONCURRENT_DOWNLOADS,
                    AppSettings.MAX_CONCURRENT_DOWNLOADS,
                )
                val allTasks = repository.tasks.first()
                val candidates = allTasks
                    .filter {
                        (it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.WAITING_FOR_WIFI) &&
                            !activeTaskJobs.containsKey(it.id)
                    }
                    .sortedBy(DownloadTask::createdAt)

                if (candidates.isEmpty() && activeTaskJobs.isEmpty()) {
                    break
                }

                if (candidates.isNotEmpty()) {
                    if (!hasSuitableNetwork(settings.wifiOnly)) {
                        candidates.forEach { candidate ->
                            if (candidate.status != DownloadStatus.WAITING_FOR_WIFI) {
                                repository.updateTask(candidate.id) { current ->
                                    if (current.status == DownloadStatus.QUEUED) {
                                        current.copy(status = DownloadStatus.WAITING_FOR_WIFI)
                                    } else {
                                        current
                                    }
                                }
                            }
                        }
                        refreshActiveNotification()
                        withTimeoutOrNull(NETWORK_POLL_INTERVAL_MS) { queueSignal.receive() }
                        continue
                    }

                    val availableSlots = (maxConcurrent - activeTaskJobs.size).coerceAtLeast(0)
                    if (availableSlots > 0) {
                        candidates.take(availableSlots).forEach { candidate ->
                            if (candidate.status == DownloadStatus.WAITING_FOR_WIFI) {
                                repository.updateTask(candidate.id) { current ->
                                    if (current.status == DownloadStatus.WAITING_FOR_WIFI) {
                                        current.copy(status = DownloadStatus.QUEUED)
                                    } else {
                                        current
                                    }
                                }
                            }
                            val latest = repository.task(candidate.id)
                            if (latest != null && latest.status == DownloadStatus.QUEUED && !activeTaskJobs.containsKey(latest.id)) {
                                launchWorker(latest)
                            }
                        }
                    }
                }

                withTimeoutOrNull(1_500L) { queueSignal.receive() }
            }
        } finally {
            stopIfQueueIsIdle()
        }
    }

    private fun launchWorker(taskSnapshot: DownloadTask) {
        val taskId = taskSnapshot.id
        val job = serviceScope.launch(start = CoroutineStart.LAZY) {
            try {
                val currentSettings = repository.settings.first()
                runDownload(taskSnapshot, currentSettings)
            } finally {
                activeTaskJobs.remove(taskId)
                syncWakeLock()
                refreshActiveNotification()
                queueSignal.trySend(Unit)
            }
        }
        if (activeTaskJobs.putIfAbsent(taskId, job) == null) {
            syncWakeLock()
            job.start()
        } else {
            job.cancel()
        }
    }

    private fun syncWakeLock() {
        synchronized(wakeLockGuard) {
            if (activeTaskJobs.isNotEmpty()) {
                if (!downloadWakeLock.isHeld) {
                    downloadWakeLock.acquire(DOWNLOAD_WAKE_LOCK_TIMEOUT_MS)
                }
            } else {
                if (downloadWakeLock.isHeld) {
                    downloadWakeLock.release()
                }
            }
        }
    }

    private fun hasSuitableNetwork(wifiOnly: Boolean): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        val online = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        return online && (!wifiOnly || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
    }

    private suspend fun runDownload(taskSnapshot: DownloadTask, settings: AppSettings) {
        val taskId = taskSnapshot.id
        val processor = OnDeviceMediaProcessor(this)
        taskProcessors[taskId] = processor
        requestedStops.remove(taskId)
        repository.updateTask(taskId) { task ->
            task.copy(
                status = DownloadStatus.DOWNLOADING,
                progress = 0,
                downloadedBytes = null,
                totalBytes = null,
                speedBytesPerSecond = null,
                etaSeconds = null,
                error = null,
            )
        }
        refreshActiveNotification()

        val taskDirectory = DownloadController.taskDirectory(this, taskId).apply { mkdirs() }
        try {
            val output = createFinalMediaWithRecovery(taskSnapshot, taskDirectory, processor)
            throwIfStopRequested(taskId)
            val latestTask = repository.task(taskId) ?: taskSnapshot
            if (latestTask.saveToVault) {
                val mimeType = DownloadFormatTools.mimeType(
                    output.extension,
                    latestTask.kind == DownloadKind.AUDIO,
                )
                val vaultItem = vaultManager.importFile(
                    source = output,
                    title = latestTask.title,
                    kind = latestTask.kind,
                    formatLabel = latestTask.formatLabel,
                    mimeType = mimeType,
                    sourceUrl = latestTask.sourceUrl,
                )
                if (requestedStops.containsKey(taskId)) {
                    vaultManager.deleteItem(vaultItem.id)
                    throw MediaProcessingStoppedException()
                }
                repository.updateTask(taskId) { task ->
                    task.copy(
                        status = DownloadStatus.COMPLETED,
                        progress = 100,
                        downloadedBytes = task.totalBytes ?: vaultItem.sizeBytes,
                        totalBytes = task.totalBytes ?: vaultItem.sizeBytes,
                        outputUri = "$VAULT_URI_PREFIX${vaultItem.id}",
                        outputMimeType = vaultItem.mimeType,
                        outputName = vaultItem.title,
                        error = null,
                    )
                }
            } else {
                val saved = MediaStoreWriter.save(
                    context = this,
                    source = output,
                    audioOnly = latestTask.kind == DownloadKind.AUDIO,
                    folderName = settings.outputFolder,
                )
                if (requestedStops.containsKey(taskId)) {
                    contentResolver.delete(saved.uri, null, null)
                    throw MediaProcessingStoppedException()
                }
                repository.updateTask(taskId) { task ->
                    task.copy(
                        status = DownloadStatus.COMPLETED,
                        progress = 100,
                        downloadedBytes = task.totalBytes ?: task.downloadedBytes,
                        outputUri = saved.uri.toString(),
                        outputMimeType = saved.mimeType,
                        outputName = saved.displayName,
                        error = null,
                    )
                }
            }
            DownloadController.cleanTaskFiles(this, taskId)
            repository.task(taskId)?.let { completed ->
                AppTelemetry.logEvent(
                    "download_completed",
                    mapOf(
                        "kind" to completed.kind.name.lowercase(),
                        "format_label" to completed.formatLabel,
                        "audio_format" to completed.audioOutputFormat.name.lowercase(),
                        "trimmed" to completed.hasTrimRange.toString(),
                        "vault" to completed.saveToVault.toString(),
                    ),
                )
                notificationManager.notify(
                    DownloadNotifications.resultNotificationId(taskId),
                    DownloadNotifications.completed(this, completed),
                )
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            val requestedStatus = requestedStops.remove(taskId)
            when (requestedStatus) {
                DownloadStatus.PAUSED -> repository.updateTask(taskId) { it.copy(status = DownloadStatus.PAUSED) }
                DownloadStatus.CANCELLED -> {
                    repository.updateTask(taskId) { it.copy(status = DownloadStatus.CANCELLED) }
                    DownloadController.cleanTaskFiles(this, taskId)
                }
                else -> {
                    val latestSettings = runCatching { repository.settings.first() }.getOrDefault(settings)
                    if (!hasSuitableNetwork(latestSettings.wifiOnly)) {
                        repository.updateTask(taskId) { current ->
                            current.copy(status = DownloadStatus.WAITING_FOR_WIFI, error = null)
                        }
                    } else {
                        val message = readableError(error)
                        val errorCode = (error as? ApiException)?.code ?: error.javaClass.simpleName
                        AppTelemetry.logEvent(
                            "download_failed",
                            mapOf("kind" to taskSnapshot.kind.name.lowercase(), "error_code" to errorCode),
                        )
                        AppTelemetry.recordNonFatal(
                            "download_failed",
                            error,
                            mapOf("kind" to taskSnapshot.kind.name.lowercase(), "error_code" to errorCode),
                        )
                        repository.updateTask(taskId) { current ->
                            current.copy(status = DownloadStatus.FAILED, error = message)
                        }
                        repository.task(taskId)?.let { failed ->
                            notificationManager.notify(
                                DownloadNotifications.resultNotificationId(taskId),
                                DownloadNotifications.failed(this, failed),
                            )
                        }
                    }
                }
            }
        } finally {
            disconnectTaskConnections(taskId)
            taskProcessors.remove(taskId)
            endAggregateProgress(taskId)
        }
    }

    private suspend fun createFinalMediaWithRecovery(
        task: DownloadTask,
        directory: File,
        processor: OnDeviceMediaProcessor,
    ): File {
        val cookiesNetscape = PlatformCookieManager.exportNetscapeCookiesForUrl(task.sourceUrl)
        var activeTask = task
        var firstError: Throwable? = null
        repeat(2) { attempt ->
            try {
                if (QuickQualityMatcher.isAutoFormatId(activeTask.formatId)) {
                    val preset = QuickQualityMatcher.presetFromFormatId(activeTask.formatId)
                    val media = api.extract(
                        rawUrl = activeTask.sourceUrl,
                        cookiesNetscape = cookiesNetscape,
                        forceRefresh = attempt > 0,
                    )
                    val matched = QuickQualityMatcher.match(
                        formats = media.formats,
                        kind = activeTask.kind,
                        targetHeight = preset?.targetHeight,
                    ) ?: throw ApiException("no_matching_format")
                    val selectedTrack = media.audioTracks.firstOrNull {
                        it.id == media.defaultAudioTrackId
                    } ?: media.audioTracks.firstOrNull { it.isOriginal }
                        ?: media.audioTracks.firstOrNull { it.isDefault }
                        ?: media.audioTracks.firstOrNull()
                    val encodeTrack = media.audioTracks.size > 1 &&
                        selectedTrack != null &&
                        (matched.requiresMerge || activeTask.kind == DownloadKind.AUDIO)
                    val resolvedTrackId = if (encodeTrack) selectedTrack?.id else null
                    val resolvedTrackLabel = if (encodeTrack) selectedTrack?.label else null
                    val resolvedFormatId = if (resolvedTrackId != null) {
                        "${matched.formatId}@@$resolvedTrackId"
                    } else {
                        matched.formatId
                    }
                    val resolvedFormatLabel = if (
                        activeTask.kind == DownloadKind.AUDIO &&
                        activeTask.audioOutputFormat == AudioOutputFormat.MP3 &&
                        !matched.label.contains("MP3", ignoreCase = true)
                    ) {
                        "${matched.label} · MP3"
                    } else {
                        matched.label
                    }
                    activeTask = activeTask.copy(
                        mediaId = media.id ?: activeTask.mediaId,
                        title = media.title.ifBlank { activeTask.title },
                        thumbnailUrl = media.thumbnailUrl ?: activeTask.thumbnailUrl,
                        formatId = resolvedFormatId,
                        formatLabel = resolvedFormatLabel,
                        formatHasAudio = matched.hasAudio,
                        audioTrackId = resolvedTrackId,
                        audioTrackLabel = resolvedTrackLabel,
                    )
                    repository.updateTask(activeTask.id) { current ->
                        current.copy(
                            mediaId = activeTask.mediaId,
                            title = activeTask.title,
                            thumbnailUrl = activeTask.thumbnailUrl,
                            formatId = activeTask.formatId,
                            formatLabel = activeTask.formatLabel,
                            formatHasAudio = activeTask.formatHasAudio,
                            audioTrackId = activeTask.audioTrackId,
                            audioTrackLabel = activeTask.audioTrackLabel,
                        )
                    }
                    refreshActiveNotification()
                }
                val resolved = if (attempt == 0) {
                    api.getCachedResolution(activeTask.sourceUrl, activeTask.formatId, cookiesNetscape)
                        ?: api.resolve(
                            sourceUrl = activeTask.sourceUrl,
                            downloadId = activeTask.formatId,
                            cookiesNetscape = cookiesNetscape,
                        )
                } else {
                    api.resolve(
                        sourceUrl = activeTask.sourceUrl,
                        downloadId = activeTask.formatId,
                        cookiesNetscape = cookiesNetscape,
                        forceRefresh = true,
                    )
                }
                return createFinalMedia(activeTask, resolved, directory, processor)
            } catch (error: Throwable) {
                if (error is CancellationException || error is MediaProcessingStoppedException || requestedStops.containsKey(task.id)) {
                    throw error
                }
                if (attempt == 0) {
                    firstError = error
                    if (!QuickQualityMatcher.isAutoFormatId(activeTask.formatId) && shouldAttemptServerFallback(error)) {
                        cleanDirectoryForFallback(directory)
                        val serverResult = runCatching {
                            downloadViaServerFallback(activeTask, directory, processor, cookiesNetscape)
                        }
                        serverResult.onSuccess { return it }
                        serverResult.onFailure { fallbackError ->
                            if (fallbackError is CancellationException ||
                                fallbackError is MediaProcessingStoppedException ||
                                requestedStops.containsKey(task.id)
                            ) {
                                throw fallbackError
                            }
                        }
                    }
                    // Deterministic media validation errors without server fallback shouldn't loop needlessly.
                    if (error is InvalidDownloadedMediaException) throw error
                    delay(500)
                } else {
                    throw firstError ?: error
                }
            }
        }
        throw firstError ?: IllegalStateException("Unable to resolve download")
    }

    private fun shouldAttemptServerFallback(error: Throwable): Boolean {
        if (error is ApiException) {
            return error.code !in NON_RECOVERABLE_API_ERRORS
        }
        return true
    }

    private fun cleanDirectoryForFallback(directory: File) {
        directory.listFiles()?.forEach { entry ->
            if (entry.isDirectory) entry.deleteRecursively() else entry.delete()
        }
    }

    private suspend fun downloadViaServerFallback(
        task: DownloadTask,
        directory: File,
        processor: OnDeviceMediaProcessor,
        cookiesNetscape: String? = null,
    ): File {
        throwIfStopRequested(task.id)
        updateProgress(task.id, 1, speedBytesPerSecond = 0L, etaSeconds = 0L)
        val started = api.startServerDownload(
            sourceUrl = task.sourceUrl,
            downloadId = task.formatId,
            title = task.title,
            cookiesNetscape = cookiesNetscape,
        )
        var latestJob = started
        val deadlineMs = System.currentTimeMillis() + SERVER_FALLBACK_TIMEOUT_MS
        while (System.currentTimeMillis() < deadlineMs) {
            throwIfStopRequested(task.id)
            if (latestJob.status == "ready") break
            if (latestJob.status == "failed") {
                throw ApiException(latestJob.error ?: "server_download_failed")
            }
            val mappedProgress = ((latestJob.progress * 45) / 100).coerceIn(1, 45)
            updateProgress(task.id, mappedProgress, speedBytesPerSecond = 0L, etaSeconds = 0L)
            delay(SERVER_FALLBACK_POLL_MS)
            latestJob = api.pollServerDownload(started.jobId, started.token)
        }

        if (latestJob.status != "ready") {
            if (latestJob.status == "failed") {
                throw ApiException(latestJob.error ?: "server_download_failed")
            }
            error("Server fallback download timed out")
        }

        val downloadUrl = latestJob.downloadUrl ?: error("Server fallback missing download URL")
        val ext = latestJob.extension
            ?.lowercase()
            ?.filter(Char::isLetterOrDigit)
            ?.ifBlank { null }
            ?: if (task.kind == DownloadKind.AUDIO) "m4a" else "mp4"
        val fallbackStream = MediaStream(
            url = downloadUrl,
            headers = api.serverApiHeaders(),
            extension = ext,
            fileSize = latestJob.fileSize,
            protocol = "https",
        )
        val stagedFile = File(directory, "server-fallback.$ext")
        val partialFile = File(directory, "server-fallback.$ext.part")
        val needsPostProcess = (task.kind == DownloadKind.AUDIO && task.audioOutputFormat == AudioOutputFormat.MP3) ||
            task.hasTrimRange
        val downloaded = downloadStreamSingle(
            task = task,
            stream = fallbackStream,
            finalFile = stagedFile,
            partial = partialFile,
            progressStart = 45,
            progressEnd = if (needsPostProcess) 88 else 98,
        )
        throwIfStopRequested(task.id)
        return finalizeSingleSourceMedia(
            task = task,
            source = downloaded,
            sourceExtension = ext,
            directory = directory,
            processor = processor,
            postProgressStart = 88,
        )
    }

    private suspend fun finalizeSingleSourceMedia(
        task: DownloadTask,
        source: File,
        sourceExtension: String,
        directory: File,
        processor: OnDeviceMediaProcessor,
        postProgressStart: Int,
    ): File {
        if (task.kind == DownloadKind.AUDIO && task.audioOutputFormat == AudioOutputFormat.MP3) {
            if (sourceExtension == "mp3" && !task.hasTrimRange && !processor.hasVideoTrack(source)) {
                val output = File(directory, DownloadFormatTools.outputFileName(task, "mp3"))
                moveFile(source, output)
                updateProgress(task.id, 99, speedBytesPerSecond = 0L, etaSeconds = 0L)
                return output
            }
            val output = File(directory, DownloadFormatTools.outputFileName(task, "mp3"))
            runProcessorProgress(task.id, postProgressStart, 99) { report ->
                processor.convertToMp3(
                    source = source,
                    output = output,
                    title = task.title,
                    trimStartMs = task.trimStartMs,
                    trimEndMs = task.trimEndMs,
                    onProgress = report,
                )
            }
            updateProgress(task.id, 99, speedBytesPerSecond = 0L, etaSeconds = 0L)
            return output
        }

        if (task.hasTrimRange) {
            val trimStart = requireNotNull(task.trimStartMs)
            val trimEnd = requireNotNull(task.trimEndMs)
            val targetExt = if (task.kind == DownloadKind.AUDIO) "m4a" else "mp4"
            val output = File(directory, DownloadFormatTools.outputFileName(task, targetExt))
            runProcessorProgress(task.id, postProgressStart, 99) { report ->
                processor.trimMedia(
                    source = source,
                    output = output,
                    startMs = trimStart,
                    endMs = trimEnd,
                    audioOnly = task.kind == DownloadKind.AUDIO,
                    onProgress = report,
                )
            }
            updateProgress(task.id, 99, speedBytesPerSecond = 0L, etaSeconds = 0L)
            return output
        }

        val output = File(directory, DownloadFormatTools.outputFileName(task, sourceExtension))
        moveFile(source, output)
        updateProgress(task.id, 99, speedBytesPerSecond = 0L, etaSeconds = 0L)
        return output
    }

    private suspend fun runProcessorProgress(
        taskId: String,
        progressStart: Int,
        progressEnd: Int,
        block: suspend (onProgress: (Int) -> Unit) -> Unit,
    ) {
        updateProgress(taskId, progressStart, speedBytesPerSecond = 0L, etaSeconds = 0L)
        val done = AtomicBoolean(false)
        try {
            block { pct ->
                if (!done.get() && !requestedStops.containsKey(taskId)) {
                    val mapped = (progressStart + ((progressEnd - progressStart) * pct / 100))
                        .coerceIn(progressStart, progressEnd)
                    serviceScope.launch {
                        if (!done.get() && !requestedStops.containsKey(taskId)) {
                            updateProgress(taskId, mapped, speedBytesPerSecond = 0L, etaSeconds = 0L)
                        }
                    }
                }
            }
        } finally {
            done.set(true)
        }
    }

    private suspend fun createFinalMedia(
        task: DownloadTask,
        resolved: ResolvedDownload,
        directory: File,
        processor: OnDeviceMediaProcessor,
    ): File {
        return when (task.kind) {
            DownloadKind.AUDIO -> {
                val stream = resolved.stream ?: resolved.audio ?: error("API did not return an audio stream")
                val needsEncodeOrTrim = task.audioOutputFormat == AudioOutputFormat.MP3 || task.hasTrimRange
                val downloadEnd = if (needsEncodeOrTrim) 85 else 90
                val source = downloadStreamWithTikTokFallback(
                    task = task,
                    stream = stream,
                    directory = directory,
                    outputStem = SOURCE_AUDIO_STEM,
                    progressStart = 0,
                    progressEnd = downloadEnd,
                    preferAudio = true,
                    processor = processor,
                )
                throwIfStopRequested(task.id)
                val extension = stream.extension.lowercase().ifBlank { "m4a" }
                if (task.audioOutputFormat == AudioOutputFormat.MP3 || task.hasTrimRange) {
                    return finalizeSingleSourceMedia(
                        task = task,
                        source = source,
                        sourceExtension = extension,
                        directory = directory,
                        processor = processor,
                        postProgressStart = downloadEnd,
                    )
                }
                val canDirectMove = (extension == "m4a" || extension == "mp4" || extension == "aac") &&
                    !stream.isHeAac &&
                    !processor.hasVideoTrack(source)
                if (canDirectMove) {
                    val output = File(directory, DownloadFormatTools.outputFileName(task, "m4a"))
                    moveFile(source, output)
                    updateProgress(task.id, 99, speedBytesPerSecond = 0L, etaSeconds = 0L)
                    output
                } else {
                    val output = File(directory, DownloadFormatTools.outputFileName(task, "m4a"))
                    runProcessorProgress(task.id, 90, 99) { report ->
                        processor.convertToM4a(source, output, report)
                    }
                    updateProgress(task.id, 99, speedBytesPerSecond = 0L, etaSeconds = 0L)
                    output
                }
            }

            DownloadKind.VIDEO -> {
                if (resolved.requiresMerge) {
                    val videoStream = resolved.video ?: error("Video source is unavailable")
                    val audioStream = resolved.audio ?: error("Audio source is unavailable")
                    // Use a byte-accurate combined scale when both stream sizes are
                    // known. If either size is unknown, reserve 0-75% for the video
                    // and 75-90% for companion audio so progress never reaches 90%
                    // after only the first stream and then appears to download again.
                    val expectedTotal = if (videoStream.fileSize != null && audioStream.fileSize != null) {
                        videoStream.fileSize + audioStream.fileSize
                    } else {
                        null
                    }
                    val useAggregateBytes = expectedTotal != null && expectedTotal > 0L
                    val downloadCeiling = if (task.hasTrimRange) 80 else 90
                    if (useAggregateBytes) beginAggregateProgress(task.id, expectedTotal, downloadCeiling)

                    val video: File
                    val audio: File
                    try {
                        val videoEnd = if (useAggregateBytes) downloadCeiling else (downloadCeiling - 15)
                        video = downloadStream(task, videoStream, directory, SOURCE_VIDEO_STEM, 0, videoEnd, processor)
                        throwIfStopRequested(task.id)
                        if (useAggregateBytes) updateAggregateOffset(task.id, video.length())
                        val audioStart = if (useAggregateBytes) 0 else videoEnd
                        audio = downloadStream(task, audioStream, directory, COMPANION_AUDIO_STEM, audioStart, downloadCeiling, processor)
                        throwIfStopRequested(task.id)
                    } finally {
                        if (useAggregateBytes) endAggregateProgress(task.id)
                    }

                    val transferredBytes = video.length() + audio.length()
                    updateProgress(
                        task.id,
                        downloadCeiling,
                        transferredBytes,
                        transferredBytes,
                        0L,
                        0L,
                    )
                    throwIfStopRequested(task.id)
                    val muxedFile = if (task.hasTrimRange) {
                        File(directory, "muxed-pre-trim.mp4")
                    } else {
                        File(directory, DownloadFormatTools.outputFileName(task, "mp4"))
                    }
                    val muxEnd = if (task.hasTrimRange) 90 else 99
                    runProcessorProgress(task.id, downloadCeiling, muxEnd) { report ->
                        processor.muxMp4(
                            video = video,
                            audio = audio,
                            output = muxedFile,
                            audioCodecHint = audioStream.audioCodec,
                            onProgress = report,
                            shouldStop = { requestedStops.containsKey(task.id) },
                        )
                    }
                    if (task.hasTrimRange) {
                        throwIfStopRequested(task.id)
                        val trimmed = File(directory, DownloadFormatTools.outputFileName(task, "mp4"))
                        runProcessorProgress(task.id, 90, 99) { report ->
                            processor.trimMedia(
                                source = muxedFile,
                                output = trimmed,
                                startMs = requireNotNull(task.trimStartMs),
                                endMs = requireNotNull(task.trimEndMs),
                                audioOnly = false,
                                onProgress = report,
                            )
                        }
                        muxedFile.delete()
                        updateProgress(task.id, 99, speedBytesPerSecond = 0L, etaSeconds = 0L)
                        trimmed
                    } else {
                        updateProgress(task.id, 99, speedBytesPerSecond = 0L, etaSeconds = 0L)
                        muxedFile
                    }
                } else {
                    val stream = resolved.stream ?: error("API did not return a direct video stream")
                    val downloadEnd = if (task.hasTrimRange) 85 else 98
                    val source = downloadStreamWithTikTokFallback(
                        task = task,
                        stream = stream,
                        directory = directory,
                        outputStem = SOURCE_VIDEO_STEM,
                        progressStart = 0,
                        progressEnd = downloadEnd,
                        preferAudio = false,
                        processor = processor,
                    )
                    throwIfStopRequested(task.id)
                    val extension = stream.extension.lowercase()
                        .ifBlank { resolved.extension.lowercase().ifBlank { "mp4" } }
                    finalizeSingleSourceMedia(
                        task = task,
                        source = source,
                        sourceExtension = extension,
                        directory = directory,
                        processor = processor,
                        postProgressStart = downloadEnd,
                    )
                }
            }
        }
    }

    private suspend fun downloadStreamWithTikTokFallback(
        task: DownloadTask,
        stream: MediaStream,
        directory: File,
        outputStem: String,
        progressStart: Int,
        progressEnd: Int,
        preferAudio: Boolean,
        processor: OnDeviceMediaProcessor,
        allowFallback: Boolean = true,
    ): File {
        return try {
            downloadStream(task, stream, directory, outputStem, progressStart, progressEnd, processor)
        } catch (error: Throwable) {
            if (error is CancellationException ||
                error is MediaProcessingStoppedException ||
                requestedStops.containsKey(task.id)
            ) {
                throw error
            }
            val eligibleFailure = error is HttpStatusException || error is IOException
            if (!allowFallback || !eligibleFailure || !TikTokDirectFallback.isTikTokUrl(task.sourceUrl)) {
                throw error
            }
            directory.listFiles()
                ?.filter { it.name.startsWith("$outputStem.") }
                ?.forEach { stale -> if (stale.isDirectory) stale.deleteRecursively() else stale.delete() }
            val preferredHeight = parsePreferredHeight(task.formatLabel)
            val fallbackStream = TikTokDirectFallback.resolveDirectStream(
                pageUrl = task.sourceUrl,
                preferredHeight = preferredHeight,
                preferAudio = preferAudio,
            ) ?: throw error
            downloadStream(task, fallbackStream, directory, outputStem, progressStart, progressEnd, processor)
        }
    }

    private fun parsePreferredHeight(label: String): Int? {
        val normalized = label.trim()
        if (normalized.contains("4K", ignoreCase = true)) return 2160
        if (normalized.contains("2K", ignoreCase = true)) return 1440
        return Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE)
            .find(normalized)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
    }

    private suspend fun downloadStream(
        task: DownloadTask,
        stream: MediaStream,
        directory: File,
        outputStem: String,
        progressStart: Int,
        progressEnd: Int,
        processor: OnDeviceMediaProcessor,
    ): File {
        if (stream.isAdaptiveManifest) {
            val adaptiveFile = File(directory, "$outputStem.mp4")
            if (adaptiveFile.isFile && adaptiveFile.length() > 0L) return adaptiveFile
            if (adaptiveFile.exists()) adaptiveFile.delete()
            runProcessorProgress(task.id, progressStart, progressEnd) { report ->
                processor.materializeAdaptiveStream(stream, adaptiveFile, report)
            }
            throwIfStopRequested(task.id)
            require(adaptiveFile.isFile && adaptiveFile.length() > 0L) {
                "Adaptive media export produced an empty file"
            }
            updateProgress(
                task.id,
                progressEnd,
                adaptiveFile.length(),
                adaptiveFile.length(),
                0L,
                0L,
            )
            return adaptiveFile
        }

        val extension = stream.extension.lowercase().filter(Char::isLetterOrDigit).ifBlank { "bin" }
        val finalFile = File(directory, "$outputStem.$extension")
        if (finalFile.isFile && stream.fileSize != null && finalFile.length() == stream.fileSize) {
            return finalFile
        }
        if (finalFile.exists()) finalFile.delete()

        val rangeSupport = probeRangeSupport(task.id, stream)
        if (rangeSupport != null && rangeSupport.totalBytes >= MIN_PARALLEL_DOWNLOAD_BYTES) {
            val segments = parallelSegmentCount(rangeSupport.totalBytes)
            if (segments > 1) {
                val directStream = stream.copy(url = rangeSupport.resolvedUrl)
                return try {
                    downloadStreamParallel(
                        task = task,
                        stream = directStream,
                        directory = directory,
                        outputStem = outputStem,
                        extension = extension,
                        finalFile = finalFile,
                        total = rangeSupport.totalBytes,
                        segmentCount = segments,
                        progressStart = progressStart,
                        progressEnd = progressEnd,
                    )
                } catch (error: Throwable) {
                    if (error is CancellationException ||
                        error is MediaProcessingStoppedException ||
                        requestedStops.containsKey(task.id)
                    ) {
                        throw error
                    }
                    if (error !is RangeDownloadUnsupportedException &&
                        error !is HttpStatusException &&
                        error !is IOException
                    ) {
                        throw error
                    }
                    deleteSegmentParts(directory, outputStem, extension)
                    downloadStreamSingle(
                        task = task,
                        stream = directStream,
                        finalFile = finalFile,
                        partial = File(directory, "$outputStem.$extension.part"),
                        progressStart = progressStart,
                        progressEnd = progressEnd,
                    )
                }
            }
        }

        return downloadStreamSingle(
            task = task,
            stream = stream,
            finalFile = finalFile,
            partial = File(directory, "$outputStem.$extension.part"),
            progressStart = progressStart,
            progressEnd = progressEnd,
        )
    }

    private suspend fun downloadStreamSingle(
        task: DownloadTask,
        stream: MediaStream,
        finalFile: File,
        partial: File,
        progressStart: Int,
        progressEnd: Int,
    ): File {
        var existing = partial.length().coerceAtLeast(0L)
        var connection = openStreamConnection(
            taskId = task.id,
            stream = stream,
            rangeStart = existing.takeIf { it > 0L },
        )

        var code: Int
        try {
            code = connection.responseCode
            if (existing > 0L && code == HttpURLConnection.HTTP_OK) {
                unregisterConnection(task.id, connection)
                connection.disconnect()
                partial.delete()
                existing = 0L
                connection = openStreamConnection(taskId = task.id, stream = stream)
                code = connection.responseCode
            }

            if (code !in listOf(HttpURLConnection.HTTP_OK, HttpURLConnection.HTTP_PARTIAL)) {
                throw HttpStatusException(code, "HTTP $code while downloading media")
            }

            val contentType = connection.contentType?.lowercase().orEmpty()
            if (contentType.startsWith("text/html") || contentType.startsWith("application/xhtml")) {
                throw HttpStatusException(HttpURLConnection.HTTP_FORBIDDEN, "Unexpected HTML response instead of media")
            }

            val contentLength = connection.contentLengthLong.takeIf { it > 0L }
            val expectedSizes = resolveExpectedBytes(
                responseCode = code,
                contentLength = contentLength,
                existingBytes = existing,
                apiDeclaredSize = stream.fileSize,
            )
            val serverTotal = expectedSizes.serverTotalBytes
            val total = expectedSizes.displayTotalBytes
            val append = code == HttpURLConnection.HTTP_PARTIAL && existing > 0L
            var downloaded = if (append) existing else 0L
            var lastBytes = downloaded
            var lastAt = System.currentTimeMillis()
            var lastUiAt = 0L
            var smoothedSpeed = 0L

            connection.inputStream.buffered(NETWORK_BUFFER_BYTES).use { input ->
                FileOutputStream(partial, append).buffered(NETWORK_BUFFER_BYTES).use { output ->
                    val buffer = ByteArray(NETWORK_BUFFER_BYTES)
                    while (true) {
                        throwIfStopRequested(task.id)
                        val maxChunk = speedLimiter.recommendedChunkSize(NETWORK_BUFFER_BYTES)
                        val count = input.read(buffer, 0, maxChunk)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        speedLimiter.acquire(count) { requestedStops.containsKey(task.id) }
                        throwIfStopRequested(task.id)
                        val now = System.currentTimeMillis()
                        if (now - lastUiAt >= PROGRESS_UPDATE_INTERVAL_MS) {
                            val elapsed = (now - lastAt).coerceAtLeast(1L)
                            val instantSpeed = ((downloaded - lastBytes) * 1000L / elapsed).coerceAtLeast(0L)
                            smoothedSpeed = smoothSpeed(smoothedSpeed, instantSpeed)
                            lastAt = now
                            lastBytes = downloaded
                            lastUiAt = now
                            publishStreamProgress(
                                taskId = task.id,
                                downloaded = downloaded,
                                total = total,
                                speed = smoothedSpeed,
                                progressStart = progressStart,
                                progressEnd = progressEnd,
                            )
                        }
                    }
                    output.flush()
                }
            }

            throwIfStopRequested(task.id)
            if (serverTotal != null && partial.length() < serverTotal) {
                error("Media download ended before all bytes were received")
            }
        } finally {
            unregisterConnection(task.id, connection)
            connection.disconnect()
        }

        if (!partial.renameTo(finalFile)) {
            partial.copyTo(finalFile, overwrite = true)
            partial.delete()
        }
        val finalSize = finalFile.length()
        updateProgress(
            task.id,
            progressEnd,
            finalSize,
            finalSize,
            0L,
            0L,
        )
        return finalFile
    }

    private suspend fun downloadStreamParallel(
        task: DownloadTask,
        stream: MediaStream,
        directory: File,
        outputStem: String,
        extension: String,
        finalFile: File,
        total: Long,
        segmentCount: Int,
        progressStart: Int,
        progressEnd: Int,
    ): File = coroutineScope {
        val segmentSize = (total + segmentCount - 1L) / segmentCount
        val segments = (0 until segmentCount).mapNotNull { index ->
            val start = index * segmentSize
            if (start >= total) {
                null
            } else {
                val end = minOf(total - 1L, start + segmentSize - 1L)
                val file = File(directory, "$outputStem.$extension.segment-$index.part")
                Segment(index = index, start = start, end = end, file = file)
            }
        }

        val existingBytes = segments.sumOf { segment ->
            val expected = segment.length
            val currentLength = segment.file.length()
            when {
                currentLength == expected -> expected
                currentLength > 0L && currentLength < expected -> currentLength
                else -> {
                    if (segment.file.exists()) segment.file.delete()
                    0L
                }
            }
        }
        val downloadedBytes = AtomicLong(existingBytes)
        var monitorSpeed = 0L

        val downloads = segments.map { segment ->
            async(Dispatchers.IO) {
                downloadSegment(task, stream, segment, downloadedBytes)
            }
        }

        val monitor = launch(Dispatchers.IO) {
            var lastBytes = downloadedBytes.get()
            var lastAt = System.currentTimeMillis()
            while (isActive) {
                delay(PROGRESS_UPDATE_INTERVAL_MS)
                val now = System.currentTimeMillis()
                val current = downloadedBytes.get()
                val elapsed = (now - lastAt).coerceAtLeast(1L)
                val instantSpeed = ((current - lastBytes) * 1000L / elapsed).coerceAtLeast(0L)
                monitorSpeed = smoothSpeed(monitorSpeed, instantSpeed)
                lastBytes = current
                lastAt = now
                publishStreamProgress(
                    taskId = task.id,
                    downloaded = current,
                    total = total,
                    speed = monitorSpeed,
                    progressStart = progressStart,
                    progressEnd = progressEnd,
                )
            }
        }

        try {
            downloads.awaitAll()
        } finally {
            monitor.cancel()
        }

        throwIfStopRequested(task.id)
        segments.forEach { segment ->
            if (segment.file.length() != segment.length) {
                error("Parallel media segment ${segment.index} ended before all bytes were received")
            }
        }

        FileOutputStream(finalFile, false).buffered(NETWORK_BUFFER_BYTES).use { output ->
            segments.sortedBy(Segment::index).forEach { segment ->
                segment.file.inputStream().buffered(NETWORK_BUFFER_BYTES).use { input ->
                    input.copyTo(output, NETWORK_BUFFER_BYTES)
                }
            }
            output.flush()
        }
        if (finalFile.length() != total) {
            finalFile.delete()
            error("Parallel media download size mismatch")
        }

        segments.forEach { it.file.delete() }
        File(directory, "$outputStem.$extension.part").delete()
        updateProgress(task.id, progressEnd, total, total, 0L, 0L)
        finalFile
    }

    private fun downloadSegment(
        task: DownloadTask,
        stream: MediaStream,
        segment: Segment,
        downloadedBytes: AtomicLong,
    ) {
        val expectedLength = segment.length
        var existing = segment.file.length()
        if (existing == expectedLength) return
        if (existing < 0L || existing > expectedLength) {
            segment.file.delete()
            existing = 0L
        }

        val requestStart = segment.start + existing
        val connection = openStreamConnection(
            taskId = task.id,
            stream = stream,
            rangeStart = requestStart,
            rangeEnd = segment.end,
        )

        try {
            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_OK) {
                throw RangeDownloadUnsupportedException()
            }
            if (code != HttpURLConnection.HTTP_PARTIAL) {
                throw HttpStatusException(code, "HTTP $code while downloading media segment")
            }
            val contentType = connection.contentType?.lowercase().orEmpty()
            if (contentType.startsWith("text/html") || contentType.startsWith("application/xhtml")) {
                throw HttpStatusException(HttpURLConnection.HTTP_FORBIDDEN, "Unexpected HTML response instead of media")
            }

            var remaining = expectedLength - existing
            connection.inputStream.buffered(NETWORK_BUFFER_BYTES).use { input ->
                FileOutputStream(segment.file, true).buffered(NETWORK_BUFFER_BYTES).use { output ->
                    val buffer = ByteArray(NETWORK_BUFFER_BYTES)
                    while (remaining > 0L) {
                        throwIfStopRequested(task.id)
                        val maxChunk = speedLimiter.recommendedChunkSize(NETWORK_BUFFER_BYTES)
                        val maxRead = minOf(maxChunk.toLong(), remaining).toInt()
                        val count = input.read(buffer, 0, maxRead)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        remaining -= count
                        downloadedBytes.addAndGet(count.toLong())
                        speedLimiter.acquire(count) { requestedStops.containsKey(task.id) }
                        throwIfStopRequested(task.id)
                    }
                    output.flush()
                }
            }
            if (segment.file.length() != expectedLength) {
                error("Media segment ended before all bytes were received")
            }
        } finally {
            unregisterConnection(task.id, connection)
            connection.disconnect()
        }
    }

    private fun probeRangeSupport(taskId: String, stream: MediaStream): RangeSupport? {
        val connection = openStreamConnection(taskId = taskId, stream = stream, rangeStart = 0L, rangeEnd = 0L)
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_PARTIAL) return null
            val contentType = connection.contentType?.lowercase().orEmpty()
            if (contentType.startsWith("text/html") || contentType.startsWith("application/xhtml")) return null
            val contentRange = connection.getHeaderField("Content-Range") ?: return null
            val total = contentRange.substringAfterLast('/').trim().toLongOrNull() ?: return null
            if (total <= 1L) return null
            val resolvedUrl = connection.url?.toString()
                ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?: stream.url

            runCatching {
                connection.inputStream.use { input ->
                    val probe = ByteArray(1)
                    input.read(probe)
                }
            }
            RangeSupport(totalBytes = total, resolvedUrl = resolvedUrl)
        } catch (_: Throwable) {
            null
        } finally {
            unregisterConnection(taskId, connection)
            connection.disconnect()
        }
    }

    private fun openStreamConnection(
        taskId: String,
        stream: MediaStream,
        rangeStart: Long? = null,
        rangeEnd: Long? = null,
    ): HttpURLConnection {
        val cookies = LinkedHashMap<String, String>()
        stream.headers.entries
            .firstOrNull { it.key.equals("Cookie", ignoreCase = true) }
            ?.value
            ?.split(';')
            ?.forEach { part ->
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    val k = trimmed.substring(0, eq).trim()
                    val v = trimmed.substring(eq + 1).trim()
                    if (k.isNotEmpty()) cookies[k] = v
                }
            }
        var currentUrl = stream.url.trim()
        if (cookies.isEmpty()) {
            PlatformCookieManager.getCookieHeaderForUrl(currentUrl)
                ?.split(';')
                ?.forEach { part ->
                    val trimmed = part.trim()
                    val eq = trimmed.indexOf('=')
                    if (eq > 0) {
                        val k = trimmed.substring(0, eq).trim()
                        val v = trimmed.substring(eq + 1).trim()
                        if (k.isNotEmpty()) cookies[k] = v
                    }
                }
        }
        val rangeValue = rangeStart?.let { start ->
            val suffix = rangeEnd?.let { "-$it" } ?: "-"
            "bytes=$start$suffix"
        }

        repeat(MAX_STREAM_REDIRECTS + 1) {
            val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 45_000
                useCaches = false
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("Connection", "Keep-Alive")
                stream.headers.forEach { (name, value) ->
                    if (name.isBlank() || value.isBlank()) return@forEach
                    if (
                        name.equals("Host", true) ||
                        name.equals("Content-Length", true) ||
                        name.equals("Range", true) ||
                        name.equals("Accept-Encoding", true) ||
                        name.equals("Cookie", true)
                    ) {
                        return@forEach
                    }
                    setRequestProperty(name, value)
                }
                if (cookies.isNotEmpty()) {
                    val mergedCookies = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
                    setRequestProperty("Cookie", mergedCookies)
                }
                if (rangeValue != null) {
                    setRequestProperty("Range", rangeValue)
                }
            }

            registerConnection(taskId, connection)
            val redirectTarget = try {
                val code = connection.responseCode
                collectCookies(connection, cookies)
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")?.trim()?.takeIf(String::isNotEmpty)
                        ?: throw HttpStatusException(code, "Redirect missing Location header")
                    val resolved = URL(URL(currentUrl), location)
                    if (resolved.protocol.equals("http", ignoreCase = true) &&
                        URL(currentUrl).protocol.equals("https", ignoreCase = true)
                    ) {
                        URL("https", resolved.host, resolved.port, resolved.file).toString()
                    } else {
                        resolved.toString()
                    }
                } else {
                    null
                }
            } catch (error: Throwable) {
                unregisterConnection(taskId, connection)
                connection.disconnect()
                throw error
            }

            if (redirectTarget == null) {
                return connection
            }
            unregisterConnection(taskId, connection)
            connection.disconnect()
            currentUrl = redirectTarget
        }

        throw IOException("Too many redirects while downloading media")
    }

    private fun collectCookies(connection: HttpURLConnection, jar: MutableMap<String, String>) {
        val headerFields = connection.headerFields ?: return
        for ((name, values) in headerFields) {
            if (!name.equals("Set-Cookie", ignoreCase = true) || values == null) continue
            for (rawCookie in values) {
                val pair = rawCookie.substringBefore(';').trim()
                val eqIndex = pair.indexOf('=')
                if (eqIndex > 0) {
                    val key = pair.substring(0, eqIndex).trim()
                    val value = pair.substring(eqIndex + 1).trim()
                    if (key.isNotEmpty()) jar[key] = value
                }
            }
        }
    }

    private suspend fun publishStreamProgress(
        taskId: String,
        downloaded: Long,
        total: Long?,
        speed: Long,
        progressStart: Int,
        progressEnd: Int,
    ) {
        val localPercent = if (total != null && total > 0L) {
            ((downloaded * 100.0) / total).roundToInt().coerceIn(0, 100)
        } else {
            0
        }
        val percent = progressStart +
            ((progressEnd - progressStart) * localPercent / 100f).roundToInt()
        val eta = if (total != null && speed > 0L) {
            ((total - downloaded).coerceAtLeast(0L) / speed)
        } else {
            null
        }
        updateProgress(taskId, percent, downloaded, total, speed, eta)
    }

    private fun smoothSpeed(previous: Long, current: Long): Long {
        if (previous <= 0L) return current
        if (current <= 0L) return previous
        return ((previous * 7L) + (current * 3L)) / 10L
    }

    private fun parallelSegmentCount(totalBytes: Long): Int {
        // When a modest speed limit (<= 1 MB/s) is configured, a single stream saturates
        // the cap cleanly without parallel segment overhead.
        val limit = speedLimiter.currentLimitBytesPerSecond()
        if (limit in 1L..(1024L * 1024L)) return 1
        val bySize = ((totalBytes + MIN_SEGMENT_BYTES - 1L) / MIN_SEGMENT_BYTES)
            .coerceAtLeast(1L)
            .coerceAtMost(MAX_PARALLEL_SEGMENTS.toLong())
            .toInt()
        return bySize.coerceAtLeast(1)
    }

    private fun deleteSegmentParts(directory: File, outputStem: String, extension: String) {
        directory.listFiles()
            ?.filter { file ->
                file.name.startsWith("$outputStem.$extension.segment-") &&
                    file.name.endsWith(".part")
            }
            ?.forEach(File::delete)
    }

    private fun registerConnection(taskId: String, connection: HttpURLConnection) {
        taskConnections.computeIfAbsent(taskId) { ConcurrentHashMap.newKeySet() }.add(connection)
    }

    private fun unregisterConnection(taskId: String, connection: HttpURLConnection) {
        taskConnections[taskId]?.remove(connection)
    }

    private fun disconnectTaskConnections(taskId: String) {
        val removed = taskConnections.remove(taskId) ?: return
        removed.toList().forEach { connection ->
            runCatching { connection.disconnect() }
        }
        removed.clear()
    }

    private fun disconnectAllConnections() {
        taskConnections.keys.toList().forEach(::disconnectTaskConnections)
    }

    private fun beginAggregateProgress(taskId: String, totalBytes: Long?, ceilingPercent: Int = 90) {
        aggregateProgressStates[taskId] = AggregateProgressState(
            offsetBytes = 0L,
            totalBytes = totalBytes,
            ceilingPercent = ceilingPercent,
        )
    }

    private fun updateAggregateOffset(taskId: String, offsetBytes: Long) {
        aggregateProgressStates[taskId]?.offsetBytes = offsetBytes
    }

    private fun endAggregateProgress(taskId: String) {
        aggregateProgressStates.remove(taskId)
    }

    private suspend fun updateProgress(
        taskId: String,
        percent: Int,
        downloadedBytes: Long? = null,
        totalBytes: Long? = null,
        speedBytesPerSecond: Long? = null,
        etaSeconds: Long? = null,
    ) {
        val aggregate = aggregateProgressStates[taskId]
        val aggregating = aggregate != null && downloadedBytes != null
        val effectiveDownloaded = if (aggregating) {
            aggregate!!.offsetBytes + requireNotNull(downloadedBytes)
        } else {
            downloadedBytes
        }
        val effectiveTotal = if (aggregating) {
            aggregate!!.totalBytes ?: totalBytes?.let { aggregate.offsetBytes + it }
        } else {
            totalBytes
        }
        val effectivePercent = if (
            aggregating && effectiveDownloaded != null && effectiveTotal != null && effectiveTotal > 0L
        ) {
            val ceiling = aggregate!!.ceilingPercent
            ((effectiveDownloaded * ceiling.toDouble()) / effectiveTotal).roundToInt().coerceIn(0, ceiling)
        } else {
            percent
        }
        val effectiveEta = if (
            aggregating && effectiveDownloaded != null && effectiveTotal != null &&
            speedBytesPerSecond != null && speedBytesPerSecond > 0L
        ) {
            ((effectiveTotal - effectiveDownloaded).coerceAtLeast(0L) / speedBytesPerSecond)
        } else {
            etaSeconds
        }

        repository.updateTask(taskId) { task ->
            if (task.status == DownloadStatus.DOWNLOADING) {
                task.copy(
                    progress = maxOf(task.progress, effectivePercent.coerceIn(0, 99)),
                    downloadedBytes = effectiveDownloaded ?: task.downloadedBytes,
                    totalBytes = effectiveTotal ?: task.totalBytes,
                    speedBytesPerSecond = speedBytesPerSecond ?: task.speedBytesPerSecond,
                    etaSeconds = effectiveEta ?: task.etaSeconds,
                )
            } else {
                task
            }
        }
        refreshActiveNotification()
    }

    private fun throwIfStopRequested(taskId: String) {
        if (requestedStops.containsKey(taskId)) throw MediaProcessingStoppedException()
    }

    private fun moveFile(source: File, destination: File) {
        if (source.absolutePath == destination.absolutePath) return
        if (destination.exists()) destination.delete()
        if (!source.renameTo(destination)) {
            source.copyTo(destination, overwrite = true)
            source.delete()
        }
    }

    private fun readableError(error: Throwable): String {
        Log.e("DownloadService", "Download failed", error)
        return getString(com.anas_mugally.videodownloader.R.string.download_failed_user)
    }

    private fun promoteToForeground() {
        synchronized(foregroundGuard) {
            if (foregroundStarted) return
            startForeground(
                DownloadNotifications.FOREGROUND_NOTIFICATION_ID,
                DownloadNotifications.preparing(this),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
            foregroundStarted = true
        }
    }

    private suspend fun refreshActiveNotification() {
        val active = repository.tasks.first().filter {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.WAITING_FOR_WIFI
        }
        synchronized(foregroundGuard) {
            if (active.isEmpty() && activeTaskJobs.isEmpty()) return
            val notification = when {
                active.size > 1 -> DownloadNotifications.activeMultiple(this, active)
                active.size == 1 -> DownloadNotifications.active(this, active.first())
                else -> DownloadNotifications.preparing(this)
            }
            startForeground(
                DownloadNotifications.FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
            foregroundStarted = true
        }
    }

    private suspend fun stopIfQueueIsIdle() {
        val hasRunnableTask = repository.tasks.first().any { task ->
            task.status == DownloadStatus.QUEUED ||
                task.status == DownloadStatus.WAITING_FOR_WIFI ||
                task.status == DownloadStatus.DOWNLOADING
        }
        synchronized(foregroundGuard) {
            if (!hasRunnableTask && activeTaskJobs.isEmpty()) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                foregroundStarted = false
                stopSelf()
            }
        }
    }

    private data class AggregateProgressState(
        @Volatile var offsetBytes: Long = 0L,
        val totalBytes: Long?,
        val ceilingPercent: Int = 90,
    )

    private data class RangeSupport(val totalBytes: Long, val resolvedUrl: String)

    private data class Segment(
        val index: Int,
        val start: Long,
        val end: Long,
        val file: File,
    ) {
        val length: Long
            get() = end - start + 1L
    }

    private class RangeDownloadUnsupportedException : IllegalStateException()
    private class HttpStatusException(val code: Int, message: String) : IllegalStateException(message)

    companion object {
        const val ACTION_ENQUEUE = "com.anas_mugally.videodownloader.action.ENQUEUE"
        const val ACTION_PAUSE = "com.anas_mugally.videodownloader.action.PAUSE"
        const val ACTION_RESUME = "com.anas_mugally.videodownloader.action.RESUME"
        const val ACTION_RETRY = "com.anas_mugally.videodownloader.action.RETRY"
        const val ACTION_CANCEL = "com.anas_mugally.videodownloader.action.CANCEL"
        const val EXTRA_TASK_ID = "task_id"
        const val VAULT_URI_PREFIX = "vault://"

        private const val SOURCE_AUDIO_STEM = "source-audio"
        private const val SOURCE_VIDEO_STEM = "source-video"
        private const val COMPANION_AUDIO_STEM = "companion-audio-source"
        private const val NORMALIZED_AUDIO_STEM = "companion-audio"

        private const val PROGRESS_UPDATE_INTERVAL_MS = 600L
        private const val NETWORK_POLL_INTERVAL_MS = 3_000L
        private const val DOWNLOAD_WAKE_LOCK_TIMEOUT_MS = 6L * 60L * 60L * 1_000L
        private const val MAX_ERROR_LENGTH = 500

        private const val MAX_PARALLEL_SEGMENTS = 4
        private const val MIN_SEGMENT_BYTES = 512L * 1024L
        private const val MIN_PARALLEL_DOWNLOAD_BYTES = 768L * 1024L
        private const val NETWORK_BUFFER_BYTES = 512 * 1024
        private const val MAX_STREAM_REDIRECTS = 8
        private const val SERVER_FALLBACK_POLL_MS = 900L
        private const val SERVER_FALLBACK_TIMEOUT_MS = 10L * 60L * 1_000L
        private val NON_RECOVERABLE_API_ERRORS = setOf(
            "unsupported_platform",
            "private_or_login_required",
            "video_unavailable",
            "video_too_long",
            "invalid_url",
            "file_too_large",
        )
    }
}
