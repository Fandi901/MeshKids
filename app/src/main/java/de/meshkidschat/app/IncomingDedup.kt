package de.meshkidschat.app

/** Wie viele der letzten Nachrichten eines Chats beim Duplikat-Check geprüft werden. */
const val DEDUP_LOOKBACK_PER_TARGET: Int = 50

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
