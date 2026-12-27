package com.anas_mugally.videodownloader.download

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.GetAudio
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Parse
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.PsyModel
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.VbrMode
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Pure-Java MPEG-1 Layer III (MP3) encoder powered by Jump3r (zero native binaries / zero FFmpeg).
 * Completely independent of Android runtime classes so it can also be verified directly in JVM tests.
 */
class PureJavaMp3Encoder(
    sampleRate: Int,
    channels: Int,
    bitrateKbps: Int = DEFAULT_BITRATE_KBPS,
    quality: Int = DEFAULT_QUALITY,
) {
    private val numChannels = channels.coerceIn(1, 2)
    private val lame = Lame()
    private val gfp: LameGlobalFlags
    private var mp3Buffer = ByteArray(16 * 1024)
    private var closed = false

    init {
        val ga = GainAnalysis()
        val bs = BitStream()
        val presets = Presets()
        val qupvt = QuantizePVT()
        val qu = Quantize()
        val vbr = VBRTag()
        val ver = Version()
        val id3 = ID3Tag()
        val rv = Reservoir()
        val tak = Takehiro()
        val parse = Parse()
        val gaud = GetAudio()
        val mpg = MPGLib()
        val intf = Interface()
        val common = Common()

        lame.setModules(ga, bs, presets, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        presets.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, PsyModel())
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)
        gaud.setModules(parse, mpg)
        parse.setModules(ver, id3, presets)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)

        gfp = lame.lame_init()
        gfp.num_channels = numChannels
        gfp.in_samplerate = sampleRate.coerceIn(8_000, 48_000)
        gfp.out_samplerate = nearestMpegSampleRate(gfp.in_samplerate)
        gfp.brate = bitrateKbps.coerceIn(64, 320)
        gfp.quality = quality.coerceIn(2, 7)
        gfp.mode = if (numChannels == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
        gfp.VBR = VbrMode.vbr_off
        gfp.bWriteVbrTag = false
        gfp.write_id3tag_automatic = false
        id3.id3tag_init(gfp)
        val rc = lame.lame_init_params(gfp)
        check(rc >= 0) { "Unable to initialize MP3 encoder (code=$rc)" }
    }

    /**
     * Encodes interleaved signed 16-bit PCM samples into MP3 frames.
     * Note: Jump3r's [Lame.lame_encode_buffer_int] multiplies samples by 1/65536f,
     * so 16-bit PCM values must be left-shifted by 16 bits for full-scale output.
     */
    fun encodePcm16(pcmInterleaved: ShortArray, sampleCount: Int, output: OutputStream) {
        if (closed || sampleCount <= 0) return
        val frameCount = if (numChannels == 1) sampleCount else sampleCount / 2
        if (frameCount <= 0) return

        val left = IntArray(frameCount)
        val right = IntArray(frameCount)
        if (numChannels == 1) {
            for (i in 0 until frameCount) {
                val scaled = pcmInterleaved[i].toInt() shl 16
                left[i] = scaled
                right[i] = scaled
            }
        } else {
            for (i in 0 until frameCount) {
                left[i] = pcmInterleaved[i * 2].toInt() shl 16
                right[i] = pcmInterleaved[i * 2 + 1].toInt() shl 16
            }
        }

        val neededBuf = ((frameCount * 5) / 4 + 7_200).coerceAtLeast(16 * 1024)
        if (mp3Buffer.size < neededBuf) mp3Buffer = ByteArray(neededBuf)

        val encoded = lame.lame_encode_buffer_int(gfp, left, right, frameCount, mp3Buffer, 0, mp3Buffer.size)
        if (encoded > 0) {
            output.write(mp3Buffer, 0, encoded)
        } else if (encoded < 0) {
            error("MP3 encoding failed (code=$encoded)")
        }
    }

    fun flushAndClose(output: OutputStream) {
        if (closed) return
        closed = true
        try {
            val flushed = lame.lame_encode_flush(gfp, mp3Buffer, 0, mp3Buffer.size)
            if (flushed > 0) {
                output.write(mp3Buffer, 0, flushed)
            }
        } finally {
            runCatching { lame.lame_close(gfp) }
        }
    }

    companion object {
        const val DEFAULT_BITRATE_KBPS = 192
        const val DEFAULT_QUALITY = 5

        fun buildId3v2TitleHeader(title: String?): ByteArray {
            val clean = title?.trim().orEmpty().take(180)
            if (clean.isEmpty()) return ByteArray(0)
            val textBytes = clean.toByteArray(Charsets.UTF_8)
            val framePayloadSize = 1 + textBytes.size // 0x03 = UTF-8 text encoding
            val frame = ByteArrayOutputStream(10 + framePayloadSize).apply {
                write("TIT2".toByteArray(Charsets.US_ASCII))
                writeSynchsafeInt(framePayloadSize)
                write(0)
                write(0)
                write(0x03)
                write(textBytes)
            }.toByteArray()
            val header = ByteArrayOutputStream(10 + frame.size).apply {
                write("ID3".toByteArray(Charsets.US_ASCII))
                write(0x04) // ID3v2.4
                write(0x00)
                write(0x00) // flags
                writeSynchsafeInt(frame.size)
                write(frame)
            }
            return header.toByteArray()
        }

        private fun ByteArrayOutputStream.writeSynchsafeInt(value: Int) {
            write((value ushr 21) and 0x7F)
            write((value ushr 14) and 0x7F)
            write((value ushr 7) and 0x7F)
            write(value and 0x7F)
        }

        private fun nearestMpegSampleRate(rate: Int): Int {
            val allowed = intArrayOf(8_000, 11_025, 12_000, 16_000, 22_050, 24_000, 32_000, 44_100, 48_000)
            return allowed.minByOrNull { kotlin.math.abs(it - rate) } ?: 44_100
        }
    }
}

