package de.meshkidschat.app

/** Wie viele der letzten Nachrichten eines Chats beim Duplikat-Check geprüft werden. */
const val DEDUP_LOOKBACK_PER_TARGET: Int = 50

/** Zeitfenster (in Sekunden) für doppelte Gruppenchat-Nachrichten ohne eigenen Sender-Zeitstempel. */
const val CHANNEL_DEDUP_WINDOW_SEC: Long = 120L

/**
 * Entscheidet, ob eine eingehende Einzel-Nachricht (Kontakt oder Roomserver) ein Duplikat ist.
 * Sender wiederholen eine DM mit gleichem sender_timestamp und gleichem Text, aber anderem
 * Attempt-Byte; dadurch ändern sich Hash und Chiffrat, und die Firmware stellt jede Kopie zu.
 * Schlüssel: Chat (targetId), sender_timestamp in Sekunden, Text und bei Roomserver-Beiträgen
 * der Autor. Ohne gültigen sender_timestamp wird nie verworfen.
 * Geprüft wird gegen den Verlauf, daher greift der Check auch nach einem App-Neustart.
 */
fun isDuplicateIncomingDm(
    history: List<ChatMessage>,
    targetId: String,
    senderTimestampSec: Long?,
    text: String,
    authorName: String?,
    lookback: Int = DEDUP_LOOKBACK_PER_TARGET
): Boolean {
    if (senderTimestampSec == null) return false
    var checked = 0
    for (i in history.indices.reversed()) {
        val m = history[i]
        if (m.targetId != targetId) continue
        if (++checked > lookback) break
        if (!m.isFromMe &&
            m.senderTimestampSec == senderTimestampSec &&
            m.text == text &&
            m.senderName == authorName
        ) return true
    }
    return false
}

/**
 * Entscheidet, ob eine eingehende Gruppenchat-Nachricht (`ch_<Nr>`) ein Duplikat ist.
 * Bei Gruppenchats trifft dieselbe Nachricht häufig mehrfach über verschiedene Pfade/Repeater oder
 * erneute Sync-Läufe ein; als Zeitstempel dient entweder der Paket-Zeitstempel in Sekunden oder
 * der Empfangszeitpunkt (`receivedAtMs`).
 *
 * Haben beide Nachrichten einen Absender-Zeitstempel, entscheidet nur dieser: gleich = Duplikat,
 * verschieden = eine neue Nachricht (z. B. zweimal „Ok“ kurz hintereinander). Das Zeitfenster
 * [windowSec] gilt nur, wenn mindestens ein Zeitstempel fehlt.
 */
fun isDuplicateIncomingChannelMessage(
    history: List<ChatMessage>,
    targetId: String,
    text: String,
    senderName: String?,
    rawSenderName: String?,
    timestampSec: Long?,
    receivedAtMs: Long,
    lookback: Int = DEDUP_LOOKBACK_PER_TARGET,
    windowSec: Long = CHANNEL_DEDUP_WINDOW_SEC
): Boolean {
    val normText = text.trim()
    if (normText.isEmpty()) return false
    val normSender = (senderName ?: rawSenderName)?.trim()?.lowercase()
    val normRawSender = rawSenderName?.trim()?.lowercase()

    var checked = 0
    for (i in history.indices.reversed()) {
        val m = history[i]
        if (m.targetId != targetId) continue
        if (++checked > lookback) break
        if (m.isFromMe) continue
        if (m.text.trim() != normText) continue

        val prevSender = (m.senderName ?: m.rawSenderName)?.trim()?.lowercase()
        val prevRawSender = m.rawSenderName?.trim()?.lowercase()
        val sameSender = if (!normSender.isNullOrEmpty() && !prevSender.isNullOrEmpty()) {
            normSender == prevSender ||
                (!normRawSender.isNullOrEmpty() && (normRawSender == prevSender || normRawSender == prevRawSender))
        } else {
            true
        }
        if (!sameSender) continue

        if (timestampSec != null && m.senderTimestampSec != null) {
            if (timestampSec == m.senderTimestampSec) return true
            continue
        }

        val elapsedSec = kotlin.math.abs(receivedAtMs - m.timestamp) / 1000L
        if (elapsedSec <= windowSec) return true
    }
    return false
}
