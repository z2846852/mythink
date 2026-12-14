package com.z2846852.mysoul

import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class ComputerAlbumTest {
    private val id = "7".repeat(32)
    private val pin = "a".repeat(64)
    private val secret = "t".repeat(36)
    private fun address(value: String) = InetAddress.getByName(value) as Inet4Address

    @Test fun discoveryUsesPacketSourceAndRejectsBogusReplies() {
        val local = address("192.168.4.5")
        val reply = """{"v":1,"id":"$id","port":8123,"url":"https://example.com"}"""
        assertEquals(AlbumHost(id, local, 8123), AlbumHost.fromUdp(local, reply))
        listOf("127.0.0.1", "169.254.2.2", "8.8.8.8").forEach {
            assertNull(AlbumHost.fromUdp(address(it), reply))
        }
        listOf("oops", reply.replace("8123", "0"), reply.replace("8123", "65536"),
            reply.replace(id, "../file"), reply.replace(":1,", ":2,")).forEach {
            assertNull(AlbumHost.fromUdp(local, it))
        }
    }

    @Test fun noHostOutsidePhysicalLanOrOnOwnIp() {
        val local = address("192.168.2.135")
        assertTrue(AlbumHost.sameLan(local, 25, address("192.168.2.200")))
        assertFalse(AlbumHost.sameLan(local, 25, address("192.168.2.12")))
        assertFalse(AlbumHost.sameLan(local, 24, address("192.168.3.135")))
        assertFalse(AlbumHost.sameLan(local, 24, local))
        assertFalse(AlbumHost.sameLan(local, 0, address("10.0.0.8")))
    }

    @Test fun comparisonBindsCertificateAndFreshClientNonce() {
        val nonce = "f".repeat(32)
        assertEquals("5B702D26", AlbumPair.checkCode(pin, nonce))
        assertNotEquals("5B702D26", AlbumPair.checkCode("c".repeat(64), nonce))
        assertNotEquals("5B702D26", AlbumPair.checkCode(pin, "e".repeat(32)))
        assertTrue(AlbumPair.nonce().matches(Regex("[a-f0-9]{32}")))
    }

    @Test fun privateCredentialRoundTrip() {
        val original = AlbumPair(id, pin, secret)
        val copy = checkNotNull(AlbumPair.decode(original.encode()))
        assertEquals(id, copy.id)
        assertEquals(pin, copy.pin)
        assertEquals(secret, copy.token)
        assertFalse(copy.toString().contains(secret))
        assertNull(AlbumPair.decode(null))
        assertNull(AlbumPair.decode(original.encode().replace(secret, "oops")))
    }

    @Test fun noCredentialForwardingOrPathTraversalEvenBeforeOpeningSocket() {
        val host = AlbumHost(id, address("192.168.2.8"), 8081)
        val blocked = AlbumClient(host, { fail("unexpected socket"); error("blocked") }, null)
        val pinned = AlbumClient(host, { fail("unexpected socket"); error("blocked") }, pin)
        val pair = AlbumPair(id, pin, secret)
        assertThrows(IllegalArgumentException::class.java) { blocked.page(pair, null) }
        assertThrows(IllegalArgumentException::class.java) { pinned.thumbnail(pair, "../original") }
        assertThrows(IllegalArgumentException::class.java) { pinned.page(AlbumPair("2".repeat(32), pin, secret), null) }
        assertThrows(IllegalArgumentException::class.java) { pinned.page(AlbumPair(id, "c".repeat(64), secret), null) }
    }

    @Test fun saneCursorAndPhotoBoundaries() {
        val first = """{"items":[{"id":"xyz-01","date":"2026-10-08"}],"next":"abc==","total":2}"""
        assertEquals(AlbumPage(listOf(PcPhoto("xyz-01","2026-10-08")), "abc==", 2), AlbumPage.parse(first, null))
        assertNull(AlbumPage.parse("""{"items":[],"next":null,"total":0}""",null).next)
        assertThrows(IllegalArgumentException::class.java) { AlbumPage.parse(first,"abc==") }
        assertThrows(IllegalArgumentException::class.java) { AlbumPage.parse(first.replace("xyz-01","../full"),null) }
        assertThrows(IllegalArgumentException::class.java) { AlbumPage.parse("""{"items":[],"next":"x","total":1}""",null) }
    }
}