/**
 * Decodes any Android-supported audio/video file (AAC, M4A, Opus, Vorbis, MP4, WebM, MP3)
 * with hardware MediaCodec + optional [trimStartMs]..[trimEndMs] clipping, and encodes directly
 * into a standard MP3 file via [PureJavaMp3Encoder].
 */
object OnDeviceMp3Converter {
    suspend fun convertToMp3(
        source: File,
        output: File,
        title: String? = null,
        trimStartMs: Long? = null,
        trimEndMs: Long? = null,
        bitrateKbps: Int = PureJavaMp3Encoder.DEFAULT_BITRATE_KBPS,
        shouldStop: () -> Boolean = { false },
        onProgress: ((Int) -> Unit)? = null,
    ) = withContext(Dispatchers.IO) {
        require(source.isFile && source.length() > 0L) { "Audio source is empty" }
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var encoder: PureJavaMp3Encoder? = null
        var outStream: BufferedOutputStream? = null
        var completedOk = false

        try {
            extractor.setDataSource(source.absolutePath)
            var audioTrackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    trackFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || trackFormat == null) {
                throw InvalidDownloadedMediaException("No audio track found for MP3 conversion")
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = trackFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            val totalDurationUs = if (trackFormat.containsKey(MediaFormat.KEY_DURATION)) {
                runCatching { trackFormat.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
            } else {
                0L
            }
            val startUs = trimStartMs?.coerceAtLeast(0L)?.times(1_000L) ?: 0L
            val endUs = trimEndMs?.takeIf { it > (trimStartMs ?: 0L) }?.times(1_000L) ?: Long.MAX_VALUE
            val targetDurationUs = when {
                endUs < Long.MAX_VALUE -> (endUs - startUs).coerceAtLeast(1L)
                totalDurationUs > startUs -> (totalDurationUs - startUs).coerceAtLeast(1L)
                else -> 0L
            }
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            var sampleRate = if (trackFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                runCatching { trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(44_100)
            } else {
                44_100
            }
            var channelCount = if (trackFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                runCatching { trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(2).coerceAtLeast(1)
            } else {
                2
            }
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(trackFormat, null, null, 0)
            decoder.start()

            val stream = BufferedOutputStream(FileOutputStream(output, false), 64 * 1024)
            outStream = stream
            val id3Header = PureJavaMp3Encoder.buildId3v2TitleHeader(title)
            if (id3Header.isNotEmpty()) stream.write(id3Header)

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var lastReportedPct = -1

            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                if (shouldStop()) throw MediaProcessingStoppedException()

                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            val sampleTimeUs = extractor.sampleTime
                            if (sampleSize < 0 || (endUs < Long.MAX_VALUE && sampleTimeUs > endUs + 500_000L)) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, sampleSize, sampleTimeUs.coerceAtLeast(0L), 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = decoder.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = decoder.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = decoder.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            val ptsUs = bufferInfo.presentationTimeUs
                            if (ptsUs >= startUs && ptsUs <= endUs) {
                                val enc = encoder ?: PureJavaMp3Encoder(
                                    sampleRate = sampleRate,
                                    channels = channelCount.coerceAtMost(2),
                                    bitrateKbps = bitrateKbps,
                                ).also { encoder = it }

                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                val pcmShorts = decodeBufferToPcm16(outBuf, bufferInfo.size, pcmEncoding, channelCount)
                                if (pcmShorts.isNotEmpty()) {
                                    enc.encodePcm16(pcmShorts, pcmShorts.size, stream)
                                }
                                if (targetDurationUs > 0L) {
                                    val pct = (((ptsUs - startUs).coerceAtLeast(0L) * 100L) / targetDurationUs)
                                        .toInt()
                                        .coerceIn(0, 99)
                                    if (pct != lastReportedPct) {
                                        lastReportedPct = pct
                                        onProgress?.invoke(pct)
                                    }
                                }
                            } else if (ptsUs > endUs) {
                                outputDone = true
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            val finalEncoder = encoder
                ?: throw InvalidDownloadedMediaException("Decoded audio produced no PCM samples for MP3 conversion")
            finalEncoder.flushAndClose(stream)
            stream.flush()
            stream.close()
            outStream = null

            if (!output.isFile || output.length() <= id3Header.size.toLong()) {
                throw InvalidDownloadedMediaException("MP3 encoder produced an empty output file")
            }
            onProgress?.invoke(100)
            completedOk = true
        } finally {
            runCatching { outStream?.close() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            if (!completedOk) output.delete()
        }
    }

    private fun decodeBufferToPcm16(
        buffer: java.nio.ByteBuffer,
        sizeBytes: Int,
        pcmEncoding: Int,
        channelCount: Int,
    ): ShortArray {
        val dup = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
        val rawSamples: ShortArray = when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val floatCount = sizeBytes / 4
                val fb = dup.asFloatBuffer()
                ShortArray(floatCount) {
                    val clamped = fb.get().coerceIn(-1.0f, 1.0f)
                    (clamped * Short.MAX_VALUE).toInt().toShort()
                }
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                ShortArray(sizeBytes) {
                    val u = dup.get().toInt() and 0xFF
                    ((u - 128) shl 8).toShort()
                }
            }
            else -> {
                val shortCount = sizeBytes / 2
                val sb = dup.asShortBuffer()
                ShortArray(shortCount) { sb.get() }
            }
        }
        if (channelCount <= 2) return rawSamples
        // Downmix multi-channel (e.g. 5.1) cleanly to stereo (L=ch0, R=ch1) for standard MP3.
        val frames = rawSamples.size / channelCount
        val stereo = ShortArray(frames * 2)
        for (f in 0 until frames) {
            stereo[f * 2] = rawSamples[f * channelCount]
            stereo[f * 2 + 1] = rawSamples[f * channelCount + 1]
        }
        return stereo
    }

    private const val CODEC_TIMEOUT_US = 10_000L
}
