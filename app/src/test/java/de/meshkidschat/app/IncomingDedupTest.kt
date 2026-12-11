package de.meshkidschat.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingDedupTest {
    private fun incoming(target: String, ts: Long?, text: String, sender: String? = "Anna") = ChatMessage(
        targetId = target, senderName = sender, text = text, isFromMe = false,
        deliveryStatus = DeliveryStatus.DELIVERED, senderTimestampSec = ts
    )

    @Test fun gleicheNachrichtIstDuplikat() {
        val h = listOf(incoming("aa", 1_700_000_000, "Hallo"))
        assertTrue(isDuplicateIncomingDm(h, "aa", 1_700_000_000, "Hallo", "Anna"))
    }

    @Test fun andererTimestampKeinDuplikat() {
        val h = listOf(incoming("aa", 1_700_000_000, "Hallo"))
        assertFalse(isDuplicateIncomingDm(h, "aa", 1_700_000_001, "Hallo", "Anna"))
    }

    @Test fun andererTextKeinDuplikat() {
        val h = listOf(incoming("aa", 1_700_000_000, "Hallo"))
        assertFalse(isDuplicateIncomingDm(h, "aa", 1_700_000_000, "Hallo!", "Anna"))
    }

    @Test fun andererChatKeinDuplikat() {
        val h = listOf(incoming("aa", 1_700_000_000, "Hallo"))
        assertFalse(isDuplicateIncomingDm(h, "bb", 1_700_000_000, "Hallo", "Anna"))
    }

    @Test fun roomserverAndererAutorKeinDuplikat() {
        val h = listOf(incoming("room", 1_700_000_000, "Hi", sender = "Teilnehmer 11223344"))
        assertFalse(isDuplicateIncomingDm(h, "room", 1_700_000_000, "Hi", "Teilnehmer 55667788"))
        assertTrue(isDuplicateIncomingDm(h, "room", 1_700_000_000, "Hi", "Teilnehmer 11223344"))
    }

    @Test fun ohneSenderTimestampNieDuplikat() {
        val h = listOf(incoming("aa", null, "Hallo"))
        assertFalse(isDuplicateIncomingDm(h, "aa", null, "Hallo", "Anna"))
    }

    @Test fun eigeneNachrichtZaehltNicht() {
        val mine = incoming("aa", 1_700_000_000, "Hallo").copy(isFromMe = true)
        assertFalse(isDuplicateIncomingDm(listOf(mine), "aa", 1_700_000_000, "Hallo", "Anna"))
    }

    @Test fun nurLetzteNachrichtenDesChatsWerdenGeprueft() {
        val old = incoming("aa", 1_700_000_000, "Hallo")
        val newer = (1..3).map { incoming("aa", 1_700_000_100L + it, "x$it") }
        assertFalse(isDuplicateIncomingDm(listOf(old) + newer, "aa", 1_700_000_000, "Hallo", "Anna", lookback = 3))
        assertTrue(isDuplicateIncomingDm(listOf(old) + newer, "aa", 1_700_000_000, "Hallo", "Anna", lookback = 4))
    }

    @Test fun kanalDuplikatImZeitfensterWirdErkannt() {
        val first = ChatMessage(
            targetId = "ch_1", senderName = "Dieter", rawSenderName = "NW-E-4711",
            text = "Sind gleich da", isFromMe = false, deliveryStatus = DeliveryStatus.DELIVERED,
            timestamp = 1_000_000L, senderTimestampSec = 1_700_000_000L
        )
        assertTrue(
            isDuplicateIncomingChannelMessage(
                history = listOf(first),
                targetId = "ch_1",
                text = "Sind gleich da",
                senderName = "Dieter",
                rawSenderName = "NW-E-4711",
                timestampSec = 1_700_000_000L,
                receivedAtMs = 1_015_000L
            )
        )
    }

    @Test fun kanalNachrichtNachZeitfensterKeinDuplikat() {
        val first = ChatMessage(
            targetId = "ch_1", senderName = "Dieter", rawSenderName = "NW-E-4711",
            text = "Sind gleich da", isFromMe = false, deliveryStatus = DeliveryStatus.DELIVERED,
            timestamp = 1_000_000L, senderTimestampSec = null
        )
        assertFalse(
            isDuplicateIncomingChannelMessage(
                history = listOf(first),
                targetId = "ch_1",
                text = "Sind gleich da",
                senderName = "Dieter",
                rawSenderName = "NW-E-4711",
                timestampSec = null,
                receivedAtMs = 1_200_000L,
                windowSec = 120L
            )
        )
    }

    @Test fun kanalGleicherTextMitAnderemZeitstempelIstNeueNachricht() {
        val first = ChatMessage(
            targetId = "ch_1", senderName = "Anna", rawSenderName = "Anna",
            text = "Ok", isFromMe = false, deliveryStatus = DeliveryStatus.DELIVERED,
            timestamp = 1_000_000L, senderTimestampSec = 1_700_000_000L
        )
        assertFalse(
            isDuplicateIncomingChannelMessage(
                history = listOf(first),
                targetId = "ch_1",
                text = "Ok",
                senderName = "Anna",
                rawSenderName = "Anna",
                timestampSec = 1_700_000_060L,
                receivedAtMs = 1_060_000L
            )
        )
    }

    @Test fun kanalOhneZeitstempelImZeitfensterIstDuplikat() {
        val first = ChatMessage(
            targetId = "ch_1", senderName = "Anna", rawSenderName = "Anna",
            text = "Ok", isFromMe = false, deliveryStatus = DeliveryStatus.DELIVERED,
            timestamp = 1_000_000L, senderTimestampSec = null
        )
        assertTrue(
            isDuplicateIncomingChannelMessage(
                history = listOf(first),
                targetId = "ch_1",
                text = "Ok",
                senderName = "Anna",
                rawSenderName = "Anna",
                timestampSec = 1_700_000_060L,
                receivedAtMs = 1_060_000L
            )
        )
    }
}
