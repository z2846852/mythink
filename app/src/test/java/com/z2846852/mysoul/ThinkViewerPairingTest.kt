package com.z2846852.mysoul

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection

class ThinkViewerPairingTest {
    private val id = "a".repeat(32)
    private val pin = id + id
    private val nonce = "b".repeat(32)
    private val token = "c".repeat(40)
    private val host = AlbumHost(id, InetAddress.getByName("192.168.0.2") as Inet4Address, 44001)
    private fun info(vararg fields: Pair<String, Any>): String =
        JSONObject().put("id", id).put("v", 1).apply { fields.forEach { (key, value) -> put(key, value) } }.toString()

    private class Response(url: URL, private val body: String, private val status: Int) : HttpsURLConnection(url) {
        val sent = ByteArrayOutputStream()
        override fun getResponseCode() = status
        override fun getContentLengthLong() = body.toByteArray().size.toLong()
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
        override fun getOutputStream() = sent
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getCipherSuite() = ""
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate>? = null
    }

    @Test fun compatiblePairingIsDedicatedAndNoCredentialIsPutInRequest() {
        val calls = mutableListOf<Response>()
        val client = AlbumClient(host, { url ->
            val body = when(url.path) {
                "/v1/info" -> info("think_viewer_pairing_v1" to true, "todo_management_pairing_v1" to true)
                "/v1/pair/think" -> """{"token":"$token","role":"think_viewer_v1"}"""
                else -> error("unexpected pairing endpoint")
            }
            Response(url, body, 200).also(calls::add)
        }, pin)
        assertEquals(token, client.pair(nonce).token)
        assertEquals(listOf("GET","POST"), calls.map { it.requestMethod })
        calls.forEach { assertNull(it.getRequestProperty("Authorization")); assertFalse(it.instanceFollowRedirects) }
        val payload = JSONObject(calls.last().sent.toString("UTF-8"))
        assertEquals(setOf("name","nonce"), payload.keySet())
        assertEquals(nonce, payload.getString("nonce"))
    }

    @Test fun oldReceiverStillSupportsItsOriginalPairing() {
        val paths = mutableListOf<String>()
        val client = AlbumClient(host, { url ->
            paths.add(url.path)
            Response(url, if (url.path == "/v1/info") info() else """{"token":"$token"}""", 200)
        }, pin)
        assertEquals(token, client.pair(nonce).token)
        assertEquals(listOf("/v1/info", "/v1/pair"), paths)
    }

    @Test fun missingOrMalformedViewerSupportNeverUsesLegacyOnRoleAwareReceiver() {
        for (body in listOf(info("todo_management_pairing_v1" to true),
            info("think_viewer_pairing_v1" to "true"), info("think_viewer_pairing_v1" to false))) {
            val client = AlbumClient(host, { url ->
                assertEquals("/v1/info", url.path)
                Response(url, body, 200)
            }, pin)
            assertThrows(AlbumProtocolError::class.java) { client.pair(nonce) }
        }
    }

    @Test fun refusalAndWrongRoleNeverRetryThroughLegacyGrant() {
        for (code in listOf(403,404,200)) {
            val paths = mutableListOf<String>()
            val client = AlbumClient(host, { url ->
                paths.add(url.path)
                if (url.path == "/v1/info") Response(url, info("think_viewer_pairing_v1" to true), 200)
                else Response(url, """{"token":"$token","role":"todo_management_v1"}""", code)
            }, pin)
            if (code == 200) assertThrows(AlbumProtocolError::class.java) { client.pair(nonce) }
            else assertEquals(code, assertThrows(AlbumHttpError::class.java) { client.pair(nonce) }.status)
            assertEquals(listOf("/v1/info","/v1/pair/think"), paths)
        }
    }
}
