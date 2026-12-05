package com.z2846852.mysoul

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class PcGalleryClientTest {
    @Test fun acceptsOnlyCanonicalPrivateHttpsWithExplicitPort() {
        for (host in listOf("192.168.3.4", "172.16.0.4", "172.31.3.4", "10.1.2.3")) {
            assertEquals("https://$host:8765", PcGalleryClient.parseEndpoint(" https://$host:8765/ ").toString())
        }
        for (bad in listOf(
            "http://192.168.3.4:8765", "https://192.168.3.4", "https://192.168.3.4:65536",
            "https://192.168.3.4:8765/path", "https://192.168.3.4:8765?x=1",
            "https://192.168.3.4:8765#fragment", "https://victim@192.168.3.4:8765",
            "https://192.168.3.4@8.8.8.8:8765", "https://192.168.3.4.example:8765",
            "https://172.32.3.4:8765", "https://127.0.0.1:8765", "https://[::1]:8765",
            "https://169.254.169.254:8765", "https://192.168.003.4:8765"
        )) assertThrows(bad, IllegalArgumentException::class.java) { PcGalleryClient.parseEndpoint(bad) }
    }

    @Test fun rejectsMalformedPairingInputs() {
        assertThrows(IllegalArgumentException::class.java) {
            PcGalleryClient.pair("https://192.168.1.8:8765", "short", "a".repeat(64))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PcGalleryClient.pair("https://192.168.1.8:8765", "z".repeat(43), "w".repeat(64))
        }
    }

    @Test fun streamHasHardLimitIncludingChunkedResponses() {
        val body = "abcdef".toByteArray()
        val out = ByteArrayOutputStream()
        PcGalleryClient.boundedCopy(ByteArrayInputStream(body), out, body.size)
        assertArrayEquals(body, out.toByteArray())
        assertThrows(IOException::class.java) {
            PcGalleryClient.boundedCopy(ByteArrayInputStream(body), ByteArrayOutputStream(), body.size - 1)
        }
    }
}
