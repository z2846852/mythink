package com.z2846852.mysoul

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Proxy
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.X509TrustManager

/** A separately paired, strictly read-only private-LAN client. Never logs or persists pairing material. */
internal class PcGalleryClient private constructor(
    private val endpoint: URI,
    private val bearer: String,
    private val pin: ByteArray
) {
    data class Photo(val id: String, val name: String, val modifiedMs: Long, val width: Int, val height: Int)
    data class Page(val items: List<Photo>, val nextCursor: String?, val revision: String)
    class RequestFailure(val statusCode: Int) : IOException()

    private fun matchesPin(cert: X509Certificate): Boolean =
        MessageDigest.isEqual(pin, MessageDigest.getInstance("SHA-256").digest(cert.encoded))

    private val tls = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("Client certificates are not accepted")
            }
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull() ?: throw CertificateException("Missing server certificate")
                if (!matchesPin(leaf)) throw CertificateException("Pairing fingerprint does not match")
                leaf.checkValidity()
            }
        }), null)
    }

    fun page(cursor: String? = null): Page {
        val url = "/v1/photos?limit=80" + (cursor?.let { "&cursor=" + URLEncoder.encode(it, "UTF-8") } ?: "")
        val json = json(url)
        val list = json.getJSONArray("items")
        require(list.length() <= 80)
        val items = (0 until list.length()).map { i ->
            val item = list.getJSONObject(i)
            val id = item.getString("id").also { require(ID.matches(it)) }
            Photo(id, item.getString("name").take(220), item.optLong("modified_ms"),
                item.optInt("width"), item.optInt("height"))
        }
        require(items.distinctBy { it.id }.size == items.size)
        val next = if (json.isNull("next_cursor")) null else json.getString("next_cursor").also {
            require(it.length in 1..512)
        }
        return Page(items, next, revisionOf(json))
    }

    fun revision() = revisionOf(json("/v1/revision"))

    fun <T> photo(photo: Photo, original: Boolean, decode: (InputStream, Int) -> T): T {
        require(ID.matches(photo.id))
        val rendition = if (original) "original" else "thumbnail"
        // "thumbnail_url"/"original_url" supplied by the server are intentionally ignored.
        return request("/v1/photos/${photo.id}/$rendition", decode)
    }

    private fun json(path: String): JSONObject = request(path) { stream, length ->
        require(length <= MAX_JSON)
        val buffer = ByteArrayOutputStream()
        boundedCopy(stream, buffer, MAX_JSON)
        JSONObject(buffer.toString("UTF-8"))
    }

    private fun <T> request(path: String, useBody: (InputStream, Int) -> T): T {
        val url = URI.create(endpoint.toASCIIString() + path).toURL()
        val conn = url.openConnection(Proxy.NO_PROXY) as HttpsURLConnection
        try {
            conn.sslSocketFactory = tls.socketFactory
            // The explicitly transcribed pin is the endpoint identity; the cert does not depend on DHCP/IP.
            conn.hostnameVerifier = javax.net.ssl.HostnameVerifier { host, session ->
                host == endpoint.host && try {
                    (session.peerCertificates.firstOrNull() as? X509Certificate)?.let(::matchesPin) == true
                } catch (_: SSLPeerUnverifiedException) { false }
            }
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 3500
            conn.readTimeout = 5000
            conn.useCaches = false
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", "Bearer $bearer")
            conn.setRequestProperty("Cache-Control", "no-store")
            val code = conn.responseCode
            if (code != 200) throw RequestFailure(code)
            return conn.inputStream.use { useBody(it, conn.contentLength) }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private val ID = Regex("[A-Za-z0-9_-]{1,128}")
        private val TOKEN = Regex("[A-Za-z0-9_-]{32,128}")
        private val PIN = Regex("[a-f0-9]{64}")
        private val OCTET = Regex("0|[1-9][0-9]{0,2}")
        private const val MAX_JSON = 512 * 1024

        internal fun parseEndpoint(value: String): URI {
            val endpoint = URI(value.trim())
            val host = endpoint.host.orEmpty()
            val parts = host.split(".")
            require(endpoint.scheme == "https" && endpoint.port in 1..65535 &&
                endpoint.rawUserInfo == null && endpoint.rawQuery == null && endpoint.rawFragment == null &&
                endpoint.rawPath in listOf("", "/") && parts.size == 4 && parts.all(OCTET::matches))
            val nums = parts.map(String::toInt)
            require(nums.all { it in 0..255 })
            require(nums[0] == 10 || (nums[0] == 172 && nums[1] in 16..31) ||
                (nums[0] == 192 && nums[1] == 168))
            return URI("https://$host:${endpoint.port}")
        }

        fun pair(endpoint: String, token: String, fingerprint: String): PcGalleryClient {
            val target = parseEndpoint(endpoint)
            val secret = token.trim()
            val hash = fingerprint.trim().lowercase(java.util.Locale.ROOT)
            require(TOKEN.matches(secret) && PIN.matches(hash))
            val bytes = hash.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            return PcGalleryClient(target, secret, bytes)
        }

        private fun revisionOf(json: JSONObject) = json.getString("revision").also {
            require(it.length in 1..128)
        }

        internal fun boundedCopy(input: InputStream, output: java.io.OutputStream, limit: Int) {
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > limit) throw IOException("PC gallery response too large")
                output.write(buf, 0, n)
            }
        }
    }
}
