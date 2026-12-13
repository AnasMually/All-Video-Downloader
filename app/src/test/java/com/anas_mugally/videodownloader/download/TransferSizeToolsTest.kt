package com.anas_mugally.videodownloader.download

import java.net.HttpURLConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransferSizeToolsTest {
    @Test
    fun httpContentLengthOverridesInflatedApiEstimateOnFullResponse() {
        // Reproduces X/Twitter 720p case: API reports 2,176,000 approx bytes while
        // real CDN MP4 is 615,439 bytes.
        val resolved = resolveExpectedBytes(
            responseCode = HttpURLConnection.HTTP_OK,
            contentLength = 615_439L,
            existingBytes = 0L,
            apiDeclaredSize = 2_176_000L,
        )

        assertEquals(615_439L, resolved.serverTotalBytes)
        assertEquals(615_439L, resolved.displayTotalBytes)
    }

    @Test
    fun httpPartialSumsExistingAndRemainingBytes() {
        val resolved = resolveExpectedBytes(
            responseCode = HttpURLConnection.HTTP_PARTIAL,
            contentLength = 515_439L,
            existingBytes = 100_000L,
            apiDeclaredSize = 2_176_000L,
        )

        assertEquals(615_439L, resolved.serverTotalBytes)
        assertEquals(615_439L, resolved.displayTotalBytes)
    }

    @Test
    fun chunkedResponseWithoutContentLengthNeverFailsEofAgainstApiEstimate() {
        val resolved = resolveExpectedBytes(
            responseCode = HttpURLConnection.HTTP_OK,
            contentLength = null,
            existingBytes = 0L,
            apiDeclaredSize = 2_176_000L,
        )

        assertNull(resolved.serverTotalBytes)
        assertEquals(2_176_000L, resolved.displayTotalBytes)
    }
}
