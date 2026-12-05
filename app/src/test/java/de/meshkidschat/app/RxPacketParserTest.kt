package de.meshkidschat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RxPacketParserTest {
    private val prefix = byteArrayOf(0x88.toByte(), 0x14, 0xB0.toByte())
    private val grp = 0x05 shl 2
    private val codes = byteArrayOf(0x11, 0x22, 0x33, 0x44)
    private val payload = byteArrayOf(0x7A, 0x01, 0x02, 0x03)

    private fun frame(vararg parts: ByteArray) = parts.fold(prefix) { a, b -> a + b }
    private fun hdr(route: Int) = byteArrayOf((grp or route).toByte())

    @Test fun transportFlood_route0_hasCodes() {
        val f = frame(hdr(0), codes, byteArrayOf(0x00), payload)
        assertEquals(0x7A, RxPacketParser.extractGrpTxtChannelHash(f))
    }

    @Test fun flood_route1_noCodes() {
        val f = frame(hdr(1), byteArrayOf(0x02), byteArrayOf(0x0A, 0x0B), payload)
        assertEquals(0x7A, RxPacketParser.extractGrpTxtChannelHash(f))
    }

    @Test fun direct_route2_noCodes() {
        val f = frame(hdr(2), byteArrayOf(0x01), byteArrayOf(0x0A), payload)
        assertEquals(0x7A, RxPacketParser.extractGrpTxtChannelHash(f))
    }

    @Test fun transportDirect_route3_hasCodes() {
        val f = frame(hdr(3), codes, byteArrayOf(0x00), payload)
        assertEquals(0x7A, RxPacketParser.extractGrpTxtChannelHash(f))
    }

    @Test fun twoByteHashes_pathLenCountsBytes() {
        // path_len 0x42 = Hash-Groesse 2 (Bits 6-7 = 1), 2 Hops = 4 Pfad-Byte
        val f = frame(hdr(1), byteArrayOf(0x42), byteArrayOf(1, 2, 3, 4), payload)
        assertEquals(0x7A, RxPacketParser.extractGrpTxtChannelHash(f))
    }

    @Test fun reservedHashSize_rejected() {
        val f = frame(hdr(1), byteArrayOf(0xC1.toByte()), byteArrayOf(1), payload)
        assertNull(RxPacketParser.extractGrpTxtChannelHash(f))
    }

    @Test fun pathTooLong_rejected() {
        // Hash-Groesse 3, 30 Hops = 90 Byte > 64
        val f = frame(hdr(1), byteArrayOf((0x80 or 30).toByte()), ByteArray(90), payload)
        assertNull(RxPacketParser.extractGrpTxtChannelHash(f))
    }

    @Test fun otherPayloadType_ignored() {
        val f = frame(byteArrayOf((0x02 shl 2 or 1).toByte()), byteArrayOf(0x00), payload)
        assertNull(RxPacketParser.extractGrpTxtChannelHash(f))
    }
}
