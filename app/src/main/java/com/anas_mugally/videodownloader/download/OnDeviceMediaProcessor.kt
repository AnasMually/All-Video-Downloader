package com.anas_mugally.videodownloader.download

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Clock
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.muxer.Mp4Muxer
import androidx.media3.muxer.Muxer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExoPlayerAssetLoader
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMuxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.anas_mugally.videodownloader.data.MediaFragment
import com.anas_mugally.videodownloader.data.MediaStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Lightweight on-device processing backed by Google Media3 and Android MediaMuxer. */
@OptIn(markerClass = [UnstableApi::class])
class OnDeviceMediaProcessor(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var activeCancellation: (() -> Unit)? = null

    suspend fun convertToM4a(
        source: File,
        output: File,
        onProgress: ((Int) -> Unit)? = null,
    ) {
        require(source.isFile && source.length() > 0L) { "Downloaded audio is empty" }
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()

        exportWithTransformer(
            transformer = Transformer.Builder(appContext)
                .setMuxerFactory(InAppMuxer.Factory.Builder().build())
                .setAudioMimeType(MimeTypes.AUDIO_AAC),
            item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(source)))
                .setRemoveVideo(true)
                .build(),
            output = output,
            emptyOutputMessage = "Media3 produced an empty M4A file",
            onProgress = onProgress,
        )
    }

    /** Trims a local video or audio file to [startMs]..[endMs] on-device via Media3 Transformer. */
    suspend fun trimMedia(
        source: File,
        output: File,
        startMs: Long,
        endMs: Long,
        audioOnly: Boolean,
        onProgress: ((Int) -> Unit)? = null,
    ) {
        require(source.isFile && source.length() > 0L) { "Source media for trimming is empty" }
        require(endMs > startMs && startMs >= 0L) { "Invalid trim range: $startMs..$endMs" }
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()

        val clippedItem = MediaItem.Builder()
            .setUri(Uri.fromFile(source))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs)
                    .setEndPositionMs(endMs)
                    .build(),
            )
            .build()

        val editedBuilder = EditedMediaItem.Builder(clippedItem)
        val transformerBuilder = Transformer.Builder(appContext)
            .setMuxerFactory(InAppMuxer.Factory.Builder().build())
        if (audioOnly) {
            editedBuilder.setRemoveVideo(true)
            transformerBuilder.setAudioMimeType(MimeTypes.AUDIO_AAC)
        }

        exportWithTransformer(
            transformer = transformerBuilder,
            item = editedBuilder.build(),
            output = output,
            emptyOutputMessage = "Media3 trim produced an empty file",
            onProgress = onProgress,
        )
    }

    /** Converts any audio/video file (with optional trim range) into a real MP3 file on-device. */
    suspend fun convertToMp3(
        source: File,
        output: File,
        title: String? = null,
        trimStartMs: Long? = null,
        trimEndMs: Long? = null,
        onProgress: ((Int) -> Unit)? = null,
    ) {
        val cancelled = AtomicBoolean(false)
        activeCancellation = { cancelled.set(true) }
        try {
            OnDeviceMp3Converter.convertToMp3(
                source = source,
                output = output,
                title = title,
                trimStartMs = trimStartMs,
                trimEndMs = trimEndMs,
                shouldStop = { cancelled.get() },
                onProgress = onProgress,
            )
        } finally {
            activeCancellation = null
        }
    }

    /** Downloads and materializes adaptive HLS/DASH media on the phone. */
    suspend fun materializeAdaptiveStream(
        stream: MediaStream,
        output: File,
        onProgress: ((Int) -> Unit)? = null,
    ) {
        require(stream.isAdaptiveManifest) { "The stream is not adaptive media" }
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()

        // yt-dlp can parse Facebook's DASH XML embedded in the page and return a
        // representation/base URL plus an explicit fragment plan. That URL is not
        // necessarily a complete file and the public dash_mpd_debug endpoint may
        // return login HTML. Rebuild the fragmented MP4 locally instead of asking
        // Media3 to treat the representation URL as an MPD or standalone file.
        if (stream.fragments.isNotEmpty()) {
            materializeFragments(stream, output, onProgress)
            return
        }

        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(60_000)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(stream.headers)

        val protocol = stream.protocol.lowercase()
        val cleanUrl = stream.url.substringBefore('?').lowercase()
        val isHls = protocol.contains("m3u8") || cleanUrl.endsWith(".m3u8")
        val isDash = protocol.contains("dash") || cleanUrl.endsWith(".mpd")
        val sourceMime = when {
            isHls -> MimeTypes.APPLICATION_M3U8
            isDash -> MimeTypes.APPLICATION_MPD
            else -> null
        }

        // Do not rely on DefaultMediaSourceFactory discovering optional modules at
        // runtime. Facebook commonly resolves the companion audio as DASH; using
        // DashMediaSource directly guarantees that the MPD and its media segments
        // are actually read instead of treating the manifest as a normal file.
        val mediaSourceFactory: MediaSource.Factory = when {
            isDash -> DashMediaSource.Factory(httpFactory)
            isHls -> HlsMediaSource.Factory(httpFactory)
            else -> DefaultMediaSourceFactory(httpFactory)
        }

        val decoderFactory = DefaultDecoderFactory.Builder(appContext).build()
        val assetLoaderFactory = ExoPlayerAssetLoader.Factory(
            appContext,
            decoderFactory,
            Clock.DEFAULT,
            mediaSourceFactory,
        )

        val mediaItemBuilder = MediaItem.Builder().setUri(stream.url)
        if (sourceMime != null) mediaItemBuilder.setMimeType(sourceMime)

        val editedItemBuilder = EditedMediaItem.Builder(mediaItemBuilder.build())
        if (stream.isVideoOnly) editedItemBuilder.setRemoveAudio(true)
        if (stream.isAudioOnly) editedItemBuilder.setRemoveVideo(true)

        val transformerBuilder = Transformer.Builder(appContext)
            .setMuxerFactory(InAppMuxer.Factory.Builder().build())
            .setAssetLoaderFactory(assetLoaderFactory)
        if (stream.isAudioOnly) transformerBuilder.setAudioMimeType(MimeTypes.AUDIO_AAC)

        exportWithTransformer(
            transformer = transformerBuilder,
            item = editedItemBuilder.build(),
            output = output,
            emptyOutputMessage = "Media3 produced an empty adaptive media file",
            onProgress = onProgress,
        )
    }

    private suspend fun materializeFragments(
        stream: MediaStream,
        output: File,
        onProgress: ((Int) -> Unit)? = null,
    ) = withContext(Dispatchers.IO) {
        require(stream.fragments.isNotEmpty()) { "Fragmented media plan is empty" }
        val partDirectory = File(output.parentFile, output.name + ".fragments").apply { mkdirs() }
        val assembled = File(output.parentFile, output.name + ".assembling")
        if (assembled.exists()) assembled.delete()

        val cancelled = AtomicBoolean(false)
        val activeConnection = AtomicReference<HttpURLConnection?>(null)
        activeCancellation = {
            cancelled.set(true)
            activeConnection.getAndSet(null)?.disconnect()
            assembled.delete()
            output.delete()
        }

        try {
            val localParts = ArrayList<File>(stream.fragments.size)
            val totalFragments = stream.fragments.size
            stream.fragments.forEachIndexed { index, fragment ->
                currentCoroutineContext().ensureActive()
                if (cancelled.get()) throw MediaProcessingStoppedException()

                val target = File(partDirectory, "fragment-${index.toString().padStart(6, '0')}.bin")
                val expected = fragment.fileSize
                if (target.isFile && expected != null && target.length() == expected) {
                    localParts += target
                    onProgress?.invoke((((index + 1) * 100) / totalFragments).coerceIn(0, 100))
                    return@forEachIndexed
                }
                if (target.exists()) target.delete()

                val partial = File(partDirectory, target.name + ".part")
                if (partial.exists()) partial.delete()
                val fragmentUrl = resolveFragmentUrl(stream, fragment)
                val connection = openFragmentConnection(fragmentUrl, stream.headers)
                activeConnection.set(connection)
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("HTTP $code while downloading adaptive media fragment")
                    }
                    connection.inputStream.buffered(FRAGMENT_BUFFER_BYTES).use { input ->
                        FileOutputStream(partial, false).buffered(FRAGMENT_BUFFER_BYTES).use { sink ->
                            val buffer = ByteArray(FRAGMENT_BUFFER_BYTES)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                if (cancelled.get()) throw MediaProcessingStoppedException()
                                val count = input.read(buffer)
                                if (count < 0) break
                                sink.write(buffer, 0, count)
                            }
                            sink.flush()
                        }
                    }
                } catch (error: Throwable) {
                    if (cancelled.get()) throw MediaProcessingStoppedException()
                    throw error
                } finally {
                    activeConnection.compareAndSet(connection, null)
                    connection.disconnect()
                }

                if (expected != null && partial.length() != expected) {
                    partial.delete()
                    throw InvalidDownloadedMediaException(
                        "Adaptive media fragment $index has ${partial.length()} bytes; expected $expected",
                    )
                }
                if (!partial.isFile || partial.length() <= 0L) {
                    partial.delete()
                    throw InvalidDownloadedMediaException("Adaptive media fragment $index is empty")
                }
                if (!partial.renameTo(target)) {
                    partial.copyTo(target, overwrite = true)
                    partial.delete()
                }
                localParts += target
                onProgress?.invoke((((index + 1) * 100) / totalFragments).coerceIn(0, 100))
            }

            FileOutputStream(assembled, false).buffered(FRAGMENT_BUFFER_BYTES).use { sink ->
                localParts.forEach { part ->
                    currentCoroutineContext().ensureActive()
                    if (cancelled.get()) throw MediaProcessingStoppedException()
                    part.inputStream().buffered(FRAGMENT_BUFFER_BYTES).use { source ->
                        source.copyTo(sink, FRAGMENT_BUFFER_BYTES)
                    }
                }
                sink.flush()
            }
            if (!assembled.isFile || assembled.length() <= 0L) {
                throw InvalidDownloadedMediaException("Fragmented media assembly produced an empty file")
            }

            validateFragmentedSamples(stream, assembled)
            if (output.exists()) output.delete()
            if (!assembled.renameTo(output)) {
                assembled.copyTo(output, overwrite = true)
                assembled.delete()
            }
            partDirectory.deleteRecursively()
        } catch (error: Throwable) {
            assembled.delete()
            output.delete()
            throw error
        } finally {
            activeConnection.getAndSet(null)?.disconnect()
            activeCancellation = null
        }
    }

    private fun resolveFragmentUrl(stream: MediaStream, fragment: MediaFragment): String {
        fragment.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { return it }
        val path = fragment.path?.takeIf(String::isNotBlank)
            ?: throw InvalidDownloadedMediaException("Adaptive media fragment has no URL or path")
        val base = stream.fragmentBaseUrl?.takeIf(String::isNotBlank) ?: stream.url
        return runCatching { URL(URL(base), path).toString() }
            .getOrElse { throw InvalidDownloadedMediaException("Invalid adaptive media fragment URL") }
    }

    private fun openFragmentConnection(url: String, headers: Map<String, String>): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 60_000
            useCaches = false
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Connection", "Keep-Alive")
            headers.forEach { (name, value) ->
                if (name.isBlank() || value.isBlank()) return@forEach
                if (
                    name.equals("Host", true) ||
                    name.equals("Content-Length", true) ||
                    name.equals("Range", true) ||
                    name.equals("Accept-Encoding", true)
                ) {
                    return@forEach
                }
                setRequestProperty(name, value)
            }
        }

    private fun validateFragmentedSamples(stream: MediaStream, file: File) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val prefix = when {
                stream.isAudioOnly -> "audio/"
                stream.isVideoOnly -> "video/"
                else -> null
            }
            if (prefix != null) {
                val track = extractor.selectFirstTrack(prefix)
                extractor.selectTrack(track)
                if (extractor.sampleTime < 0L) {
                    throw InvalidDownloadedMediaException(
                        "Fragmented ${prefix.removeSuffix("/")} stream contains no media samples",
                    )
                }
            } else {
                var foundSamples = false
                for (track in 0 until extractor.trackCount) {
                    extractor.selectTrack(track)
                    if (extractor.sampleTime >= 0L) {
                        foundSamples = true
                        break
                    }
                    extractor.unselectTrack(track)
                }
                if (!foundSamples) throw InvalidDownloadedMediaException("Fragmented stream contains no media samples")
            }
        } finally {
            extractor.release()
        }
    }

    private suspend fun exportWithTransformer(
        transformer: Transformer.Builder,
        item: EditedMediaItem,
        output: File,
        emptyOutputMessage: String,
        onProgress: ((Int) -> Unit)? = null,
    ) {
        startTransformerExport(
            transformer = transformer,
            output = output,
            emptyOutputMessage = emptyOutputMessage,
            onProgress = onProgress,
        ) { builtTransformer ->
            builtTransformer.start(item, output.absolutePath)
        }
    }

    private suspend fun exportCompositionWithTransformer(
        transformer: Transformer.Builder,
        composition: Composition,
        output: File,
        emptyOutputMessage: String,
        onProgress: ((Int) -> Unit)? = null,
    ) {
        startTransformerExport(
            transformer = transformer,
            output = output,
            emptyOutputMessage = emptyOutputMessage,
            onProgress = onProgress,
        ) { builtTransformer ->
            builtTransformer.start(composition, output.absolutePath)
        }
    }

    private suspend fun startTransformerExport(
        transformer: Transformer.Builder,
        output: File,
        emptyOutputMessage: String,
        onProgress: ((Int) -> Unit)?,
        startBlock: (Transformer) -> Unit,
    ) {
        withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { continuation ->
                var finished = false
                lateinit var builtTransformer: Transformer
                val progressHolder = ProgressHolder()
                lateinit var progressPoll: Runnable

                fun clearActive() {
                    mainHandler.removeCallbacks(progressPoll)
                    if (activeCancellation != null) activeCancellation = null
                }

                progressPoll = object : Runnable {
                    override fun run() {
                        if (finished) return
                        if (builtTransformer.getProgress(progressHolder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress?.invoke(progressHolder.progress.coerceIn(0, 100))
                        }
                        if (!finished) {
                            mainHandler.postDelayed(this, TRANSFORMER_PROGRESS_POLL_MS)
                        }
                    }
                }

                val listener = object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (finished) return
                        finished = true
                        clearActive()
                        if (output.isFile && output.length() > 0L) {
                            onProgress?.invoke(100)
                            continuation.resume(Unit)
                        } else {
                            continuation.resumeWithException(InvalidDownloadedMediaException(emptyOutputMessage))
                        }
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException,
                    ) {
                        if (finished) return
                        finished = true
                        clearActive()
                        output.delete()
                        continuation.resumeWithException(exportException)
                    }
                }

                builtTransformer = transformer
                    .addListener(listener)
                    .build()

                activeCancellation = cancel@{
                    if (finished) return@cancel
                    finished = true
                    clearActive()
                    builtTransformer.cancel()
                    output.delete()
                    continuation.resumeWithException(MediaProcessingStoppedException())
                }
                continuation.invokeOnCancellation {
                    mainHandler.post {
                        if (!finished) {
                            finished = true
                            clearActive()
                            builtTransformer.cancel()
                            output.delete()
                        }
                    }
                }

                startBlock(builtTransformer)
                if (onProgress != null && !finished) {
                    mainHandler.postDelayed(progressPoll, TRANSFORMER_PROGRESS_POLL_MS)
                }
            }
        }
    }

    fun cancelActive() {
        mainHandler.post { activeCancellation?.invoke() }
    }

    fun hasVideoTrack(file: File): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            (0 until extractor.trackCount).any { index ->
                extractor.getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME)
                    .orEmpty()
                    .startsWith("video/")
            }
        } catch (_: Throwable) {
            false
        } finally {
            extractor.release()
        }
    }

    suspend fun muxMp4(
        video: File,
        audio: File,
        output: File,
        audioCodecHint: String? = null,
        onProgress: ((Int) -> Unit)? = null,
        shouldStop: () -> Boolean = { false },
    ) {
        require(video.isFile && video.length() > 0L) { "Downloaded video is empty" }
        require(audio.isFile && audio.length() > 0L) { "Downloaded audio is empty" }
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()
        if (shouldStop()) throw MediaProcessingStoppedException()

        val (videoMime, audioMime, audioIsHeAac) = withContext(Dispatchers.IO) {
            val (vMime, _) = inspectPrimaryTrack(video, "video/")
            val (aMime, aFormat) = inspectPrimaryTrack(audio, "audio/")
            Triple(vMime, aMime, isHeAacTrack(aFormat, audioCodecHint))
        }

        val transmuxVideo = videoMime in IN_APP_TRANSMUXABLE_VIDEO_MIMES
        val transmuxAudio = (audioMime == MimeTypes.AUDIO_AAC) && !audioIsHeAac

        // Attempt 1: Media3 Composition + InAppMuxer (transmuxes AVC/HEVC/AV1 + AAC-LC;
        // automatically transcodes VP9 -> H.264 and HE-AAC/Opus/Vorbis -> AAC-LC).
        var firstError: Throwable? = null
        try {
            if (shouldStop()) throw MediaProcessingStoppedException()
            exportMuxedComposition(
                video = video,
                audio = audio,
                output = output,
                transmuxVideo = transmuxVideo,
                transmuxAudio = transmuxAudio,
                onProgress = onProgress,
            )
            return
        } catch (error: Throwable) {
            if (error is CancellationException || error is MediaProcessingStoppedException) throw error
            firstError = error
            if (output.exists()) output.delete()
        }

        // Attempt 2: Full transcode retry when transmuxing failed due to container/csd quirks.
        if (transmuxVideo || transmuxAudio) {
            try {
                if (shouldStop()) throw MediaProcessingStoppedException()
                exportMuxedComposition(
                    video = video,
                    audio = audio,
                    output = output,
                    transmuxVideo = false,
                    transmuxAudio = false,
                    onProgress = onProgress,
                )
                return
            } catch (error: Throwable) {
                if (error is CancellationException || error is MediaProcessingStoppedException) throw error
                if (firstError == null) firstError = error
                if (output.exists()) output.delete()
            }
        }

        // Attempt 3 & 4: Pure-Java Media3 Mp4Muxer fallback, then platform MediaMuxer fallback.
        var normalizedAudioTemp: File? = null
        try {
            val effectiveAudio = if (audioIsHeAac || audioMime != MimeTypes.AUDIO_AAC) {
                val candidate = File(output.parentFile, "${output.nameWithoutExtension}.norm-audio.m4a")
                normalizedAudioTemp = candidate
                runCatching {
                    convertToM4a(audio, candidate)
                    candidate
                }.onFailure { error ->
                    if (error is CancellationException || error is MediaProcessingStoppedException) throw error
                    candidate.delete()
                }.getOrDefault(audio)
            } else {
                audio
            }

            try {
                if (shouldStop()) throw MediaProcessingStoppedException()
                muxWithInAppMp4Muxer(video, effectiveAudio, output, shouldStop)
                onProgress?.invoke(100)
                return
            } catch (error: Throwable) {
                if (error is CancellationException || error is MediaProcessingStoppedException) throw error
                if (output.exists()) output.delete()
            }

            muxWithPlatformMediaMuxer(video, effectiveAudio, output, shouldStop)
            onProgress?.invoke(100)
        } catch (fallbackError: Throwable) {
            if (fallbackError is CancellationException || fallbackError is MediaProcessingStoppedException) {
                throw fallbackError
            }
            output.delete()
            throw firstError ?: fallbackError
        } finally {
            normalizedAudioTemp?.delete()
        }
    }

    private suspend fun exportMuxedComposition(
        video: File,
        audio: File,
        output: File,
        transmuxVideo: Boolean,
        transmuxAudio: Boolean,
        onProgress: ((Int) -> Unit)?,
    ) {
        val videoItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(video)))
            .setRemoveAudio(true)
            .build()
        val audioItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(audio)))
            .setRemoveVideo(true)
            .build()
        val composition = Composition.Builder(
            EditedMediaItemSequence.Builder(videoItem).build(),
            EditedMediaItemSequence.Builder(audioItem).build(),
        )
            .setTransmuxVideo(transmuxVideo)
            .setTransmuxAudio(transmuxAudio)
            .build()

        val builder = Transformer.Builder(appContext)
            .setMuxerFactory(InAppMuxer.Factory.Builder().build())
        if (!transmuxVideo) builder.setVideoMimeType(MimeTypes.VIDEO_H264)
        if (!transmuxAudio) builder.setAudioMimeType(MimeTypes.AUDIO_AAC)

        exportCompositionWithTransformer(
            transformer = builder,
            composition = composition,
            output = output,
            emptyOutputMessage = "Media3 produced an empty MP4 file",
            onProgress = onProgress,
        )
    }

    private suspend fun muxWithInAppMp4Muxer(
        video: File,
        audio: File,
        output: File,
        shouldStop: () -> Boolean,
    ) = withContext(Dispatchers.IO) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        try {
            videoExtractor.setDataSource(video.absolutePath)
            audioExtractor.setDataSource(audio.absolutePath)
            val videoTrack = videoExtractor.selectFirstTrack("video/")
            val audioTrack = audioExtractor.selectFirstTrack("audio/")
            val videoFormat = videoExtractor.getTrackFormat(videoTrack)
            val audioFormat = audioExtractor.getTrackFormat(audioTrack)

            videoExtractor.selectTrack(videoTrack)
            audioExtractor.selectTrack(audioTrack)

            val videoStartTimeUs = videoExtractor.sampleTime
            val audioStartTimeUs = audioExtractor.sampleTime
            if (videoStartTimeUs < 0L) {
                throw InvalidDownloadedMediaException("Downloaded video contains no media samples")
            }
            if (audioStartTimeUs < 0L) {
                throw InvalidDownloadedMediaException("Downloaded audio contains no media samples")
            }

            val baseVideoFormat = MediaFormatUtil.createFormatFromMediaFormat(videoFormat)
            val rotation = videoFormat.integerOrNull(MediaFormat.KEY_ROTATION)
            val media3VideoFormat = if (rotation != null && rotation != 0) {
                baseVideoFormat.buildUpon().setRotationDegrees(rotation).build()
            } else {
                baseVideoFormat
            }
            val media3AudioFormat = MediaFormatUtil.createFormatFromMediaFormat(audioFormat)

            val bufferSize = maxOf(
                DEFAULT_MUX_BUFFER_SIZE,
                videoFormat.integerOrNull(MediaFormat.KEY_MAX_INPUT_SIZE) ?: 0,
                audioFormat.integerOrNull(MediaFormat.KEY_MAX_INPUT_SIZE) ?: 0,
            ).coerceAtMost(MAX_MUX_BUFFER_SIZE)
            val buffer = ByteBuffer.allocateDirect(bufferSize)
            val info = MediaCodec.BufferInfo()
            var videoDone = false
            var audioDone = false
            var videoSamplesWritten = 0L
            var audioSamplesWritten = 0L
            var lastAudioTimeUs = -1L

            FileOutputStream(output).use { fos ->
                val mp4Muxer = Mp4Muxer.Builder(fos)
                    .setSampleCopyEnabled(true)
                    .build()
                try {
                    val outputVideoTrack: Muxer.TrackToken = mp4Muxer.addTrack(media3VideoFormat)
                    val outputAudioTrack: Muxer.TrackToken = mp4Muxer.addTrack(media3AudioFormat)

                    while (!videoDone || !audioDone) {
                        if (shouldStop()) throw MediaProcessingStoppedException()

                        val rawVideoTime = if (videoDone) -1L else videoExtractor.sampleTime
                        val rawAudioTime = if (audioDone) -1L else audioExtractor.sampleTime
                        if (rawVideoTime < 0L) videoDone = true
                        if (rawAudioTime < 0L) audioDone = true
                        if (videoDone && audioDone) break

                        val videoTime = if (videoDone) Long.MAX_VALUE else (rawVideoTime - videoStartTimeUs).coerceAtLeast(0L)
                        val audioTime = if (audioDone) Long.MAX_VALUE else (rawAudioTime - audioStartTimeUs).coerceAtLeast(0L)

                        val useVideo = !videoDone && (audioDone || videoTime <= audioTime)
                        val extractor = if (useVideo) videoExtractor else audioExtractor
                        val outputTrack = if (useVideo) outputVideoTrack else outputAudioTrack
                        val startTimeUs = if (useVideo) videoStartTimeUs else audioStartTimeUs

                        buffer.clear()
                        val sampleSize = extractor.readSampleData(buffer, 0)
                        if (sampleSize < 0) {
                            if (useVideo) videoDone = true else audioDone = true
                            continue
                        }
                        val extractorFlags = extractor.sampleFlags
                        if (extractorFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) {
                            throw InvalidDownloadedMediaException("Encrypted media samples are not supported")
                        }
                        val presentationTimeUs = if (useVideo) {
                            (extractor.sampleTime - startTimeUs).coerceAtLeast(0L)
                        } else {
                            val raw = (extractor.sampleTime - startTimeUs).coerceAtLeast(0L)
                            maxOf(lastAudioTimeUs + 1L, raw).also { lastAudioTimeUs = it }
                        }
                        info.set(0, sampleSize, presentationTimeUs, extractorFlags.toMediaCodecFlags())
                        val slice = buffer.duplicate().apply {
                            position(0)
                            limit(sampleSize)
                        }
                        mp4Muxer.writeSampleData(outputTrack, slice, info)
                        if (useVideo) videoSamplesWritten++ else audioSamplesWritten++
                        extractor.advance()
                    }
                } finally {
                    mp4Muxer.close()
                }
            }

            if (videoSamplesWritten <= 0L) {
                throw InvalidDownloadedMediaException("No video samples were written to the final MP4")
            }
            if (audioSamplesWritten <= 0L) {
                throw InvalidDownloadedMediaException("No audio samples were written to the final MP4")
            }
            if (!output.isFile || output.length() <= 0L) {
                throw InvalidDownloadedMediaException("Media3 Mp4Muxer produced an empty MP4 file")
            }
        } catch (error: Throwable) {
            output.delete()
            throw error
        } finally {
            videoExtractor.release()
            audioExtractor.release()
        }
    }

    private suspend fun muxWithPlatformMediaMuxer(
        video: File,
        audio: File,
        output: File,
        shouldStop: () -> Boolean,
    ) = withContext(Dispatchers.IO) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            videoExtractor.setDataSource(video.absolutePath)
            audioExtractor.setDataSource(audio.absolutePath)
            val videoTrack = videoExtractor.selectFirstTrack("video/")
            val audioTrack = audioExtractor.selectFirstTrack("audio/")
            val videoFormat = videoExtractor.getTrackFormat(videoTrack)
            val audioFormat = audioExtractor.getTrackFormat(audioTrack)

            videoExtractor.selectTrack(videoTrack)
            audioExtractor.selectTrack(audioTrack)

            val videoStartTimeUs = videoExtractor.sampleTime
            val audioStartTimeUs = audioExtractor.sampleTime
            if (videoStartTimeUs < 0L) {
                throw InvalidDownloadedMediaException("Downloaded video contains no media samples")
            }
            if (audioStartTimeUs < 0L) {
                throw InvalidDownloadedMediaException("Downloaded audio contains no media samples")
            }

            val mediaMuxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mediaMuxer
            videoFormat.integerOrNull(MediaFormat.KEY_ROTATION)?.let(mediaMuxer::setOrientationHint)
            val outputVideoTrack = mediaMuxer.addTrack(videoFormat)
            val outputAudioTrack = mediaMuxer.addTrack(audioFormat)
            mediaMuxer.start()
            muxerStarted = true

            val bufferSize = maxOf(
                DEFAULT_MUX_BUFFER_SIZE,
                videoFormat.integerOrNull(MediaFormat.KEY_MAX_INPUT_SIZE) ?: 0,
                audioFormat.integerOrNull(MediaFormat.KEY_MAX_INPUT_SIZE) ?: 0,
            ).coerceAtMost(MAX_MUX_BUFFER_SIZE)
            val buffer = ByteBuffer.allocateDirect(bufferSize)
            val info = MediaCodec.BufferInfo()
            var videoDone = false
            var audioDone = false
            var videoSamplesWritten = 0L
            var audioSamplesWritten = 0L
            var lastAudioTimeUs = -1L

            while (!videoDone || !audioDone) {
                if (shouldStop()) throw MediaProcessingStoppedException()

                val rawVideoTime = if (videoDone) -1L else videoExtractor.sampleTime
                val rawAudioTime = if (audioDone) -1L else audioExtractor.sampleTime
                if (rawVideoTime < 0L) videoDone = true
                if (rawAudioTime < 0L) audioDone = true
                if (videoDone && audioDone) break

                val videoTime = if (videoDone) Long.MAX_VALUE else (rawVideoTime - videoStartTimeUs).coerceAtLeast(0L)
                val audioTime = if (audioDone) Long.MAX_VALUE else (rawAudioTime - audioStartTimeUs).coerceAtLeast(0L)

                val useVideo = !videoDone && (audioDone || videoTime <= audioTime)
                val extractor = if (useVideo) videoExtractor else audioExtractor
                val outputTrack = if (useVideo) outputVideoTrack else outputAudioTrack
                val startTimeUs = if (useVideo) videoStartTimeUs else audioStartTimeUs

                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) {
                    if (useVideo) videoDone = true else audioDone = true
                    continue
                }
                val extractorFlags = extractor.sampleFlags
                if (extractorFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) {
                    throw InvalidDownloadedMediaException("Encrypted media samples are not supported")
                }
                val presentationTimeUs = if (useVideo) {
                    (extractor.sampleTime - startTimeUs).coerceAtLeast(0L)
                } else {
                    val raw = (extractor.sampleTime - startTimeUs).coerceAtLeast(0L)
                    maxOf(lastAudioTimeUs + 1L, raw).also { lastAudioTimeUs = it }
                }
                info.set(0, sampleSize, presentationTimeUs, extractorFlags.toMediaCodecFlags())
                mediaMuxer.writeSampleData(outputTrack, buffer, info)
                if (useVideo) videoSamplesWritten++ else audioSamplesWritten++
                extractor.advance()
            }

            if (videoSamplesWritten <= 0L) {
                throw InvalidDownloadedMediaException("No video samples were written to the final MP4")
            }
            if (audioSamplesWritten <= 0L) {
                throw InvalidDownloadedMediaException("No audio samples were written to the final MP4")
            }
            mediaMuxer.stop()
            muxerStarted = false
            if (!output.isFile || output.length() <= 0L) {
                throw InvalidDownloadedMediaException("Android produced an empty MP4 file")
            }
        } catch (error: Throwable) {
            output.delete()
            throw error
        } finally {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            videoExtractor.release()
            audioExtractor.release()
        }
    }

    private fun inspectPrimaryTrack(file: File, mimePrefix: String): Pair<String, MediaFormat> {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            val index = extractor.selectFirstTrack(mimePrefix)
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            mime to format
        } finally {
            extractor.release()
        }
    }

    private fun isHeAacTrack(format: MediaFormat, codecHint: String?): Boolean {
        val hint = codecHint?.lowercase().orEmpty()
        if (hint.contains("mp4a.40.5") || hint.contains("mp4a.40.29")) {
            return true
        }
        val csd0 = runCatching { format.getByteBuffer("csd-0") }.getOrNull() ?: return false
        val dup = csd0.duplicate()
        if (!dup.hasRemaining()) return false
        val firstByte = dup.get().toInt() and 0xFF
        val objectType = (firstByte ushr 3) and 0x1F
        return objectType == 5 || objectType == 29
    }

    private fun MediaExtractor.selectFirstTrack(mimePrefix: String): Int {
        for (index in 0 until trackCount) {
            val mime = getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith(mimePrefix)) return index
        }
        throw InvalidDownloadedMediaException("No ${mimePrefix.removeSuffix("/")} track was found")
    }

    private fun MediaFormat.integerOrNull(key: String): Int? =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrNull() else null

    private fun Int.toMediaCodecFlags(): Int {
        var codecFlags = 0
        if (this and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
            codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        if (this and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME != 0) {
            codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
        }
        return codecFlags
    }

    private companion object {
        const val DEFAULT_MUX_BUFFER_SIZE = 8 * 1024 * 1024
        const val MAX_MUX_BUFFER_SIZE = 64 * 1024 * 1024
        const val FRAGMENT_BUFFER_BYTES = 256 * 1024
        const val TRANSFORMER_PROGRESS_POLL_MS = 400L

        val IN_APP_TRANSMUXABLE_VIDEO_MIMES = setOf(
            MimeTypes.VIDEO_H264,
            MimeTypes.VIDEO_H265,
            MimeTypes.VIDEO_AV1,
            MimeTypes.VIDEO_MP4V,
            MimeTypes.VIDEO_H263,
        )
    }
}

class MediaProcessingStoppedException : IllegalStateException("Media processing was stopped")
class InvalidDownloadedMediaException(message: String) : IllegalStateException(message)
