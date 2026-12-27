package com.anas_mugally.videodownloader.download

import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Mp3AudioEncoderTest {
    @Test
    fun encodesStereoAndMonoSineWaveIntoValidMp3WithId3Header() {
        val sampleRate = 44_100
        val durationSeconds = 1
        val totalFrames = sampleRate * durationSeconds
        val stereoPcm = ShortArray(totalFrames * 2)
        val monoPcm = ShortArray(totalFrames)
        for (i in 0 until totalFrames) {
            val sample = (sin(2.0 * PI * 440.0 * i / sampleRate) * 20_000.0).toInt().toShort()
            monoPcm[i] = sample
            stereoPcm[i * 2] = sample
            stereoPcm[i * 2 + 1] = sample
        }

        val title = "تجربة MP3 Test"
        val id3 = PureJavaMp3Encoder.buildId3v2TitleHeader(title)
        assertTrue(id3.size > 10)
        assertEquals('I'.code.toByte(), id3[0])
        assertEquals('D'.code.toByte(), id3[1])
        assertEquals('3'.code.toByte(), id3[2])
        assertEquals(0x04.toByte(), id3[3]) // ID3v2.4
        val id3Text = String(id3, Charsets.UTF_8)
        assertTrue(id3Text.contains("TIT2"))
        assertTrue(id3Text.contains(title))

        val stereoOut = ByteArrayOutputStream()
        stereoOut.write(id3)
        val stereoEncoder = PureJavaMp3Encoder(sampleRate = sampleRate, channels = 2, bitrateKbps = 192)
        stereoEncoder.encodePcm16(stereoPcm, stereoPcm.size, stereoOut)
        stereoEncoder.flushAndClose(stereoOut)
        val stereoBytes = stereoOut.toByteArray()
        assertTrue("Expected substantial 192kbps stereo MP3 (>18KB), got ${stereoBytes.size}", stereoBytes.size > 18_000)
        assertHasMpegFrameSync(stereoBytes, id3.size)

        val monoOut = ByteArrayOutputStream()
        val monoEncoder = PureJavaMp3Encoder(sampleRate = sampleRate, channels = 1, bitrateKbps = 192)
        monoEncoder.encodePcm16(monoPcm, monoPcm.size, monoOut)
        monoEncoder.flushAndClose(monoOut)
        val monoBytes = monoOut.toByteArray()
        assertTrue("Expected substantial 192kbps mono MP3 (>18KB), got ${monoBytes.size}", monoBytes.size > 18_000)
        assertHasMpegFrameSync(monoBytes, 0)
    }

    @Test
    fun blankTitleProducesEmptyId3Header() {
        assertEquals(0, PureJavaMp3Encoder.buildId3v2TitleHeader("").size)
        assertEquals(0, PureJavaMp3Encoder.buildId3v2TitleHeader("   ").size)
        assertEquals(0, PureJavaMp3Encoder.buildId3v2TitleHeader(null).size)
    }

    private fun assertHasMpegFrameSync(bytes: ByteArray, offset: Int) {
        var found = false
        for (i in offset until bytes.size - 1) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            if (b0 == 0xFF && (b1 == 0xFB || b1 == 0xFA)) {
                found = true
                break
            }
        }
        assertTrue("Missing MPEG-1 Layer III frame sync bytes (0xFF 0xFB/0xFA)", found)
    }
}
