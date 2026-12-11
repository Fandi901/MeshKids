package de.meshkidschat.app

import de.meshkidschat.app.R

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.media.RingtoneManager
import android.os.Build
import android.util.Log
import android.os.ParcelUuid
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedDeque

enum class DeliveryStatus {
    SENDING,
    DELIVERED,
    FAILED,
    GROUP_SENT,
    GROUP_WAITING_REPEATER,
    GROUP_REPEATER_HEARD,
    ROOM_NOT_LOGGED_IN
}

enum class RoomLoginStatus {
    LOGGING_IN,
    LOGGED_IN,
    FAILED
}

data class RoomLoginInfo(
    val status: RoomLoginStatus,
    val detail: String = ""
)

data class MeshContact(
    val pubKeyPrefixHex: String,
    val pubKeyPrefixBytes: ByteArray,
    val originalName: String,
    val aliasName: String,
    val isAllowedForKid: Boolean = false,
    val nodeType: Int = 1,
    val fullPubKeyHex: String = ""
) {
    val displayName: String
        get() = aliasName.trim().ifBlank { originalName.trim() }
}

data class MeshChannel(
    val index: Int,
    val originalName: String,
    val aliasName: String,
    val regionScope: String = "",
    val isEncryptedPskSet: Boolean = false,
    val isAllowedForKid: Boolean = false
) {
    val displayName: String
        get() = aliasName.trim().ifBlank { originalName.trim() }
}

enum class ChatTargetType {
    CONTACT,
    CHANNEL
}

data class ChatTarget(
    val type: ChatTargetType,
    val id: String,
    val title: String,
    val contact: MeshContact? = null,
    val channel: MeshChannel? = null
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val targetId: String,
    val senderName: String? = null,
    val rawSenderName: String? = null,
    val text: String,
    val isFromMe: Boolean,
    val deliveryStatus: DeliveryStatus = DeliveryStatus.SENDING,
    val expectedAckTags: List<Int> = emptyList(),
    val timestamp: Long = System.currentTimeMillis(),
    /** sender_timestamp (Sekunden) aus der Funknachricht, nur für eingehende Einzel-Nachrichten (Duplikat-Check). */
    val senderTimestampSec: Long? = null
)

@SuppressLint("MissingPermission")
class MeshCoreBleManager(private val context: Context) {

    companion object {
        /** Abstand zwischen den automatischen Sendewiederholungen einer unbestätigten Einzelnachricht (einstellbar im Admin-Bereich). */
        const val DEFAULT_RETRY_INTERVAL_SEC: Int = 30
        const val MIN_RETRY_INTERVAL_SEC: Int = 10
        const val MAX_RETRY_INTERVAL_SEC: Int = 120
        const val MAX_SEND_ATTEMPTS: Int = 3
        /** Sendeversuche für Nachrichten an einen Roomserver. */
        const val MAX_SEND_ATTEMPTS_ROOM: Int = 6
        // Obergrenze für est_timeout aus CODE_SENT, falls das Funkgerät Unsinn meldet
        const val MAX_ESTIMATED_ACK_TIMEOUT_MS: Long = 300_000L
        /** Das Protokoll hat nur 2 Bit für den Versuchszähler (0..3). */
        const val MAX_ATTEMPT_FLAG_VALUE: Int = 3
        const val GROUP_REPEATER_WAIT_MS: Long = 30_000L
        const val CHANNEL_SEND_MIN_SPACING_MS: Long = 2_500L
        const val SCOPE_TO_MSG_GAP_MS: Long = 220L
        const val ORPHAN_RESPONSE_WINDOW_MS: Long = 5000L
        const val CONTACTS_SYNC_MAX_MS: Long = 30000L
        const val ERR_CODE_TABLE_FULL = 3
        const val RECONNECT_INTERVAL_MS: Long = 4_000L
        const val APP_VERSION: String = BuildConfig.VERSION_NAME
        const val MAX_CHANNELS: Int = 32
        /** Sicherheitsgrenze pro Chat (praktisch „alle“ Nachrichten); ältere werden erst darüber verworfen. */
        const val MAX_MESSAGES_PER_TARGET: Int = 5000
        const val CHAT_HISTORY_FILE: String = "chat_history.json"
        const val MAX_TEXT_BYTES: Int = 160

        object MeshCoreCmd {
            const val APP_START: Byte = 0x01
            const val SEND_TXT_MSG: Byte = 0x02
            const val SEND_CHANNEL_TXT_MSG: Byte = 0x03
            const val GET_CONTACTS: Byte = 0x04
            const val GET_DEVICE_TIME: Byte = 0x05
            const val SET_DEVICE_TIME: Byte = 0x06
            const val SEND_SELF_ADVERT: Byte = 0x07
            const val SET_ADVERT_NAME: Byte = 0x08
            const val SYNC_NEXT_MESSAGE: Byte = 0x0A
            const val GET_BATT_AND_STORAGE: Byte = 0x14
            const val SEND_LOGIN: Byte = 0x1A
            const val GET_CHANNEL: Byte = 0x1F
            const val SET_FLOOD_SCOPE: Byte = 0x36
        }

        object MeshCoreResp {
            const val OK: Byte = 0x00
            const val ERR: Byte = 0x01
            const val CONTACT: Byte = 0x03
            const val END_OF_CONTACTS: Byte = 0x04
            const val CODE_SENT: Byte = 0x06
            const val CONTACT_MSG_RECV: Byte = 0x07
            const val NO_MORE_MESSAGES: Byte = 0x0A
            const val CHANNEL_MSG_RECV: Byte = 0x08
            const val CONTACT_MSG_RECV_V3: Byte = 0x10
            const val CHANNEL_MSG_RECV_V3: Byte = 0x11
            const val CHANNEL_INFO: Byte = 0x12
            const val BATT_AND_STORAGE: Byte = 0x0C
            const val SELF_INFO: Byte = 0x05
            const val CURR_TIME: Byte = 0x09
            const val CHANNEL_DATA_RECV: Byte = 0x1B
        }

        /**
         * Gehört die Antwort [resp] zum gerade wartenden Befehl [cmd]? ERR beendet jeden Befehl.
         * Antworten laut Firmware (MyMesh.cpp, handleCmdFrame): je wartendem Befehl genau eine Antwort.
         * GET_CONTACTS wartet nicht (Iterator läuft in der Firmware im loop), seine Antwortfolge
         * CONTACTS_START, CONTACT..., END_OF_CONTACTS gehört deshalb zu keinem Befehl.
         */
        fun isResponseTo(cmd: Byte, resp: Byte): Boolean {
            if (resp == MeshCoreResp.ERR) return true
            return when (cmd) {
                MeshCoreCmd.APP_START -> resp == MeshCoreResp.SELF_INFO
                MeshCoreCmd.SEND_TXT_MSG, MeshCoreCmd.SEND_LOGIN -> resp == MeshCoreResp.CODE_SENT
                MeshCoreCmd.SEND_CHANNEL_TXT_MSG, MeshCoreCmd.SET_DEVICE_TIME, MeshCoreCmd.SEND_SELF_ADVERT,
                MeshCoreCmd.SET_ADVERT_NAME, MeshCoreCmd.SET_FLOOD_SCOPE -> resp == MeshCoreResp.OK
                MeshCoreCmd.GET_DEVICE_TIME -> resp == MeshCoreResp.CURR_TIME
                MeshCoreCmd.SYNC_NEXT_MESSAGE -> resp == MeshCoreResp.NO_MORE_MESSAGES ||
                    resp == MeshCoreResp.CONTACT_MSG_RECV || resp == MeshCoreResp.CONTACT_MSG_RECV_V3 ||
                    resp == MeshCoreResp.CHANNEL_MSG_RECV || resp == MeshCoreResp.CHANNEL_MSG_RECV_V3 ||
                    resp == MeshCoreResp.CHANNEL_DATA_RECV
                MeshCoreCmd.GET_BATT_AND_STORAGE -> resp == MeshCoreResp.BATT_AND_STORAGE
                MeshCoreCmd.GET_CHANNEL -> resp == MeshCoreResp.CHANNEL_INFO
                else -> false
            }
        }

        fun String.takeUtf8Bytes(maxBytes: Int): String {
            if (maxBytes <= 0 || isEmpty()) return ""
            val sb = StringBuilder()
            var bytes = 0
            var i = 0
            while (i < length) {
                val cp = codePointAt(i)
                val n = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
                if (bytes + n > maxBytes) break
                sb.appendCodePoint(cp)
                bytes += n
                i += Character.charCount(cp)
            }
            return sb.toString()
        }

        fun String.utf8ByteLength(): Int = toByteArray(Charsets.UTF_8).size
        val DEFAULT_QUICK_REPLIES: List<String> get() = listOf(
            tr("Hallo!"),
            tr("Bin gut angekommen!"),
            tr("Ich komme jetzt nach Hause"),
            tr("Kannst du mich abholen?")
        )
        val KNOWN_SCOPES: List<String> = listOf(
            "at-ost", "at-sued", "at-west", "at-w", "at-noe", "at-bgld", "at-stmk", "at-ktn",
            "at-ooe", "at-sbg", "at-t", "at-vbg", "at-vie", "at-graz", "at-linz", "at-salzburg",
            "at-innsbruck", "sk", "de-nord", "de-ost", "de-sued", "de-west", "de-mitte", "de-bw",
            "de-by", "de-be", "de-bb", "de-hb", "de-hh", "de-he", "de-mv", "de-ni",
            "de-nw", "de-rp", "de-sl", "de-sn", "de-st", "de-sh", "de-th", "hansemesh",
            "bsmesh", "bremesh", "heidemesh", "isarmesh", "localmesh", "funkmesh", "ffnw", "de-harz",
            "de-solling", "altes-land", "de-bebb", "suedbaden", "nordbaden", "upper-rhine", "rhein-neckar", "bergstrasse",
            "pamina", "allgaeu", "rhein-main", "rheinland", "ruhrgebiet", "niederrhein", "sauerland", "eifel",
            "westerwald", "taunus", "odenwald", "harz", "solling", "saarlorlux", "drielande", "de-hb-bhv",
            "de-mv-hro", "de-ni-aur", "de-ni-dan", "de-ni-fri", "de-ni-goe", "de-ni-h", "de-ni-he", "de-ni-lg",
            "de-ni-nom", "de-ni-sz", "de-ni-ue", "de-ni-whv", "de-ni-wob", "de-ni-wtm", "de-bw-bad", "de-bw-br",
            "de-bw-em", "de-bw-es", "de-bw-fr", "de-bw-ka", "de-bw-loe", "de-bw-og", "de-bw-pf", "de-bw-ra",
            "de-bw-rw", "de-bw-s", "de-bw-sha", "de-bw-str", "de-bw-tut", "de-bw-vs", "de-bw-wt", "de-by-ed",
            "de-by-fr", "de-by-la", "de-by-li", "de-by-mfr", "de-by-mfr-er", "de-by-mfr-erh", "de-by-mfr-fue", "de-by-mfr-n",
            "de-by-mfr-nea", "de-by-mn", "de-by-muc", "de-by-nbay", "de-by-oa", "de-by-oal", "de-by-obay", "de-by-ofr",
            "de-by-ofr-ba", "de-by-ofr-bt", "de-by-ofr-fo", "de-by-opf", "de-by-schw", "de-by-ufr", "de-bb-bar", "de-bb-cb",
            "de-bb-ee", "de-bb-ffo", "de-bb-hvl", "de-bb-lds", "de-bb-los", "de-bb-mol", "de-bb-ohv", "de-bb-opr",
            "de-bb-osl", "de-bb-pm", "de-bb-pr", "de-bb-spn", "de-bb-tf", "de-bb-um", "de-sn-chemnitz", "de-sn-dd",
            "de-sn-dresden", "de-sn-leipzig", "de-sn-vvo", "de-sn-zwickau", "koeln", "bonn", "leverkusen", "frankfurt",
            "hamburg", "berlin", "muenchen", "stuttgart", "bremen", "hannover", "ch-de", "ch-fr",
            "ch-it", "ch-rm", "ch-ag", "ch-ai", "ch-ar", "ch-be", "ch-bl", "ch-bs",
            "ch-ge", "ch-gl", "ch-gr", "ch-ju", "ch-lu", "ch-ne", "ch-nw", "ch-ow",
            "ch-sg", "ch-sh", "ch-so", "ch-sz", "ch-tg", "ch-ti", "ch-ur", "ch-vd",
            "ch-vs", "ch-zg", "ch-zh"
        )

        val SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
        val RX_CHAR_UUID: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
        val TX_CHAR_UUID: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")


        const val BATTERY_POLL_INTERVAL_MS: Long = 60_000L
        const val BATTERY_STALE_TIMEOUT_MS: Long = 180_000L
        const val ROOM_PASSWORD_MAX_BYTES: Int = 15
        /** Übliches Standard-Gastpasswort von MeshCore-Roomservern. */
        const val DEFAULT_ROOM_GUEST_PASSWORD: String = "hello"
        const val ROOM_LOGIN_TIMEOUT_MS: Long = 45_000L
        /** Abstand der Nachfrage nach wartenden Nachrichten, solange ein Roomserver angemeldet ist. */
        const val ROOM_SYNC_POLL_MS: Long = 60_000L
        const val TXT_TYPE_SIGNED_PLAIN: Int = 2
        private const val TAG = "MeshCoreBleManager"

        const val PUSH_SEND_CONFIRMED: Byte = 0x82.toByte()
        const val PUSH_LOGIN_SUCCESS: Byte = 0x85.toByte()
        const val PUSH_LOGIN_FAIL: Byte = 0x86.toByte()
        const val PUSH_MSG_WAITING: Byte = 0x83.toByte()
        const val PUSH_LOG_RX_DATA: Byte = 0x88.toByte()
        const val DEFAULT_WIFI_PORT: Int = 5000
        const val WIFI_CONNECT_TIMEOUT_MS: Int = 4000
        const val WIFI_KEEPALIVE_INTERVAL_MS: Long = 35_000L
        const val WIFI_READ_TIMEOUT_MS: Int = 80_000
        const val WIFI_FRAME_TO_DEVICE: Byte = 0x3C.toByte()   // '<'
        const val WIFI_FRAME_FROM_DEVICE: Byte = 0x3E.toByte() // '>'
        const val WIFI_MAX_FRAME_LEN: Int = 4096
        private const val ATT_DEFAULT_MTU = 23
        private const val ATT_WRITE_HEADER = 3
        // Größter Frame, den die App per BLE schreibt (ca. 173 Byte)
        private const val MAX_BLE_FRAME_LEN = 173
        private const val BLE_SETUP_TIMEOUT_MS = 15_000L
        // Bei laufender PIN-Kopplung (BOND_BONDING) wartet der Setup-Timeout bis zu dieser Gesamtdauer
        private const val BLE_BONDING_TIMEOUT_MS = 60_000L
        // Der Watchdog setzt isConnecting erst nach Setup-Timeout plus Puffer zurück
        private const val BLE_WATCHDOG_RESET_MS = BLE_SETUP_TIMEOUT_MS + 10_000L
        private const val MAX_WRITE_START_FAILURES = 5
    }

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter
    private var bluetoothGatt: BluetoothGatt? = null
    private var rxCharacteristic: BluetoothGattCharacteristic? = null

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val activeSendJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    // Geschätzte ACK-Wartezeit je Direktnachricht laut Funkgerät (est_timeout aus CODE_SENT, ms)
    private val estimatedAckTimeoutMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val pendingGroupEchoes = java.util.concurrent.ConcurrentHashMap<String, PendingGroupEcho>()
    @Volatile
    private var lastChannelTxScheduledAtMs: Long = 0L
    private var reconnectJob: Job? = null
    private var setupTimeoutJob: Job? = null
    @Volatile
    private var negotiatedMtu: Int = ATT_DEFAULT_MTU
    @Volatile
    private var writeStartFailures: Int = 0

    private data class PendingGroupEcho(
        val msgId: String,
        val channelIndex: Int,
        val expectedChannelHash: Int?,
        val text: String,
        val createdAtMs: Long
    )
    private data class QueuedCommand(
        val data: ByteArray,
        val directMsgId: String? = null,
        val expectsDeviceResponse: Boolean = false,
        val channelMsgId: String? = null
    )
    /** Befehl, dessen Antwort nach dem Response-Timeout noch kommen kann (wird dann verbraucht). */
    private data class OrphanedCommand(val cmd: QueuedCommand, val expiresAtMs: Long)

    private val prefs = context.getSharedPreferences("meshkids_prefs", Context.MODE_PRIVATE)

    private val _retryIntervalSec = MutableStateFlow(
        prefs.getInt("send_retry_interval_sec", DEFAULT_RETRY_INTERVAL_SEC)
            .coerceIn(MIN_RETRY_INTERVAL_SEC, MAX_RETRY_INTERVAL_SEC)
    )
    val retryIntervalSec: StateFlow<Int> = _retryIntervalSec

    fun setRetryIntervalSec(seconds: Int) {
        val value = seconds.coerceIn(MIN_RETRY_INTERVAL_SEC, MAX_RETRY_INTERVAL_SEC)
        prefs.edit().putInt("send_retry_interval_sec", value).apply()
        _retryIntervalSec.value = value
    }

    private fun retryIntervalMs(): Long = _retryIntervalSec.value * 1000L

    @Volatile
    private var manualDisconnect: Boolean = prefs.getBoolean("manual_disconnect", false)
    @Volatile
    private var isConnecting = false
    @Volatile
    private var connectAttemptStartedAtMs = 0L

    private val queueLock = Any()
    private val commandQueue = ConcurrentLinkedDeque<QueuedCommand>()
    @Volatile
    private var activeCommand: QueuedCommand? = null
    private val orphanedCommands = ArrayList<OrphanedCommand>()
    @Volatile
    private var contactsSyncStartedAtMs = 0L
    @Volatile
    private var lastWriteRetried: Boolean = false
    @Volatile
    private var isWriting = false
    @Volatile
    private var awaitingWriteCallback = false
    @Volatile
    private var awaitingDeviceResponse = false
    private var writeTimeoutJob: Job? = null
    private var responseTimeoutJob: Job? = null
    private var batteryPollJob: Job? = null

    @Volatile
    private var activeChatTargetId: String? = null

    fun setActiveChatTargetId(targetId: String?) {
        activeChatTargetId = targetId
        if (!targetId.isNullOrBlank()) {
            markTargetRead(targetId)
        }
    }

    fun isManualDisconnect(): Boolean = manualDisconnect

    fun hasSavedConnectionTarget(): Boolean {
        return if (_connectionMode.value == "WIFI") {
            normalizeHostInput(_wifiHostOrDyndns.value).isNotEmpty()
        } else {
            !prefs.getString("saved_mac", null).isNullOrBlank()
        }
    }

    private fun setManualDisconnectPersisted(value: Boolean) {
        manualDisconnect = value
        prefs.edit().putBoolean("manual_disconnect", value).apply()
    }

    private val _connectionState = MutableStateFlow(tr("Getrennt"))
    val connectionState: StateFlow<String> = _connectionState

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected

    private val _roomLogin = MutableStateFlow<Map<String, RoomLoginInfo>>(emptyMap())
    val roomLogin: StateFlow<Map<String, RoomLoginInfo>> = _roomLogin
    private val roomLoginTimeoutJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private var roomSyncJob: Job? = null
    private val roomPostCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val roomDuplicateCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private val _discoveredDevices = MutableStateFlow<List<BluetoothDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<BluetoothDevice>> = _discoveredDevices

    private val _contacts = MutableStateFlow<List<MeshContact>>(loadCachedContacts())
    val contacts: StateFlow<List<MeshContact>> = _contacts

    private fun saveCachedContacts(list: List<MeshContact>) {
        try {
            val arr = JSONArray()
            for (c in list) {
                val obj = JSONObject().apply {
                    put("prefixHex", c.pubKeyPrefixHex)
                    put("prefixBytesHex", c.pubKeyPrefixBytes.joinToString("") { "%02x".format(it) })
                    put("originalName", c.originalName)
                    put("aliasName", c.aliasName)
                    put("isAllowedForKid", c.isAllowedForKid)
                    put("nodeType", c.nodeType)
                    put("fullKey", c.fullPubKeyHex)
                }
                arr.put(obj)
            }
            prefs.edit().putString("cached_contacts_json", arr.toString()).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Kontakte konnten nicht gespeichert werden", e)
        }
    }

    private fun loadCachedContacts(): List<MeshContact> {
        val rawJson = prefs.getString("cached_contacts_json", null) ?: return emptyList()
        val allowedSet = (prefs.getStringSet("allowed_contacts", emptySet()) ?: emptySet()).map { it.lowercase() }.toSet()
        return try {
            val arr = JSONArray(rawJson)
            val result = ArrayList<MeshContact>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val prefixHex = obj.optString("prefixHex", "").lowercase()
                if (prefixHex.length != 12) continue
                val bytesHex = obj.optString("prefixBytesHex", prefixHex)
                val prefixBytes = ByteArray(6) { idx ->
                    val hi = Character.digit(bytesHex.getOrElse(idx * 2) { '0' }, 16)
                    val lo = Character.digit(bytesHex.getOrElse(idx * 2 + 1) { '0' }, 16)
                    (((if (hi >= 0) hi else 0) shl 4) or (if (lo >= 0) lo else 0)).toByte()
                }
                val origName = obj.optString("originalName", "Node $prefixHex")
                val savedAlias = prefs.getString("contact_alias_$prefixHex", null)
                    ?: obj.optString("aliasName", "")
                val isAllowed = allowedSet.contains(prefixHex) || obj.optBoolean("isAllowedForKid", false)
                val nodeType = obj.optInt("nodeType", 1)
                if (nodeType != 2) {
                    result.add(
                        MeshContact(
                            prefixHex, prefixBytes, origName, savedAlias, isAllowed, nodeType,
                            fullPubKeyHex = obj.optString("fullKey", "").lowercase()
                        )
                    )
                }
            }
            result
        } catch (e: Exception) {
            Log.w(TAG, "Kontakt-Cache nicht lesbar, starte mit leerer Liste", e)
            emptyList()
        }
    }

    private val _manualGroupAliases = MutableStateFlow<Map<String, String>>(loadManualGroupAliases())
    val manualGroupAliases: StateFlow<Map<String, String>> = _manualGroupAliases

    private val _channels = MutableStateFlow<List<MeshChannel>>(loadCachedDeviceChannels())
    val channels: StateFlow<List<MeshChannel>> = _channels

    private val persistPending = java.util.concurrent.atomic.AtomicBoolean(false)
    private val persistLock = Any()
    private val _messages = MutableStateFlow<List<ChatMessage>>(loadPersistedMessages())
    val messages: StateFlow<List<ChatMessage>> = _messages

    private val _quickReplies = MutableStateFlow<List<String>>(loadQuickReplies())
    val quickReplies: StateFlow<List<String>> = _quickReplies

    private val _unreadTargetIds = MutableStateFlow<Set<String>>(loadPersistedUnreadTargetIds())
    val unreadTargetIds: StateFlow<Set<String>> = _unreadTargetIds

    private val _incomingAlertCounter = MutableStateFlow(0L)
    val incomingAlertCounter: StateFlow<Long> = _incomingAlertCounter

    private val _connectionMode = MutableStateFlow(prefs.getString("connection_mode", "BLE") ?: "BLE")
    val connectionMode: StateFlow<String> = _connectionMode

    private val _wifiHostOrDyndns = MutableStateFlow(prefs.getString("wifi_host_or_dyndns", "") ?: "")
    val wifiHostOrDyndns: StateFlow<String> = _wifiHostOrDyndns

    private val _wifiPort = MutableStateFlow(prefs.getInt("wifi_port", DEFAULT_WIFI_PORT).takeIf { it in 1..65535 } ?: DEFAULT_WIFI_PORT)
    val wifiPort: StateFlow<Int> = _wifiPort

    private val _deviceNodeName = MutableStateFlow(prefs.getString("device_node_name", "") ?: "")
    val deviceNodeName: StateFlow<String> = _deviceNodeName

    private val _deviceBatteryPercent = MutableStateFlow<Int?>(null)
    val deviceBatteryPercent: StateFlow<Int?> = _deviceBatteryPercent

    private val _deviceBatteryMilliVolts = MutableStateFlow<Int?>(null)
    val deviceBatteryMilliVolts: StateFlow<Int?> = _deviceBatteryMilliVolts

    private val _deviceBatteryUpdatedAtMs = MutableStateFlow<Long?>(null)
    val deviceBatteryUpdatedAtMs: StateFlow<Long?> = _deviceBatteryUpdatedAtMs

    private var wifiSocket: java.net.Socket? = null
    private var wifiOut: java.io.OutputStream? = null
    private var wifiReaderJob: Job? = null
    private var wifiKeepaliveJob: Job? = null
    private var wifiConnecting: Boolean = false
    @Volatile
    private var lastWifiRxAtMs: Long = 0L

    private var activeMediaPlayer: MediaPlayer? = null

    private val btStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (_connectionMode.value != "BLE") return
            if (intent?.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                if (state == BluetoothAdapter.STATE_ON && !manualDisconnect) {
                    isConnecting = false
                    scheduleReconnect(immediate = true)
                } else if (state == BluetoothAdapter.STATE_OFF) {
                    _isConnected.value = false
                    isConnecting = false
                    _connectionState.value = tr("Bluetooth aus – warte...")
                }
            }
        }
    }

    init {
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(btStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(btStateReceiver, filter)
        }
        startReconnectWatchdog()
        scope.launch {
            _isConnected.collect { connected ->
                if (!connected) resetRoomLoginState()
            }
        }
    }

    private fun loadQuickReplies(): List<String> {
        val rawJson = prefs.getString("quick_replies_json", null)
        if (rawJson.isNullOrBlank()) return DEFAULT_QUICK_REPLIES
        return try {
            val arr = JSONArray(rawJson)
            val list = (0 until arr.length()).mapNotNull { idx ->
                val item = sanitizeText(arr.optString(idx, "")).take(60)
                if (item.isNotBlank()) item else null
            }
            if (list.isNotEmpty()) list else DEFAULT_QUICK_REPLIES
        } catch (e: Exception) {
            Log.w(TAG, "Schnellantworten nicht lesbar, nutze Standardwerte", e)
            DEFAULT_QUICK_REPLIES
        }
    }

    /** Nach einem Sprachwechsel: nicht angepasste Standard-Schnelltexte in der neuen Sprache anzeigen. */
    fun onLanguageChanged() {
        if (!prefs.contains("quick_replies_json")) {
            _quickReplies.value = DEFAULT_QUICK_REPLIES
        }
    }

    fun setQuickReplies(updatedReplies: List<String>) {
        val cleaned = updatedReplies
            .map { sanitizeText(it).take(60) }
            .filter { it.isNotBlank() }
            .ifEmpty { DEFAULT_QUICK_REPLIES }
        val arr = JSONArray()
        cleaned.forEach { arr.put(it) }
        prefs.edit().putString("quick_replies_json", arr.toString()).apply()
        _quickReplies.value = cleaned
    }

    private fun trimMessages(rawList: List<ChatMessage>): List<ChatMessage> {
        val countsByTarget = mutableMapOf<String, Int>()
        val keptReversed = ArrayList<ChatMessage>(rawList.size)
        for (i in rawList.indices.reversed()) {
            val msg = rawList[i]
            val currentCount = countsByTarget[msg.targetId] ?: 0
            if (currentCount < MAX_MESSAGES_PER_TARGET) {
                countsByTarget[msg.targetId] = currentCount + 1
                keptReversed.add(msg)
            }
        }
        return keptReversed.asReversed()
    }

    private fun updateMessages(transform: (List<ChatMessage>) -> List<ChatMessage>) {
        _messages.update { current ->
            trimMessages(transform(current))
        }
        schedulePersistMessages()
    }

    /** Fasst viele Änderungen zusammen und schreibt höchstens alle 0,5 s (im Hintergrund). */
    private fun schedulePersistMessages() {
        if (!persistPending.compareAndSet(false, true)) return
        scope.launch {
            delay(500)
            persistPending.set(false)
            persistCurrentMessages()
        }
    }

    /** Schreibt den Chatverlauf sofort (z. B. beim Beenden des Dienstes). */
    fun flushMessagesToDisk() {
        persistCurrentMessages()
    }

    /**
     * Schreibt den aktuellen Verlauf. Der Stand wird erst unter dem Lock gelesen, damit ein
     * langsamerer Schreibvorgang mit älterem Stand keinen neueren überschreibt.
     */
    private fun persistCurrentMessages() {
        try {
            synchronized(persistLock) {
                writeTextAtomically(dataFile(CHAT_HISTORY_FILE), messagesToJson(_messages.value))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Chatverlauf konnte nicht gespeichert werden", e)
        }
    }

    private fun dataFile(name: String): java.io.File = java.io.File(context.filesDir, name)

    private fun writeTextAtomically(file: java.io.File, text: String) {
        val tmp = java.io.File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun persistMessagesNow(list: List<ChatMessage>) {
        try {
            val json = messagesToJson(list)
            synchronized(persistLock) {
                writeTextAtomically(dataFile(CHAT_HISTORY_FILE), json)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Chatverlauf konnte nicht gespeichert werden", e)
        }
    }

    private fun messagesToJson(list: List<ChatMessage>): String {
        val arr = JSONArray()
        for (msg in list) {
            val ackArr = JSONArray()
            for (tag in msg.expectedAckTags) {
                ackArr.put(tag)
            }
            val obj = JSONObject().apply {
                put("id", msg.id)
                put("targetId", msg.targetId)
                put("senderName", msg.senderName ?: JSONObject.NULL)
                put("rawSenderName", msg.rawSenderName ?: JSONObject.NULL)
                put("text", msg.text)
                put("isFromMe", msg.isFromMe)
                put("deliveryStatus", msg.deliveryStatus.name)
                put("expectedAckTags", ackArr)
                put("timestamp", msg.timestamp)
                if (msg.senderTimestampSec != null) put("senderTimestampSec", msg.senderTimestampSec)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun loadPersistedMessages(): List<ChatMessage> {
        val file = dataFile(CHAT_HISTORY_FILE)
        if (file.exists()) {
            return try {
                val parsed = parseMessagesJson(file.readText(Charsets.UTF_8))
                if (parsed.isEmpty() && file.length() > 4) {
                    // Datei ist nicht leer, ließ sich aber nicht lesen: Kopie aufheben statt später zu überschreiben
                    file.copyTo(dataFile("chat_history.bak"), overwrite = true)
                }
                parsed
            } catch (e: Exception) {
                Log.w(TAG, "Chatverlauf-Datei nicht lesbar", e)
                emptyList()
            }
        }
        // Übernahme aus der früheren Speicherung in den Preferences
        val legacy = prefs.getString("chat_history_json", null) ?: return emptyList()
        val parsed = parseMessagesJson(legacy)
        persistMessagesNow(parsed)
        prefs.edit().remove("chat_history_json").apply()
        return parsed
    }

    private fun parseMessagesJson(rawJson: String): List<ChatMessage> {
        return try {
            val arr = JSONArray(rawJson)
            val parsed = ArrayList<ChatMessage>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", UUID.randomUUID().toString())
                val targetId = obj.optString("targetId", "")
                val text = obj.optString("text", "")
                if (targetId.isBlank() || text.isBlank()) continue
                val senderName = if (obj.isNull("senderName")) null else obj.optString("senderName", "").ifBlank { null }
                val rawSenderName = if (obj.isNull("rawSenderName")) null else obj.optString("rawSenderName", "").ifBlank { null }
                val isFromMe = obj.optBoolean("isFromMe", false)
                val statusName = obj.optString("deliveryStatus", DeliveryStatus.DELIVERED.name)
                val status = try {
                    DeliveryStatus.valueOf(statusName)
                } catch (e: Exception) {
                    Log.w(TAG, "Ungültiger gespeicherter Zustellstatus, nutze DELIVERED", e)
                    DeliveryStatus.DELIVERED
                }
                val normalizedStatus = when (status) {
                    DeliveryStatus.SENDING -> DeliveryStatus.FAILED
                    DeliveryStatus.GROUP_WAITING_REPEATER -> DeliveryStatus.GROUP_SENT
                    else -> status
                }
                val ackTags = ArrayList<Int>()
                val ackArr = obj.optJSONArray("expectedAckTags")
                if (ackArr != null) {
                    for (k in 0 until ackArr.length()) {
                        val t = ackArr.optInt(k, 0)
                        if (t != 0 && !ackTags.contains(t)) ackTags.add(t)
                    }
                } else if (!obj.isNull("expectedAckTag")) {
                    val legacyTag = obj.optInt("expectedAckTag", 0)
                    if (legacyTag != 0) ackTags.add(legacyTag)
                }
                val timestamp = obj.optLong("timestamp", System.currentTimeMillis())
                val senderTimestampSec = if (obj.has("senderTimestampSec") && !obj.isNull("senderTimestampSec")) obj.optLong("senderTimestampSec") else null
                parsed.add(
                    ChatMessage(
                        id = id,
                        targetId = targetId,
                        senderName = senderName,
                        rawSenderName = rawSenderName,
                        text = text,
                        isFromMe = isFromMe,
                        deliveryStatus = normalizedStatus,
                        expectedAckTags = ackTags,
                        timestamp = timestamp,
                        senderTimestampSec = senderTimestampSec
                    )
                )
            }
            val countsByTarget = mutableMapOf<String, Int>()
            val keptReversed = ArrayList<ChatMessage>(parsed.size)
            for (i in parsed.indices.reversed()) {
                val msg = parsed[i]
                val currentCount = countsByTarget[msg.targetId] ?: 0
                if (currentCount < MAX_MESSAGES_PER_TARGET) {
                    countsByTarget[msg.targetId] = currentCount + 1
                    keptReversed.add(msg)
                }
            }
            keptReversed.asReversed()
        } catch (e: Exception) {
            Log.w(TAG, "Chatverlauf nicht lesbar, starte mit leerem Verlauf", e)
            emptyList()
        }
    }

    private fun loadCachedDeviceChannels(): List<MeshChannel> {
        val allowedSet = prefs.getStringSet("allowed_channels", emptySet()) ?: emptySet()
        return (0 until MAX_CHANNELS).mapNotNull { idx ->
            val rawDeviceName = prefs.getString("device_channel_name_$idx", null)
            val deviceName = rawDeviceName?.let { sanitizeChannelName(it) }
            if (deviceName.isNullOrBlank()) {
                null
            } else {
                val savedAlias = prefs.getString("channel_alias_$idx", "") ?: ""
                val savedScope = prefs.getString("channel_scope_$idx", "") ?: ""
                val hasPsk = prefs.getBoolean("device_channel_has_psk_$idx", false)
                MeshChannel(
                    index = idx,
                    originalName = deviceName,
                    aliasName = savedAlias,
                    regionScope = savedScope,
                    isEncryptedPskSet = hasPsk,
                    isAllowedForKid = allowedSet.contains(idx.toString())
                )
            }
        }
    }

    private fun sanitizeChannelName(input: String): String {
        val beforeNull = input.substringBefore('\u0000')
        val sb = StringBuilder(beforeNull.length)
        var i = 0
        while (i < beforeNull.length) {
            val cp = beforeNull.codePointAt(i)
            val charCount = Character.charCount(cp)
            val isControl = Character.isISOControl(cp)
            val isReplacement = cp == 0xFFFD
            val isPrivateUse = (cp in 0xE000..0xF8FF) || (cp in 0xF0000..0xFFFFD) || (cp in 0x100000..0x10FFFD)
            val isSymbolOrOther = when (Character.getType(cp)) {
                Character.CONTROL.toInt(),
                Character.FORMAT.toInt(),
                Character.PRIVATE_USE.toInt(),
                Character.SURROGATE.toInt(),
                Character.UNASSIGNED.toInt(),
                Character.OTHER_SYMBOL.toInt() -> true
                else -> false
            }
            if (!isControl && !isReplacement && !isPrivateUse && !isSymbolOrOther) {
                sb.appendCodePoint(cp)
            }
            i += charCount
        }
        val cleanedBasic = sb.toString().replace(Regex("\\s+"), " ").trim()
        val hasLeadingHash = cleanedBasic.startsWith("#")
        val withoutLeadingHash = cleanedBasic.removePrefix("#").trim()

        val markerCut = withoutLeadingHash
            .replace(Regex("""\)[A-Za-z0-9%\[_~^}!\?=\+/\$\*@#].*$"""), "")
            .replace(Regex("""yLn=[a-zA-Z0-9=+!?/\)_\[\]~^}\$-]*$"""), "")
            .replace(Regex("""[)=!?%\[_~^}\+/\$\*@#].*$"""), "")
            .trim()

        val allowedOnly = markerCut
            .filter { ch ->
                ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == ' '
            }
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(24)

        if (allowedOnly.isEmpty()) return ""
        return if (hasLeadingHash) "#$allowedOnly" else allowedOnly
    }

    private val _lastReadTimestamps = MutableStateFlow<Map<String, Long>>(loadLastReadTimestamps())
    val lastReadTimestamps: StateFlow<Map<String, Long>> = _lastReadTimestamps

    private fun loadLastReadTimestamps(): Map<String, Long> {
        val raw = prefs.getString("last_read_timestamps_json", null) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val map = LinkedHashMap<String, Long>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.optLong(k, 0L)
            }
            map
        } catch (e: Exception) {
            Log.w(TAG, "Lesezeitstempel nicht lesbar, starte ohne", e)
            emptyMap()
        }
    }

    private fun saveLastReadTimestamps(map: Map<String, Long>) {
        try {
            val obj = JSONObject()
            for ((k, v) in map) {
                obj.put(k, v)
            }
            prefs.edit().putString("last_read_timestamps_json", obj.toString()).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Lesezeitstempel konnten nicht gespeichert werden", e)
        }
    }

    private fun loadPersistedUnreadTargetIds(): Set<String> {
        return prefs.getStringSet("unread_target_ids", emptySet())?.toSet() ?: emptySet()
    }

    private fun saveUnreadTargetIds(set: Set<String>) {
        prefs.edit().putStringSet("unread_target_ids", set.toSet()).apply()
    }

    fun markTargetRead(targetId: String) {
        val latestMsgTs = _messages.value
            .filter { it.targetId == targetId }
            .maxOfOrNull { it.timestamp } ?: System.currentTimeMillis()
        val nowReadTs = maxOf(System.currentTimeMillis(), latestMsgTs)
        val updatedTsMap = LinkedHashMap(_lastReadTimestamps.value)
        updatedTsMap[targetId] = nowReadTs
        saveLastReadTimestamps(updatedTsMap)
        _lastReadTimestamps.value = updatedTsMap

        if (_unreadTargetIds.value.contains(targetId)) {
            val updated = _unreadTargetIds.value - targetId
            saveUnreadTargetIds(updated)
            _unreadTargetIds.value = updated
        }
    }

    private var nextIncomingNotificationId: Int = 2000

    private fun removeUnreadTargetId(targetId: String) {
        if (_unreadTargetIds.value.contains(targetId)) {
            val updated = _unreadTargetIds.value - targetId
            saveUnreadTargetIds(updated)
            _unreadTargetIds.value = updated
        }
    }

    private fun clearAllUnreadTargetIds() {
        if (_unreadTargetIds.value.isNotEmpty()) {
            saveUnreadTargetIds(emptySet())
            _unreadTargetIds.value = emptySet()
        }
    }

    private fun markTargetUnreadAndPlaySound(targetId: String, notificationTitle: String = "", notificationBody: String = "") {
        if (activeChatTargetId == targetId) {
            markTargetRead(targetId)
            return
        }
        val updated = _unreadTargetIds.value + targetId
        saveUnreadTargetIds(updated)
        _unreadTargetIds.value = updated
        _incomingAlertCounter.value = _incomingAlertCounter.value + 1L
        val shown = if (notificationBody.isNotBlank()) {
            showIncomingMessageNotification(targetId, notificationTitle, notificationBody)
        } else {
            false
        }
        if (!shown) {
            playNewMessageNotificationSound()
        }
    }

    private fun ensureIncomingMessagesChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channelId = "meshkids_incoming_messages"
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(channelId) == null) {
                val channel = NotificationChannel(
                    channelId,
                    tr("Neue Nachrichten"),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = tr("Benachrichtigungen bei neuen Chat-Nachrichten")
                    enableVibration(true)
                    setShowBadge(true)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun showIncomingMessageNotification(targetId: String, senderTitle: String, messageText: String): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return try {
            ensureIncomingMessagesChannel()
            val channelId = "meshkids_incoming_messages"
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("open_target_id", targetId)
            }
            val requestCode = (targetId.hashCode() and 0x7FFFFFFF)
            val pendingIntent = PendingIntent.getActivity(
                context,
                requestCode,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val title = senderTitle.ifBlank { tr("Neue Nachricht") }
            val notifId = 2000 + ((targetId.hashCode() and 0x0FFF))
            nextIncomingNotificationId = notifId

            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(messageText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(messageText))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()

            NotificationManagerCompat.from(context).notify(notifId, notification)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Benachrichtigung konnte nicht angezeigt werden", e)
            false
        }
    }

    private fun playNewMessageNotificationSound() {
        scope.launch(Dispatchers.Main) {
            try {
                activeMediaPlayer?.stop()
                activeMediaPlayer?.release()
                activeMediaPlayer = null

                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    ?: return@launch

                val mp = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(context.applicationContext, uri)
                    setOnCompletionListener { player ->
                        try {
                            player.release()
                        } catch (e: Exception) {
                            Log.d(TAG, "MediaPlayer.release fehlgeschlagen", e)
                        }
                        if (activeMediaPlayer === player) {
                            activeMediaPlayer = null
                        }
                    }
                    prepare()
                    start()
                }
                activeMediaPlayer = mp
            } catch (e: Exception) {
                Log.w(TAG, "Benachrichtigungston per MediaPlayer fehlgeschlagen, nutze Ringtone-Fallback", e)
                try {
                    val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return@launch
                    RingtoneManager.getRingtone(context.applicationContext, uri)?.play()
                } catch (e: Exception) {
                    Log.w(TAG, "Ringtone-Fallback fehlgeschlagen", e)
                }
            }
        }
    }

    private fun normalizeHostInput(rawInput: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""
        val withoutScheme = trimmed.replace(Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://"), "")
        val hostPart = withoutScheme.substringBefore("/").substringBefore("?").substringBefore("#").trim()
        if (hostPart.startsWith("[") && hostPart.contains("]")) {
            return hostPart.substringAfter("[").substringBefore("]").trim()
        }
        val colonCount = hostPart.count { it == ':' }
        return if (colonCount == 1) {
            hostPart.substringBefore(":").trim()
        } else {
            hostPart
        }
    }

    fun updateWifiEndpoint(hostOrDyndns: String, port: Int, connectNow: Boolean = false) {
        val cleanInput = hostOrDyndns.trim()
        val safePort = if (port in 1..65535) port else DEFAULT_WIFI_PORT
        prefs.edit()
            .putString("wifi_host_or_dyndns", cleanInput)
            .putInt("wifi_port", safePort)
            .apply()
        _wifiHostOrDyndns.value = cleanInput
        _wifiPort.value = safePort

        if (_connectionMode.value == "WIFI" && connectNow) {
            setManualDisconnectPersisted(false)
            connectWifi(cleanInput, safePort)
        }
    }

    fun setConnectionMode(mode: String, connectNow: Boolean = true) {
        val normalizedMode = if (mode.equals("WIFI", ignoreCase = true) || mode.equals("WLAN", ignoreCase = true)) "WIFI" else "BLE"
        prefs.edit().putString("connection_mode", normalizedMode).apply()
        _connectionMode.value = normalizedMode
        if (connectNow) {
            setManualDisconnectPersisted(false)
        }

        if (normalizedMode == "WIFI") {
            _isConnected.value = false
            disconnectBleQuietly()
            if (connectNow) {
                MeshCoreForegroundService.startService(context)
                connectWifi(_wifiHostOrDyndns.value, _wifiPort.value)
            }
        } else {
            _isConnected.value = false
            disconnectWifiQuietly(cancelReaderJob = true)
            if (connectNow) {
                MeshCoreForegroundService.startService(context)
                autoConnectIfSaved()
            }
        }
    }

    fun disconnect() {
        setManualDisconnectPersisted(true)
        isConnecting = false
        _isConnected.value = false
        _deviceBatteryPercent.value = null
        _deviceBatteryMilliVolts.value = null
        _deviceBatteryUpdatedAtMs.value = null
        batteryPollJob?.cancel()
        batteryPollJob = null
        resetCommandQueueState(clearQueue = true)
        disconnectBleQuietly()
        disconnectWifiQuietly(cancelReaderJob = true)
        _connectionState.value = tr("Getrennt")
        MeshCoreForegroundService.stopService(context)
    }

    private val setupTimeoutLock = Any()

    private fun cancelSetupTimeout() {
        synchronized(setupTimeoutLock) {
            setupTimeoutJob?.cancel()
            setupTimeoutJob = null
        }
    }

    private fun isBonding(gatt: BluetoothGatt?): Boolean {
        return try {
            gatt?.device?.bondState == BluetoothDevice.BOND_BONDING
        } catch (e: SecurityException) {
            Log.d(TAG, "bondState nicht lesbar", e)
            false
        }
    }

    // Hängt der Verbindungsaufbau (kein onMtuChanged, onServicesDiscovered oder onDescriptorWrite), trennen wir,
    // damit der Reconnect-Watchdog neu verbindet.
    private fun startSetupTimeout(gatt: BluetoothGatt) {
        synchronized(setupTimeoutLock) {
        setupTimeoutJob?.cancel()
        setupTimeoutJob = scope.launch {
            delay(BLE_SETUP_TIMEOUT_MS)
            // Während der PIN-Kopplung nicht abbrechen, sonst verschwindet der Kopplungsdialog
            var waited = BLE_SETUP_TIMEOUT_MS
            while (isBonding(gatt) && waited < BLE_BONDING_TIMEOUT_MS) {
                delay(1_000L)
                waited += 1_000L
            }
            if (bluetoothGatt == gatt && !_isConnected.value) {
                Log.w(TAG, "BLE-Aufbau Timeout nach $BLE_SETUP_TIMEOUT_MS ms, trenne zum Neuverbinden")
                try { gatt.disconnect() } catch (e: Exception) { Log.w(TAG, "gatt.disconnect nach Setup-Timeout fehlgeschlagen", e) }
            }
        }
        }
    }

    private fun resetCommandQueueState(clearQueue: Boolean) {
        synchronized(queueLock) {
            writeTimeoutJob?.cancel()
            writeTimeoutJob = null
            responseTimeoutJob?.cancel()
            responseTimeoutJob = null
            isWriting = false
            awaitingWriteCallback = false
            awaitingDeviceResponse = false
            activeCommand = null
            lastWriteRetried = false
            orphanedCommands.clear()
            contactsSyncStartedAtMs = 0L
            if (clearQueue) {
                commandQueue.clear()
            }
        }
    }

    private fun disconnectBleQuietly() {
        try {
            stopScan()
            bluetoothGatt?.disconnect()
            bluetoothGatt?.close()
        } catch (e: Exception) {
            Log.w(TAG, "BLE-GATT close fehlgeschlagen", e)
        }
        bluetoothGatt = null
        rxCharacteristic = null
        isConnecting = false
        resetCommandQueueState(clearQueue = true)
    }

    private fun closeWifiSocketAndStreams() {
        try {
            wifiOut?.close()
        } catch (e: Exception) {
            Log.w(TAG, "WLAN-Ausgabestream close fehlgeschlagen", e)
        }
        try {
            wifiSocket?.close()
        } catch (e: Exception) {
            Log.w(TAG, "WLAN-Socket close fehlgeschlagen", e)
        }
        wifiOut = null
        wifiSocket = null
        wifiConnecting = false
        resetCommandQueueState(clearQueue = true)
    }

    private fun disconnectWifiQuietly(cancelReaderJob: Boolean = false) {
        wifiKeepaliveJob?.cancel()
        wifiKeepaliveJob = null
        if (cancelReaderJob) {
            wifiReaderJob?.cancel()
            wifiReaderJob = null
        }
        closeWifiSocketAndStreams()
    }

    private fun startWifiKeepalive(socket: java.net.Socket) {
        wifiKeepaliveJob?.cancel()
        wifiKeepaliveJob = scope.launch {
            while (isActive && !socket.isClosed && socket.isConnected && _isConnected.value) {
                delay(WIFI_KEEPALIVE_INTERVAL_MS)
                if (!isActive || socket.isClosed || !socket.isConnected || !_isConnected.value) break
                val silenceMs = System.currentTimeMillis() - lastWifiRxAtMs
                if (silenceMs > WIFI_READ_TIMEOUT_MS.toLong()) {
                    closeWifiSocketAndStreams()
                    break
                }
                // GET statt SET: die Firmware lehnt eine kleinere Zeit mit ERR ab, Uhrstellen ist unerwünscht
                enqueueCommand(byteArrayOf(MeshCoreCmd.GET_DEVICE_TIME), expectsDeviceResponse = true)
            }
        }
    }

    fun connectWifi(hostOrDyndns: String = _wifiHostOrDyndns.value, port: Int = _wifiPort.value) {
        val targetHost = normalizeHostInput(hostOrDyndns)
        val safePort = if (port in 1..65535) port else DEFAULT_WIFI_PORT
        if (targetHost.isEmpty()) {
            _isConnected.value = false
            _connectionState.value = tr("WLAN: IP-Adresse oder Hostname fehlt")
            return
        }
        if (wifiConnecting) return

        setManualDisconnectPersisted(false)
        MeshCoreForegroundService.startService(context)
        disconnectWifiQuietly(cancelReaderJob = true)
        wifiConnecting = true
        _isConnected.value = false
        _connectionState.value = tr("WLAN verbinde ({0}:{1})...", targetHost, safePort)

        wifiReaderJob = scope.launch {
            var socket: java.net.Socket? = null
            try {
                val newSocket = java.net.Socket()
                wifiSocket = newSocket
                socket = newSocket
                val address = java.net.InetSocketAddress(targetHost, safePort)
                newSocket.connect(address, WIFI_CONNECT_TIMEOUT_MS)
                newSocket.keepAlive = true
                newSocket.soTimeout = WIFI_READ_TIMEOUT_MS
                newSocket.tcpNoDelay = true

                val outStream = newSocket.getOutputStream()
                val inStream = newSocket.getInputStream()

                wifiSocket = newSocket
                wifiOut = outStream
                wifiConnecting = false
                lastWifiRxAtMs = System.currentTimeMillis()
                _isConnected.value = true
                _connectionState.value = tr("WLAN verbunden ({0}:{1})", targetHost, safePort)
                initializeMeshCoreSession()
                startWifiKeepalive(newSocket)

                val rxBuffer = java.io.ByteArrayOutputStream()
                val readChunk = ByteArray(1024)
                while (isActive && !newSocket.isClosed && newSocket.isConnected) {
                    val readCount = try {
                        inStream.read(readChunk)
                    } catch (e: java.net.SocketTimeoutException) {
                        Log.d(TAG, "WLAN-Lesen: Timeout", e)
                        -1
                    } catch (e: java.net.SocketException) {
                        Log.w(TAG, "WLAN-Lesen: Socketfehler, Verbindung wird beendet", e)
                        -1
                    } catch (e: java.io.IOException) {
                        Log.w(TAG, "WLAN-Lesen: IO-Fehler, Verbindung wird beendet", e)
                        -1
                    }
                    if (readCount <= 0) {
                        break
                    }
                    lastWifiRxAtMs = System.currentTimeMillis()
                    rxBuffer.write(readChunk, 0, readCount)

                    // Parse MeshCore TCP frames: '>' (0x3E) + uint16 LE length + payload
                    val accumulated = rxBuffer.toByteArray()
                    var offset = 0
                    while (offset < accumulated.size) {
                        while (offset < accumulated.size && accumulated[offset] != WIFI_FRAME_FROM_DEVICE) {
                            offset++
                        }
                        if (offset + 3 > accumulated.size) {
                            break
                        }
                        val payloadLen = (accumulated[offset + 1].toInt() and 0xFF) or
                            ((accumulated[offset + 2].toInt() and 0xFF) shl 8)
                        if (payloadLen <= 0 || payloadLen > WIFI_MAX_FRAME_LEN) {
                            offset++
                            continue
                        }
                        if (offset + 3 + payloadLen > accumulated.size) {
                            break
                        }
                        val payload = accumulated.copyOfRange(offset + 3, offset + 3 + payloadLen)
                        offset += 3 + payloadLen
                        handleIncomingFrame(payload)
                    }
                    if (offset > 0) {
                        rxBuffer.reset()
                        if (offset < accumulated.size) {
                            rxBuffer.write(accumulated, offset, accumulated.size - offset)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "WLAN-Verbindung/Empfangsschleife abgebrochen", e)
            } finally {
                val wasManual = manualDisconnect
                wifiKeepaliveJob?.cancel()
                wifiKeepaliveJob = null
                try {
                    socket?.close()
                } catch (e: Exception) {
                    Log.d(TAG, "WLAN-Socket close im finally fehlgeschlagen", e)
                }
                if (wifiSocket === socket || socket == null) {
                    closeWifiSocketAndStreams()
                }
                if (_connectionMode.value == "WIFI") {
                    _isConnected.value = false
                    _connectionState.value = if (wasManual) tr("Getrennt") else tr("WLAN getrennt – verbinde neu...")
                }
            }
        }
    }

    fun autoConnectIfSaved() {
        if (manualDisconnect) return
        if (_connectionMode.value == "WIFI") {
            val host = normalizeHostInput(_wifiHostOrDyndns.value)
            if (host.isNotEmpty() && !_isConnected.value && !wifiConnecting) {
                connectWifi(_wifiHostOrDyndns.value, _wifiPort.value)
            }
            return
        }
        val savedAddress = prefs.getString("saved_mac", null) ?: return
        if (_isConnected.value && bluetoothGatt != null) return
        scheduleReconnect(immediate = true)
    }

    fun scheduleReconnect(immediate: Boolean = false) {
        if (manualDisconnect) return
        if (prefs.getString("saved_mac", null) == null) return
        if (immediate && !_isConnected.value) {
            isConnecting = false
            scope.launch { attemptReconnectOnce() }
        }
        startReconnectWatchdog()
    }

    private fun startReconnectWatchdog() {
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            while (isActive) {
                delay(RECONNECT_INTERVAL_MS)
                if (manualDisconnect) continue
                if (_connectionMode.value == "WIFI") {
                    val host = normalizeHostInput(_wifiHostOrDyndns.value)
                    if (host.isNotEmpty() && !_isConnected.value && !wifiConnecting) {
                        connectWifi(_wifiHostOrDyndns.value, _wifiPort.value)
                    }
                    continue
                }
                val savedAddress = prefs.getString("saved_mac", null) ?: continue
                if (_isConnected.value) {
                    isConnecting = false
                    continue
                }
                if (isConnecting && (System.currentTimeMillis() - connectAttemptStartedAtMs) > BLE_WATCHDOG_RESET_MS && !isBonding(bluetoothGatt)) {
                    isConnecting = false
                }
                if (!isConnecting) {
                    attemptReconnectOnce(savedAddress)
                }
            }
        }
    }

    private suspend fun attemptReconnectOnce(addressOverride: String? = null) {
        if (_connectionMode.value != "BLE") return
        if (manualDisconnect || _isConnected.value || isConnecting) return
        val savedAddress = addressOverride ?: prefs.getString("saved_mac", null) ?: return
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled) {
            _connectionState.value = tr("Bluetooth aus – warte...")
            return
        }

        isConnecting = true
        connectAttemptStartedAtMs = System.currentTimeMillis()
        _connectionState.value = tr("Verbinde automatisch neu...")
        try {
            val device = adapter.getRemoteDevice(savedAddress)
            withContext(Dispatchers.Main) {
                try {
                    bluetoothGatt?.close()
                } catch (e: Exception) {
                    Log.d(TAG, "GATT close vor Reconnect fehlgeschlagen", e)
                }
                bluetoothGatt = null
                rxCharacteristic = null
                isWriting = false
                bluetoothGatt = device.connectGatt(
                    context,
                    false,
                    gattCallback,
                    BluetoothDevice.TRANSPORT_LE
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Automatischer BLE-Reconnect fehlgeschlagen", e)
            isConnecting = false
        }
    }

    val appContext: Context
        get() = context.applicationContext

    fun startScan(): Boolean {
        val adapter = bluetoothAdapter
        if (adapter == null) {
            _connectionState.value = tr("Kein Bluetooth-Adapter gefunden")
            return false
        }
        if (!adapter.isEnabled) {
            _connectionState.value = tr("Bitte Bluetooth einschalten")
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val hasScan = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.BLUETOOTH_SCAN
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!hasScan) {
                _connectionState.value = tr("Berechtigung 'Geräte in der Nähe' fehlt")
                return false
            }
        }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            _connectionState.value = tr("BLE-Scanner nicht verfügbar")
            return false
        }

        _discoveredDevices.value = emptyList()
        stopScanQuietly(scanner)

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
                    setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                }
            }
            .build()

        val uuidFilter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE_UUID)).build()
        try {
            scanner.startScan(listOf(uuidFilter), settings, scanCallback)
        } catch (e: SecurityException) {
            Log.w(TAG, "BLE-Scan: Berechtigung fehlt", e)
            _connectionState.value = tr("BLE-Scan durch Berechtigung blockiert")
            return false
        } catch (e: Exception) {
            Log.w(TAG, "BLE-Scan mit UUID-Filter fehlgeschlagen, versuche ohne Filter", e)
            try {
                scanner.startScan(emptyList(), settings, scanCallback)
            } catch (e: Exception) {
                Log.w(TAG, "BLE-Scan ohne Filter fehlgeschlagen", e)
                _connectionState.value = tr("BLE-Scan konnte nicht gestartet werden")
                return false
            }
        }

        scope.launch {
            delay(8000)
            stopScan()
        }
        return true
    }

    private fun stopScanQuietly(scanner: android.bluetooth.le.BluetoothLeScanner?) {
        try {
            scanner?.stopScan(scanCallback)
        } catch (e: Exception) {
            Log.w(TAG, "BLE-Scan stoppen (leise) fehlgeschlagen", e)
        }
    }

    fun stopScan() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val hasScan = androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.BLUETOOTH_SCAN
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (!hasScan) return
            }
            bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (e: Exception) {
            Log.w(TAG, "BLE-Scan stoppen fehlgeschlagen", e)
        }
    }

    private fun matchesMeshCoreAdvert(result: ScanResult): Boolean {
        val uuids = result.scanRecord?.serviceUuids
        if (uuids != null && uuids.any { it.uuid == SERVICE_UUID }) return true
        val devName = try { result.device?.name } catch (e: SecurityException) { Log.d(TAG, "Gerätename nicht lesbar (BLUETOOTH_CONNECT fehlt)", e); null }
            ?: result.scanRecord?.deviceName
        if (!devName.isNullOrBlank() && (devName.contains("MeshCore", ignoreCase = true) || devName.contains("Wio", ignoreCase = true))) {
            return true
        }
        return uuids == null
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (!matchesMeshCoreAdvert(result)) return
            val device = result.device ?: return
            if (_discoveredDevices.value.none { it.address == device.address }) {
                _discoveredDevices.value = _discoveredDevices.value + device
            }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            for (r in results) {
                onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, r)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            _connectionState.value = tr("BLE-Scan Fehler ({0})", errorCode)
        }
    }

    fun connectToDevice(device: BluetoothDevice) {
        stopScan()
        setManualDisconnectPersisted(false)
        MeshCoreForegroundService.startService(context)
        isConnecting = true
        connectAttemptStartedAtMs = System.currentTimeMillis()
        _connectionState.value = tr("Verbinde...")
        prefs.edit().putString("saved_mac", device.address).apply()
        scope.launch(Dispatchers.Main) {
            try {
                bluetoothGatt?.close()
            } catch (e: Exception) {
                Log.d(TAG, "GATT close vor Verbindungsaufbau fehlgeschlagen", e)
            }
            bluetoothGatt = null
            rxCharacteristic = null
            resetCommandQueueState(clearQueue = true)
            bluetoothGatt = device.connectGatt(
                context,
                false,
                gattCallback,
                BluetoothDevice.TRANSPORT_LE
            )
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                // isConnecting bleibt bis zum Ende des Setups gesetzt, damit der Watchdog nicht mitten im Aufbau neu verbindet
                _connectionState.value = tr("Suche Dienste...")
                negotiatedMtu = ATT_DEFAULT_MTU
                startSetupTimeout(gatt)
                scope.launch(Dispatchers.Main) {
                    delay(200)
                    try {
                        if (!gatt.requestMtu(185)) {
                            gatt.discoverServices()
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "requestMtu fehlgeschlagen, fahre mit discoverServices fort", e)
                        gatt.discoverServices()
                    }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                if (bluetoothGatt == gatt) cancelSetupTimeout()
                isConnecting = false
                _isConnected.value = false
                _deviceBatteryPercent.value = null
                _deviceBatteryMilliVolts.value = null
                _deviceBatteryUpdatedAtMs.value = null
                batteryPollJob?.cancel()
                batteryPollJob = null
                rxCharacteristic = null
                resetCommandQueueState(clearQueue = true)
                try {
                    gatt.close()
                } catch (e: Exception) {
                    Log.d(TAG, "gatt.close nach Trennung fehlgeschlagen", e)
                }
                if (bluetoothGatt == gatt) {
                    bluetoothGatt = null
                }
                if (!manualDisconnect && prefs.getString("saved_mac", null) != null) {
                    _connectionState.value = tr("Verbindung unterbrochen – stelle wieder her...")
                    scheduleReconnect(immediate = false)
                } else {
                    _connectionState.value = tr("Getrennt")
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                negotiatedMtu = mtu
                Log.i(TAG, "MTU ausgehandelt: $mtu (Nutzdaten pro Write: ${mtu - ATT_WRITE_HEADER})")
                if (mtu < MAX_BLE_FRAME_LEN + ATT_WRITE_HEADER) {
                    Log.w(TAG, "MTU $mtu zu klein für Frames bis $MAX_BLE_FRAME_LEN Byte (+$ATT_WRITE_HEADER Byte ATT-Header); die Firmware setzt Frames nicht über mehrere Writes zusammen")
                    _connectionState.value = tr("Bluetooth-Paketgröße zu klein, lange Nachrichten können fehlschlagen")
                }
            } else {
                Log.w(TAG, "onMtuChanged mit Fehlerstatus $status (MTU $mtu), nutze Standard-MTU $negotiatedMtu")
            }
            gatt.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                cancelSetupTimeout()
                try { gatt.disconnect() } catch (e: Exception) { Log.w(TAG, "gatt.disconnect nach Service-Fehler fehlgeschlagen", e) }
                return
            }
            val service = gatt.getService(SERVICE_UUID) ?: run {
                cancelSetupTimeout()
                try { gatt.disconnect() } catch (e: Exception) { Log.w(TAG, "gatt.disconnect nach Service-Fehler fehlgeschlagen", e) }
                return
            }
            rxCharacteristic = service.getCharacteristic(RX_CHAR_UUID)
            val txCharacteristic = service.getCharacteristic(TX_CHAR_UUID)

            if (txCharacteristic != null) {
                gatt.setCharacteristicNotification(txCharacteristic, true)
                val descriptor = txCharacteristic.getDescriptor(CCCD_UUID)
                if (descriptor != null) {
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    gatt.writeDescriptor(descriptor)
                } else {
                    cancelSetupTimeout()
                    isConnecting = false
                    _isConnected.value = true
                    _connectionState.value = tr("Verbunden")
                    initializeMeshCoreSession()
                }
            } else {
                cancelSetupTimeout()
                isConnecting = false
                _isConnected.value = true
                _connectionState.value = tr("Verbunden")
                initializeMeshCoreSession()
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            cancelSetupTimeout()
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "CCCD-Write fehlgeschlagen (Status $status, z. B. 5 = Authentifizierung, 15 = Verschlüsselung fehlt), trenne zum Neuverbinden")
                _connectionState.value = tr("Kopplung nicht abgeschlossen, bitte PIN am Funkgerät eingeben")
                try { gatt.disconnect() } catch (e: Exception) { Log.w(TAG, "gatt.disconnect nach CCCD-Fehler fehlgeschlagen", e) }
                return
            }
            isConnecting = false
            _isConnected.value = true
            _connectionState.value = tr("Verbunden")
            initializeMeshCoreSession()
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            val finishedCmd: QueuedCommand?
            val shouldRetry: Boolean
            val waitResponse: Boolean
            synchronized(queueLock) {
                writeTimeoutJob?.cancel()
                writeTimeoutJob = null
                awaitingWriteCallback = false
                finishedCmd = activeCommand
                if (status != BluetoothGatt.GATT_SUCCESS && finishedCmd != null && !lastWriteRetried) {
                    lastWriteRetried = true
                    isWriting = false
                    awaitingDeviceResponse = false
                    activeCommand = null
                    commandQueue.addFirst(finishedCmd)
                    shouldRetry = true
                    waitResponse = false
                } else {
                    lastWriteRetried = false
                    shouldRetry = false
                    waitResponse = (finishedCmd?.expectsDeviceResponse == true)
                    if (waitResponse) {
                        awaitingDeviceResponse = true
                        startResponseTimeoutLocked()
                    } else {
                        isWriting = false
                        awaitingDeviceResponse = false
                        activeCommand = null
                    }
                }
            }
            if (shouldRetry) {
                scope.launch {
                    delay(180L)
                    processNextCommand()
                }
                return
            }
            if (!waitResponse) {
                val raw = finishedCmd?.data
                val postWriteDelay = if (raw != null && raw.isNotEmpty() && raw[0] == MeshCoreCmd.SET_FLOOD_SCOPE) {
                    SCOPE_TO_MSG_GAP_MS
                } else {
                    60L
                }
                scope.launch {
                    delay(postWriteDelay)
                    processNextCommand()
                }
            }
        }

        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && characteristic.uuid == TX_CHAR_UUID) {
                handleIncomingFrame(characteristic.value)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == TX_CHAR_UUID) {
                handleIncomingFrame(value)
            }
        }
    }

    private fun wipeNodeScopedData() {
        val editor = prefs.edit()
        editor.remove("allowed_channels")
        editor.remove("allowed_contacts")
        editor.remove("cached_contacts_json")
        editor.remove("manual_group_aliases_json")
        for (idx in 0 until MAX_CHANNELS) {
            editor.remove("device_channel_name_$idx")
            editor.remove("device_channel_has_psk_$idx")
            editor.remove("device_channel_secret_hex_$idx")
            editor.remove("device_channel_hash_$idx")
            editor.remove("channel_alias_$idx")
            editor.remove("channel_allowed_$idx")
            editor.remove("channel_scope_$idx")
        }
        for (key in prefs.all.keys) {
            // Kontakt-Aliase und Roomserver-Passwörter gehören zur Konfiguration des bisherigen Geräts
            if (key.startsWith("contact_alias_") || key.startsWith("room_pw_")) {
                editor.remove(key)
            }
        }
        editor.apply()
        resetRoomLoginState()

        _contacts.value = emptyList()
        _channels.value = emptyList()
        _manualGroupAliases.value = emptyMap()
        pendingGroupEchoes.clear()
        clearAllUnreadTargetIds()
    }

    private fun channelArchiveFile(nodeKey: String): java.io.File =
        dataFile("chat_archive_" + nodeKey.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".json")

    private fun isChannelTargetId(targetId: String) = targetId.startsWith("ch_")

    /** Legt die Gruppenchat-Nachrichten des Geräts [nodeKey] zur Seite und entfernt sie aus dem aktiven Verlauf. */
    private fun archiveChannelMessagesForNode(nodeKey: String) {
        val channelMessages = _messages.value.filter { isChannelTargetId(it.targetId) }
        try {
            val file = channelArchiveFile(nodeKey)
            if (channelMessages.isEmpty()) {
                file.delete()
            } else {
                writeTextAtomically(file, messagesToJson(channelMessages))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Gruppenchat-Archiv für $nodeKey konnte nicht gespeichert werden", e)
        }
        updateMessages { list -> list.filterNot { isChannelTargetId(it.targetId) } }
    }

    /** Stellt früher abgelegte Gruppenchat-Nachrichten des Geräts [nodeKey] wieder her (falls vorhanden). */
    private fun restoreChannelMessagesForNode(nodeKey: String) {
        val file = channelArchiveFile(nodeKey)
        val raw = try {
            if (file.exists()) file.readText(Charsets.UTF_8) else prefs.getString("chat_archive_$nodeKey", null)
        } catch (e: Exception) {
            Log.w(TAG, "Gruppenchat-Archiv für $nodeKey nicht lesbar", e)
            null
        } ?: return
        val restored = parseMessagesJson(raw).filter { isChannelTargetId(it.targetId) }
        file.delete()
        prefs.edit().remove("chat_archive_$nodeKey").apply()
        if (restored.isNotEmpty()) {
            Log.i(TAG, "Stelle ${restored.size} Gruppenchat-Nachrichten für $nodeKey wieder her")
            updateMessages { list -> list + restored }
        }
    }

    fun requestDeviceBattery() {
        enqueueCommand(byteArrayOf(MeshCoreCmd.GET_BATT_AND_STORAGE), expectsDeviceResponse = true)
    }

    /** Fragt das Funkgerät nach der nächsten wartenden Nachricht (Roomserver-Beiträge kommen so an). */
    private fun requestNextMessage() {
        enqueueCommand(byteArrayOf(MeshCoreCmd.SYNC_NEXT_MESSAGE), expectsDeviceResponse = true)
    }

    /** Solange ein Roomserver angemeldet ist, regelmäßig nach wartenden Beiträgen fragen (verpasste Hinweise ausgleichen). */
    private fun startRoomSyncPolling() {
        roomSyncJob?.cancel()
        roomSyncJob = scope.launch {
            while (isActive && _isConnected.value) {
                delay(ROOM_SYNC_POLL_MS)
                if (!isActive || !_isConnected.value) break
                if (_roomLogin.value.values.any { it.status == RoomLoginStatus.LOGGED_IN }) {
                    Log.d(TAG, "Roomserver: regelmäßige Nachfrage nach wartenden Beiträgen")
                    requestNextMessage()
                }
            }
        }
    }

    /** Meldet sich erneut am Roomserver an und fragt wartende Beiträge ab (Button „Roomserver aktualisieren“). */
    fun refreshRoomHistory(prefixHex: String) {
        if (!hasRoomPassword(prefixHex)) {
            setRoomLogin(prefixHex, RoomLoginStatus.FAILED, tr("Kein Passwort gespeichert"))
            return
        }
        Log.i(TAG, "Roomserver $prefixHex: manueller Abruf (erneuter Login)")
        loginToRoom(prefixHex)
        requestNextMessage()
    }

    private fun startBatteryPolling() {
        batteryPollJob?.cancel()
        batteryPollJob = scope.launch {
            while (isActive && _isConnected.value) {
                delay(BATTERY_POLL_INTERVAL_MS)
                if (!isActive || !_isConnected.value) break
                requestDeviceBattery()
            }
        }
    }

    private fun initializeMeshCoreSession() {
        val appStart = ByteBuffer.allocate(8).apply {
            put(MeshCoreCmd.APP_START)
            put(0x08)
            put(ByteArray(6))
        }.array()
        enqueueCommand(appStart, expectsDeviceResponse = true)
        // Falls eine abgerissene Verbindung den Kanal-Scope gesetzt liess (send_scope bleibt in der Firmware)
        enqueueCommand(buildFloodScopePacket(""), expectsDeviceResponse = true)

        val epochSec = (System.currentTimeMillis() / 1000L).toInt()
        val timeCmd = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(MeshCoreCmd.SET_DEVICE_TIME)
            putInt(epochSec)
        }.array()
        enqueueCommand(timeCmd, expectsDeviceResponse = true)

        requestDeviceBattery()
        syncContacts()
        syncChannelsFromDevice()
        enqueueCommand(byteArrayOf(MeshCoreCmd.SYNC_NEXT_MESSAGE), expectsDeviceResponse = true)
        startBatteryPolling()
        startRoomSyncPolling()
    }

    fun sendAdvertNow() {
        enqueueCommand(byteArrayOf(MeshCoreCmd.SEND_SELF_ADVERT, 0x01), expectsDeviceResponse = true)
    }

    // ---------------- Roomserver-Login ----------------

    fun hasRoomPassword(prefixHex: String): Boolean = prefs.contains("room_pw_$prefixHex")

    private fun loadRoomPassword(prefixHex: String): String? {
        val token = prefs.getString("room_pw_$prefixHex", null) ?: return null
        return SecretStore.decrypt(token)
    }

    private fun saveRoomPassword(prefixHex: String, password: String): Boolean {
        val clean = password.takeUtf8Bytes(ROOM_PASSWORD_MAX_BYTES)
        val token = SecretStore.encrypt(clean)
        if (token == null) {
            Log.w(TAG, "Roomserver-Passwort konnte nicht verschlüsselt gespeichert werden")
            return false
        }
        prefs.edit().putString("room_pw_$prefixHex", token).apply()
        return true
    }

    /** Nur für den PIN-geschützten Admin-Bereich: gespeichertes Passwort zum Anzeigen/Ändern. */
    fun getRoomPasswordForAdmin(prefixHex: String): String? = loadRoomPassword(prefixHex)

    /** Löscht das gespeicherte Passwort; der Roomserver bleibt freigegeben, meldet sich aber nicht mehr an. */
    fun removeRoomPassword(prefixHex: String) {
        Log.i(TAG, "Roomserver-Passwort für $prefixHex gelöscht")
        clearRoomPassword(prefixHex)
    }

    private fun clearRoomPassword(prefixHex: String) {
        roomLoginTimeoutJobs.remove(prefixHex)?.cancel()
        prefs.edit().remove("room_pw_$prefixHex").apply()
        _roomLogin.value = _roomLogin.value - prefixHex
    }

    private fun setRoomLogin(prefixHex: String, status: RoomLoginStatus, detail: String = "") {
        _roomLogin.value = _roomLogin.value + (prefixHex to RoomLoginInfo(status, detail))
    }

    private fun resetRoomLoginState() {
        roomLoginTimeoutJobs.values.forEach { it.cancel() }
        roomLoginTimeoutJobs.clear()
        if (_roomLogin.value.isNotEmpty()) _roomLogin.value = emptyMap()
    }

    private fun hexStringToBytesOrNull(hex: String): ByteArray? {
        if (hex.isEmpty() || hex.length % 2 != 0) return null
        return try {
            ByteArray(hex.length / 2) { idx -> hex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte() }
        } catch (e: NumberFormatException) {
            Log.w(TAG, "Ungültiger Hex-String für Schlüssel", e)
            null
        }
    }

    /** Speichert das Passwort verschlüsselt, schaltet den Roomserver frei und meldet sich an. */
    fun enableRoomContact(prefixHex: String, password: String): Boolean {
        if (!saveRoomPassword(prefixHex, password)) return false
        toggleContactAllowed(prefixHex, true)
        loginToRoom(prefixHex)
        return true
    }

    fun loginToRoom(prefixHex: String, allowResync: Boolean = true) {
        val contact = _contacts.value.firstOrNull { it.pubKeyPrefixHex == prefixHex && it.nodeType == 3 }
        if (contact == null) {
            Log.w(TAG, "Roomserver-Login: Kontakt $prefixHex nicht gefunden")
            return
        }
        if (!_isConnected.value) {
            setRoomLogin(prefixHex, RoomLoginStatus.FAILED, tr("Nicht mit dem Funkgerät verbunden"))
            return
        }
        val password = loadRoomPassword(prefixHex)
        if (password == null) {
            setRoomLogin(prefixHex, RoomLoginStatus.FAILED, tr("Kein Passwort gespeichert"))
            return
        }
        val keyBytes = hexStringToBytesOrNull(contact.fullPubKeyHex)
        if (keyBytes == null || keyBytes.size != 32) {
            Log.w(TAG, "Roomserver-Login: vollständiger Schlüssel von $prefixHex unbekannt")
            if (allowResync) {
                setRoomLogin(prefixHex, RoomLoginStatus.LOGGING_IN, tr("Kontakte werden aktualisiert"))
                startRoomLoginTimeout(prefixHex)
                syncContacts()
            } else {
                setRoomLogin(prefixHex, RoomLoginStatus.FAILED, tr("Schlüssel des Roomservers unbekannt"))
            }
            return
        }
        val pwBytes = password.toByteArray(Charsets.UTF_8)
        // [Befehl][32 Byte Schlüssel][Passwort][0x00]
        val cmd = ByteArray(1 + 32 + pwBytes.size + 1)
        cmd[0] = MeshCoreCmd.SEND_LOGIN
        System.arraycopy(keyBytes, 0, cmd, 1, 32)
        System.arraycopy(pwBytes, 0, cmd, 33, pwBytes.size)
        Log.i(TAG, "Roomserver-Login an $prefixHex gesendet")
        setRoomLogin(prefixHex, RoomLoginStatus.LOGGING_IN)
        enqueueCommand(cmd, expectsDeviceResponse = true)

        startRoomLoginTimeout(prefixHex)
    }

    private fun startRoomLoginTimeout(prefixHex: String) {
        roomLoginTimeoutJobs.remove(prefixHex)?.cancel()
        roomLoginTimeoutJobs[prefixHex] = scope.launch {
            delay(ROOM_LOGIN_TIMEOUT_MS)
            if (_roomLogin.value[prefixHex]?.status == RoomLoginStatus.LOGGING_IN) {
                Log.w(TAG, "Roomserver $prefixHex: keine Login-Antwort innerhalb von ${ROOM_LOGIN_TIMEOUT_MS / 1000} s")
                setRoomLogin(prefixHex, RoomLoginStatus.FAILED, tr("Keine Antwort vom Roomserver"))
            }
            roomLoginTimeoutJobs.remove(prefixHex)
        }
    }

    private fun loginAllAllowedRooms() {
        val allowed = prefs.getStringSet("allowed_contacts", emptySet()) ?: emptySet()
        _contacts.value
            .filter { it.nodeType == 3 && allowed.contains(it.pubKeyPrefixHex) && hasRoomPassword(it.pubKeyPrefixHex) }
            .filter { c ->
                val info = _roomLogin.value[c.pubKeyPrefixHex]
                // Bereits angemeldet oder Login-Befehl schon unterwegs: nicht erneut senden
                !(info?.status == RoomLoginStatus.LOGGED_IN ||
                    (info?.status == RoomLoginStatus.LOGGING_IN && info.detail.isEmpty()))
            }
            .forEach { loginToRoom(it.pubKeyPrefixHex, allowResync = false) }
    }

    private fun handleRoomLoginResult(frame: ByteArray, success: Boolean) {
        // [Opcode][Rechte/Reserviert][6 Byte Schlüssel-Präfix]...
        if (frame.size < 8) {
            Log.w(TAG, "Login-Antwort zu kurz (${frame.size} Bytes)")
            return
        }
        val prefixHex = frame.copyOfRange(2, 8).joinToString("") { "%02x".format(it) }
        roomLoginTimeoutJobs.remove(prefixHex)?.cancel()
        if (success) {
            Log.i(TAG, "Roomserver $prefixHex: Login erfolgreich (Rechte-Byte=0x%02X)".format(frame[1].toInt() and 0xFF))
            setRoomLogin(prefixHex, RoomLoginStatus.LOGGED_IN)
            // Der Roomserver schickt jetzt seine Beiträge: sofort abholen
            requestNextMessage()
        } else {
            Log.w(TAG, "Roomserver $prefixHex: Login abgelehnt")
            setRoomLogin(prefixHex, RoomLoginStatus.FAILED, tr("Passwort falsch oder Zugang abgelehnt"))
        }
    }

    fun syncContacts() {
        // Nicht wartend: die Firmware liefert die Kontakte im loop und bedient dabei andere Befehle.
        // Ein zweites GET_CONTACTS während des Iterators würde mit ERR (BAD_STATE) abgelehnt.
        val now = System.currentTimeMillis()
        val started = contactsSyncStartedAtMs
        if (started != 0L && now - started < CONTACTS_SYNC_MAX_MS) {
            Log.d(TAG, "Kontakt-Sync läuft bereits, kein zweites GET_CONTACTS")
            return
        }
        contactsSyncStartedAtMs = now
        enqueueCommand(byteArrayOf(MeshCoreCmd.GET_CONTACTS))
    }

    fun syncChannelsFromDevice() {
        for (idx in 0 until MAX_CHANNELS) {
            enqueueCommand(byteArrayOf(MeshCoreCmd.GET_CHANNEL, idx.toByte()), expectsDeviceResponse = true)
        }
    }

    private fun loadManualGroupAliases(): Map<String, String> {
        val rawJson = prefs.getString("manual_group_aliases_json", null) ?: return emptyMap()
        return try {
            val obj = JSONObject(rawJson)
            val map = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = sanitizeText(keys.next()).take(48)
                val v = sanitizeText(obj.optString(k, "")).take(24)
                if (k.isNotBlank() && v.isNotBlank()) {
                    map[k] = v
                }
            }
            map
        } catch (e: Exception) {
            Log.w(TAG, "Gruppen-Aliase nicht lesbar, starte ohne", e)
            emptyMap()
        }
    }

    private fun saveManualGroupAliases(map: Map<String, String>) {
        try {
            val obj = JSONObject()
            for ((k, v) in map) {
                if (k.isNotBlank() && v.isNotBlank()) {
                    obj.put(k, v)
                }
            }
            prefs.edit().putString("manual_group_aliases_json", obj.toString()).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Gruppen-Aliase konnten nicht gespeichert werden", e)
        }
    }

    fun addOrUpdateManualGroupAlias(chatName: String, alias: String) {
        val cleanChatName = sanitizeText(chatName).take(48)
        val cleanAlias = sanitizeText(alias).take(24)
        if (cleanChatName.isBlank() || cleanAlias.isBlank()) return
        val updated = LinkedHashMap(_manualGroupAliases.value)
        updated[cleanChatName] = cleanAlias
        saveManualGroupAliases(updated)
        _manualGroupAliases.value = updated
        refreshExistingMessageSenderNames(_contacts.value, updated)
    }

    fun removeManualGroupAlias(chatName: String) {
        if (!_manualGroupAliases.value.containsKey(chatName)) return
        val updated = LinkedHashMap(_manualGroupAliases.value)
        updated.remove(chatName)
        saveManualGroupAliases(updated)
        _manualGroupAliases.value = updated
        refreshExistingMessageSenderNames(_contacts.value, updated)
    }

    fun setContactAlias(prefixHex: String, alias: String) {
        val cleanAlias = sanitizeText(alias).take(24)
        prefs.edit().putString("contact_alias_$prefixHex", cleanAlias).apply()
        val updatedContacts = _contacts.value.map {
            if (it.pubKeyPrefixHex == prefixHex) it.copy(aliasName = cleanAlias) else it
        }
        _contacts.value = updatedContacts
        saveCachedContacts(updatedContacts)
        refreshExistingMessageSenderNames(updatedContacts)
    }

    private fun refreshExistingMessageSenderNames(
        currentContacts: List<MeshContact>,
        currentManualAliases: Map<String, String> = _manualGroupAliases.value
    ) {
        val hasAnyChange = _messages.value.any { msg ->
            if (!msg.isFromMe && !msg.senderName.isNullOrBlank()) {
                val base = msg.rawSenderName?.takeIf { it.isNotBlank() } ?: msg.senderName
                resolveContactName(base, currentContacts, currentManualAliases) != msg.senderName
            } else false
        }
        if (!hasAnyChange) return
        updateMessages { list ->
            list.map { msg ->
                if (!msg.isFromMe && !msg.senderName.isNullOrBlank()) {
                    val base = msg.rawSenderName?.takeIf { it.isNotBlank() } ?: msg.senderName
                    val mapped = resolveContactName(base, currentContacts, currentManualAliases)
                    if (mapped != msg.senderName) msg.copy(senderName = mapped) else msg
                } else msg
            }
        }
    }

    fun setChannelAlias(channelIndex: Int, alias: String) {
        val cleanAlias = sanitizeText(alias).take(24)
        prefs.edit().putString("channel_alias_$channelIndex", cleanAlias).apply()
        _channels.value = _channels.value.map {
            if (it.index == channelIndex) it.copy(aliasName = cleanAlias) else it
        }
    }

    private fun parseHex16OrNull(input: String): ByteArray? {
        val hex = input.trim().removePrefix("0x").removePrefix("0X")
        if (hex.length != 32 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return null
        }
        return ByteArray(16) { i ->
            ((Character.digit(hex[i * 2], 16) shl 4) or Character.digit(hex[i * 2 + 1], 16)).toByte()
        }
    }

    private fun deriveFloodScopeKey16(regionScope: String): ByteArray {
        val rawTrimmed = sanitizeText(regionScope).trim()
        if (rawTrimmed.isEmpty()) {
            return ByteArray(16)
        }
        parseHex16OrNull(rawTrimmed)?.let { return it }

        val cleanName = rawTrimmed.removePrefix("#").trim().lowercase()
        if (cleanName.isEmpty()) {
            return ByteArray(16)
        }
        val prefixed = "#$cleanName"
        return try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(prefixed.toByteArray(Charsets.UTF_8))
            digest.copyOfRange(0, 16)
        } catch (e: Exception) {
            Log.w(TAG, "SHA-256 für Flood-Scope fehlgeschlagen, nutze Fallback-Schlüssel", e)
            val out = ByteArray(16)
            val raw = prefixed.toByteArray(Charsets.UTF_8)
            System.arraycopy(raw, 0, out, 0, minOf(raw.size, 16))
            out
        }
    }

    private fun buildFloodScopePacket(regionScope: String): ByteArray {
        val key16 = deriveFloodScopeKey16(regionScope)
        val cmd = ByteArray(18)
        cmd[0] = MeshCoreCmd.SET_FLOOD_SCOPE
        cmd[1] = 0x00
        System.arraycopy(key16, 0, cmd, 2, 16)
        return cmd
    }

    fun applyChannelFloodScope(regionScope: String) {
        enqueueCommand(buildFloodScopePacket(regionScope), expectsDeviceResponse = true)
    }

    fun setChannelRegionScope(channelIndex: Int, regionScope: String) {
        val cleanScope = sanitizeText(regionScope).take(32)
        prefs.edit().putString("channel_scope_$channelIndex", cleanScope).apply()
        _channels.value = _channels.value.map {
            if (it.index == channelIndex) it.copy(regionScope = cleanScope) else it
        }
    }

    fun requestDeviceNodeName() {
        val appStart = ByteBuffer.allocate(8).apply {
            put(MeshCoreCmd.APP_START)
            put(0x08)
            put(ByteArray(6))
        }.array()
        enqueueCommand(appStart, expectsDeviceResponse = true)
    }

    fun setKidNodeName(name: String) {
        val cleanName = sanitizeText(name).takeUtf8Bytes(31)
        if (cleanName.isEmpty()) return
        prefs.edit().putString("device_node_name", cleanName).apply()
        _deviceNodeName.value = cleanName
        val nameBytes = cleanName.toByteArray(Charsets.UTF_8)
        val cmd = ByteArray(1 + nameBytes.size)
        cmd[0] = MeshCoreCmd.SET_ADVERT_NAME
        System.arraycopy(nameBytes, 0, cmd, 1, nameBytes.size)
        enqueueCommand(cmd, expectsDeviceResponse = true)
        requestDeviceNodeName()
    }

    fun maxPayloadBytesForTarget(targetType: ChatTargetType): Int {
        if (targetType == ChatTargetType.CONTACT) return MAX_TEXT_BYTES
        val nodeName = _deviceNodeName.value.trim()
        val overhead = if (nodeName.isNotEmpty()) (nodeName.utf8ByteLength() + 2) else 0
        return (MAX_TEXT_BYTES - overhead).coerceAtLeast(32)
    }

    /**
     * Sendet eine nicht zugestellte Einzelchat-Nachricht erneut. Die alte Nachricht wird entfernt
     * und der Text neu gesendet (neuer Zeitstempel, neue Bestätigungs-Tags).
     */
    /** Löscht den gesamten Verlauf eines Chats (Kontakt: Schlüssel-Präfix, Gruppenchat: `ch_<Nr>`). */
    fun clearChatHistory(targetId: String) {
        val ids = _messages.value.filter { it.targetId == targetId }.map { it.id }
        ids.forEach { activeSendJobs.remove(it)?.cancel() }
        updateMessages { list -> list.filterNot { it.targetId == targetId } }
        removeUnreadTargetId(targetId)
        Log.i(TAG, "Chatverlauf von $targetId gelöscht (${ids.size} Nachrichten)")
    }

    fun retryMessage(target: ChatTarget, messageId: String) {
        if (target.type != ChatTargetType.CONTACT) return
        val msg = _messages.value.firstOrNull { it.id == messageId && it.isFromMe && it.targetId == target.id }
        if (msg == null) {
            Log.w(TAG, "Wiederholen: Nachricht $messageId nicht gefunden")
            return
        }
        if (msg.deliveryStatus != DeliveryStatus.FAILED && msg.deliveryStatus != DeliveryStatus.ROOM_NOT_LOGGED_IN) {
            Log.d(TAG, "Wiederholen: Nachricht $messageId hat Status ${msg.deliveryStatus}, nichts zu tun")
            return
        }
        Log.i(TAG, "Wiederholen: sende Nachricht $messageId erneut an ${target.id}")
        activeSendJobs.remove(messageId)?.cancel()
        updateMessages { list -> list.filterNot { it.id == messageId } }
        sendMessage(target, msg.text)
    }

    fun sendMessage(target: ChatTarget, text: String) {
        val allowedBytes = maxPayloadBytesForTarget(target.type)
        val cleanText = sanitizeText(text).trim().takeUtf8Bytes(allowedBytes)
        if (cleanText.isEmpty()) return

        val msgId = UUID.randomUUID().toString()
        val initialEpochSec = (System.currentTimeMillis() / 1000L).toInt()

        when (target.type) {
            ChatTargetType.CONTACT -> {
                val contact = target.contact ?: return
                val textBytes = cleanText.toByteArray(Charsets.UTF_8)
                Log.d(TAG, "Sende an Kontakt ${contact.pubKeyPrefixHex}, Knotentyp=${contact.nodeType} (1=Chat, 3=Roomserver)")
                if (contact.nodeType == 3) {
                    val loginStatus = _roomLogin.value[contact.pubKeyPrefixHex]?.status
                    if (loginStatus != RoomLoginStatus.LOGGED_IN) {
                        Log.w(TAG, "Roomserver ${contact.pubKeyPrefixHex}: nicht angemeldet, Nachricht wird nicht gesendet")
                        updateMessages { list ->
                            list + ChatMessage(
                                id = msgId,
                                targetId = target.id,
                                text = cleanText,
                                isFromMe = true,
                                deliveryStatus = DeliveryStatus.ROOM_NOT_LOGGED_IN,
                                expectedAckTags = emptyList()
                            )
                        }
                        if (loginStatus != RoomLoginStatus.LOGGING_IN && hasRoomPassword(contact.pubKeyPrefixHex)) {
                            loginToRoom(contact.pubKeyPrefixHex)
                        }
                        return
                    }
                }

                fun buildDirectPacket(tagEpochSec: Int, attemptIndex: Int): ByteArray {
                    val buffer = ByteBuffer.allocate(1 + 1 + 1 + 4 + 6 + textBytes.size).order(ByteOrder.LITTLE_ENDIAN)
                    buffer.put(MeshCoreCmd.SEND_TXT_MSG)
                    buffer.put(0x00)
                    buffer.put(attemptIndex.coerceIn(0, 255).toByte())
                    buffer.putInt(tagEpochSec)
                    buffer.put(contact.pubKeyPrefixBytes)
                    buffer.put(textBytes)
                    return buffer.array()
                }

                updateMessages { list ->
                    list + ChatMessage(
                        id = msgId,
                        targetId = target.id,
                        text = cleanText,
                        isFromMe = true,
                        deliveryStatus = DeliveryStatus.SENDING,
                        expectedAckTags = emptyList()
                    )
                }

                enqueueCommand(
                    data = buildDirectPacket(initialEpochSec, 0),
                    directMsgId = msgId,
                    expectsDeviceResponse = true
                )

                activeSendJobs[msgId]?.cancel()
                val maxAttempts = if (contact.nodeType == 3) MAX_SEND_ATTEMPTS_ROOM else MAX_SEND_ATTEMPTS
                val job = scope.launch {
                    try {
                        for (attempt in 2..maxAttempts) {
                            waitBeforeNextAttempt(msgId)
                            val currentMsg = _messages.value.firstOrNull { it.id == msgId }
                            if (currentMsg == null || currentMsg.deliveryStatus != DeliveryStatus.SENDING) {
                                return@launch
                            }
                            enqueueCommand(
                                data = buildDirectPacket(initialEpochSec, minOf(attempt - 1, MAX_ATTEMPT_FLAG_VALUE)),
                                directMsgId = msgId,
                                expectsDeviceResponse = true
                            )
                        }

                        waitBeforeNextAttempt(msgId)
                        updateMessages { list ->
                            list.map { m ->
                                if (m.id == msgId && m.deliveryStatus == DeliveryStatus.SENDING) {
                                    m.copy(deliveryStatus = DeliveryStatus.FAILED)
                                } else m
                            }
                        }
                    } finally {
                        activeSendJobs.remove(msgId)
                        estimatedAckTimeoutMs.remove(msgId)
                    }
                }
                activeSendJobs[msgId] = job
            }

            ChatTargetType.CHANNEL -> {
                val channel = target.channel ?: return
                val textBytes = cleanText.toByteArray(Charsets.UTF_8)

                fun buildChannelPacket(txEpochSec: Int): ByteArray {
                    val buffer = ByteBuffer.allocate(1 + 1 + 1 + 4 + textBytes.size).order(ByteOrder.LITTLE_ENDIAN)
                    buffer.put(MeshCoreCmd.SEND_CHANNEL_TXT_MSG)
                    buffer.put(0x00)
                    buffer.put(channel.index.toByte())
                    buffer.putInt(txEpochSec)
                    buffer.put(textBytes)
                    return buffer.array()
                }

                val nowMs = System.currentTimeMillis()
                val scheduledAtMs = maxOf(nowMs, lastChannelTxScheduledAtMs + CHANNEL_SEND_MIN_SPACING_MS)
                val initialPacingDelayMs = (scheduledAtMs - nowMs).coerceAtLeast(0L)
                lastChannelTxScheduledAtMs = scheduledAtMs

                updateMessages { list ->
                    list + ChatMessage(
                        id = msgId,
                        targetId = target.id,
                        text = cleanText,
                        isFromMe = true,
                        deliveryStatus = DeliveryStatus.GROUP_WAITING_REPEATER,
                        expectedAckTags = emptyList()
                    )
                }

                val expectedChHash = resolveChannelHashForIndex(channel.index)
                pendingGroupEchoes[msgId] = PendingGroupEcho(
                    msgId = msgId,
                    channelIndex = channel.index,
                    expectedChannelHash = expectedChHash,
                    text = cleanText,
                    createdAtMs = scheduledAtMs
                )

                activeSendJobs[msgId]?.cancel()
                val job = scope.launch {
                    var scopeResetQueued = false
                    try {
                        if (initialPacingDelayMs > 0L) {
                            delay(initialPacingDelayMs)
                        }
                        val usedScopedFlood = channel.regionScope.isNotBlank()
                        val txEpochSec = (System.currentTimeMillis() / 1000L).toInt()
                        if (usedScopedFlood) {
                            enqueueCommand(buildFloodScopePacket(channel.regionScope), expectsDeviceResponse = true)
                        }
                        enqueueCommand(buildChannelPacket(txEpochSec), expectsDeviceResponse = true, channelMsgId = msgId)
                        if (usedScopedFlood) {
                            enqueueCommand(buildFloodScopePacket(""), expectsDeviceResponse = true)
                            scopeResetQueued = true
                        }

                        delay(GROUP_REPEATER_WAIT_MS)
                        updateMessages { list ->
                            list.map { m ->
                                if (m.id == msgId && m.deliveryStatus == DeliveryStatus.GROUP_WAITING_REPEATER) {
                                    m.copy(deliveryStatus = DeliveryStatus.GROUP_SENT)
                                } else m
                            }
                        }
                    } finally {
                        // Nur nachholen, wenn der Job vor dem Reset abgebrochen wurde
                        if (channel.regionScope.isNotBlank() && !scopeResetQueued) {
                            enqueueCommand(buildFloodScopePacket(""), expectsDeviceResponse = true)
                        }
                        pendingGroupEchoes.remove(msgId)
                        activeSendJobs.remove(msgId)
                    }
                }
                activeSendJobs[msgId] = job
            }
        }
    }

    @Volatile
    private var lastSentDirectMsgId: String? = null

    /**
     * Ordnet den erwarteten ACK aus CODE_SENT der Direktnachricht zu, zu der die Antwort gehört.
     * [answeredCmd] ist der Befehl, den [releaseCommandLockAndContinue] freigegeben hat. Nicht über
     * [lastSentDirectMsgId] gehen: Beim Freigeben wird schon der nächste Befehl geschrieben und die
     * Variable überschrieben (sie dient nur noch der Diagnose im Log).
     * CODE_SENT von SEND_LOGIN (Roomserver-Anmeldung) gehört zu keiner Nachricht.
     */
    private fun assignExpectedAckFromSentResponse(frame: ByteArray, answeredCmd: QueuedCommand?) {
        // MeshCoreResp.CODE_SENT (0x06): [0]=0x06, [1]=isFlood, [2..5]=expected_ack (uint32 LE), [6..9]=est_timeout
        if (frame.size < 6) return
        // Befehl bekannt: nur Direktnachrichten zuordnen (CODE_SENT einer Roomserver-Anmeldung gehört zu keiner Nachricht)
        if (answeredCmd != null && (answeredCmd.data.isEmpty() || answeredCmd.data[0] != MeshCoreCmd.SEND_TXT_MSG)) return
        val expectedAck = ByteBuffer.wrap(frame, 2, 4).order(ByteOrder.LITTLE_ENDIAN).int
        // Rückfall ohne bekannten Befehl (z. B. Antwort vor der Schreibbestätigung): Der nächste Befehl ist dann noch nicht
        // geschrieben, lastSentDirectMsgId gehört also noch zum beantworteten Befehl. Bei einer Anmeldung ist sie null.
        val msgId = (answeredCmd?.directMsgId ?: if (answeredCmd == null) lastSentDirectMsgId else null) ?: return
        Log.d(TAG, "CODE_SENT: flood=${frame[1].toInt() and 0xFF}, erwarteter ACK=0x%08X, Nachricht=$msgId (zuletzt geschrieben: $lastSentDirectMsgId)".format(expectedAck))
        updateMessages { list ->
            list.map { m ->
                if (m.id == msgId && m.isFromMe && m.deliveryStatus == DeliveryStatus.SENDING) {
                    val updatedTags = if (m.expectedAckTags.contains(expectedAck)) {
                        m.expectedAckTags
                    } else {
                        m.expectedAckTags + expectedAck
                    }
                    m.copy(expectedAckTags = updatedTags)
                } else m
            }
        }
    }

    /** Merkt sich est_timeout aus CODE_SENT ([6..9], uint32 LE, ms) für die beantwortete Direktnachricht. */
    private fun rememberEstimatedAckTimeout(frame: ByteArray, answeredCmd: QueuedCommand?) {
        if (frame.size < 10) return
        if (answeredCmd == null || answeredCmd.data.isEmpty() || answeredCmd.data[0] != MeshCoreCmd.SEND_TXT_MSG) return
        val msgId = answeredCmd.directMsgId ?: return
        val estMs = ByteBuffer.wrap(frame, 6, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
        val clamped = estMs.coerceAtMost(MAX_ESTIMATED_ACK_TIMEOUT_MS)
        if (_messages.value.any { it.id == msgId && it.deliveryStatus == DeliveryStatus.SENDING }) {
            estimatedAckTimeoutMs[msgId] = clamped
        }
        Log.d(TAG, "CODE_SENT: geschätzte ACK-Wartezeit $estMs ms für $msgId")
    }

    /**
     * Wartet vor der nächsten Wiederholung den eingestellten Abstand, mindestens aber so lange,
     * wie das Funkgerät für den ACK schätzt (z. B. Flood über mehrere Hops).
     */
    private suspend fun waitBeforeNextAttempt(msgId: String) {
        val intervalMs = retryIntervalMs()
        delay(intervalMs)
        val estMs = estimatedAckTimeoutMs[msgId] ?: return
        if (estMs > intervalMs) delay(estMs - intervalMs)
    }

    private fun markDirectMessageDelivered(ackTag: Int?) {
        if (ackTag == null) return
        Log.d(TAG, "SEND_CONFIRMED: ACK=0x%08X".format(ackTag))
        val currentList = _messages.value
        val targetMsg = currentList.firstOrNull { msg ->
            msg.isFromMe &&
                msg.deliveryStatus == DeliveryStatus.SENDING &&
                msg.expectedAckTags.contains(ackTag)
        } ?: run {
            Log.d(TAG, "SEND_CONFIRMED: ACK=0x%08X passt zu keiner wartenden Nachricht".format(ackTag))
            return
        }

        val confirmedMsgId = targetMsg.id
        activeSendJobs.remove(confirmedMsgId)?.cancel()

        updateMessages { list ->
            list.map { msg ->
                if (msg.id == confirmedMsgId) msg.copy(deliveryStatus = DeliveryStatus.DELIVERED) else msg
            }
        }
    }

    private fun computeChannelHashByte(secretBytes: ByteArray): Int? {
        if (secretBytes.isEmpty() || secretBytes.all { it.toInt() == 0 }) return null
        return try {
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(secretBytes)
            digest[0].toInt() and 0xFF
        } catch (e: Exception) {
            Log.w(TAG, "Kanal-Hash konnte nicht berechnet werden", e)
            null
        }
    }

    private fun resolveChannelHashForIndex(channelIndex: Int): Int? {
        if (prefs.contains("device_channel_hash_$channelIndex")) {
            val stored = prefs.getInt("device_channel_hash_$channelIndex", -1)
            if (stored in 0..255) return stored
        }
        return null
    }

    private fun extractGrpTxtChannelHash(frame: ByteArray): Int? =
        RxPacketParser.extractGrpTxtChannelHash(frame)

    private fun handleRepeaterRxEcho(frame: ByteArray) {
        if (pendingGroupEchoes.isEmpty()) return
        val rxChannelHash = extractGrpTxtChannelHash(frame) ?: return

        val nowMs = System.currentTimeMillis()
        val candidate = pendingGroupEchoes.values
            .filter {
                (nowMs - it.createdAtMs) in 150L..65_000L &&
                    it.expectedChannelHash != null &&
                    it.expectedChannelHash == rxChannelHash
            }
            .minByOrNull { it.createdAtMs } ?: return

        pendingGroupEchoes.remove(candidate.msgId)
        activeSendJobs.remove(candidate.msgId)?.cancel()
        updateMessages { list ->
            list.map { m ->
                if (m.id == candidate.msgId && m.deliveryStatus == DeliveryStatus.GROUP_WAITING_REPEATER) {
                    m.copy(deliveryStatus = DeliveryStatus.GROUP_REPEATER_HEARD)
                } else m
            }
        }
    }

    private fun enqueueCommand(
        data: ByteArray,
        directMsgId: String? = null,
        expectsDeviceResponse: Boolean = false,
        channelMsgId: String? = null
    ) {
        synchronized(queueLock) {
            commandQueue.add(QueuedCommand(data, directMsgId, expectsDeviceResponse, channelMsgId))
        }
        processNextCommand()
    }

    private fun startResponseTimeoutLocked() {
        responseTimeoutJob?.cancel()
        val timeoutCmd = activeCommand
        responseTimeoutJob = scope.launch {
            delay(2500L)
            val timedOut: Boolean
            synchronized(queueLock) {
                // Nur den Befehl freigeben, zu dem dieser Timeout gehört
                if (awaitingDeviceResponse && !awaitingWriteCallback && activeCommand === timeoutCmd) {
                    // Späte Antwort später verbrauchen, statt damit den nächsten Befehl freizugeben
                    if (timeoutCmd != null) {
                        orphanedCommands.add(OrphanedCommand(timeoutCmd, System.currentTimeMillis() + ORPHAN_RESPONSE_WINDOW_MS))
                    }
                    awaitingDeviceResponse = false
                    isWriting = false
                    activeCommand = null
                    timedOut = true
                } else {
                    timedOut = false
                }
            }
            if (timedOut) {
                processNextCommand()
            }
        }
    }

    /**
     * Gibt den wartenden Befehl frei, wenn [respOpcode] eine Antwort darauf ist. Liefert den
     * freigegebenen Befehl zurück (sonst null, dann bleibt die Queue unverändert).
     */
    private fun releaseCommandLockAndContinue(respOpcode: Byte): QueuedCommand? {
        val released: QueuedCommand
        val shouldContinue: Boolean
        synchronized(queueLock) {
            val now = System.currentTimeMillis()
            orphanedCommands.removeAll { it.expiresAtMs < now }
            val orphan = orphanedCommands.firstOrNull { it.cmd.data.isNotEmpty() && isResponseTo(it.cmd.data[0], respOpcode) }
            if (orphan != null) {
                // Verspätete Antwort eines Befehls nach Timeout: verbrauchen, aktuellen Befehl nicht freigeben
                orphanedCommands.remove(orphan)
                Log.d(TAG, "Späte Antwort 0x%02X nach Timeout verbraucht".format(respOpcode.toInt() and 0xFF))
                return orphan.cmd
            }
            if (awaitingWriteCallback) {
                return null
            }
            if (!awaitingDeviceResponse) {
                return null
            }
            val cmd = activeCommand ?: return null
            if (cmd.data.isEmpty() || !isResponseTo(cmd.data[0], respOpcode)) {
                return null
            }
            released = cmd
            responseTimeoutJob?.cancel()
            responseTimeoutJob = null
            awaitingDeviceResponse = false
            isWriting = false
            activeCommand = null
            shouldContinue = true
        }
        if (shouldContinue) {
            processNextCommand()
        }
        return released
    }

    private fun failMessageAfterDeviceError(cmd: QueuedCommand?, errCode: Int) {
        if (cmd == null || cmd.data.isEmpty()) return
        val directId = cmd.directMsgId
        val channelId = cmd.channelMsgId
        if (cmd.data[0] == MeshCoreCmd.SEND_TXT_MSG && directId != null) {
            // TABLE_FULL ist vorübergehend: Nachricht bleibt SENDING, der Retry-Job sendet erneut
            if (errCode == ERR_CODE_TABLE_FULL) {
                Log.w(TAG, "Funkgerät meldet TABLE_FULL für $directId, Retry läuft weiter")
                return
            }
            val msg = _messages.value.firstOrNull { it.id == directId }
            // Ging ein früherer Versuch schon raus (ACK-Tag bekannt), läuft der Retry-Job weiter
            if (msg == null || msg.deliveryStatus != DeliveryStatus.SENDING || msg.expectedAckTags.isNotEmpty()) return
            Log.w(TAG, "Funkgerät lehnt Direktnachricht $directId ab (ERR), Status FAILED")
            activeSendJobs.remove(directId)?.cancel()
            updateMessages { list ->
                list.map { m ->
                    if (m.id == directId && m.deliveryStatus == DeliveryStatus.SENDING) m.copy(deliveryStatus = DeliveryStatus.FAILED) else m
                }
            }
        } else if (cmd.data[0] == MeshCoreCmd.SEND_CHANNEL_TXT_MSG && channelId != null) {
            Log.w(TAG, "Funkgerät lehnt Kanalnachricht $channelId ab (ERR), Status FAILED")
            activeSendJobs.remove(channelId)?.cancel()
            pendingGroupEchoes.remove(channelId)
            updateMessages { list ->
                list.map { m ->
                    if (m.id == channelId && m.deliveryStatus == DeliveryStatus.GROUP_WAITING_REPEATER) m.copy(deliveryStatus = DeliveryStatus.FAILED) else m
                }
            }
        }
    }

    private fun processNextCommand() {
        val next: QueuedCommand
        synchronized(queueLock) {
            if (isWriting || awaitingWriteCallback || awaitingDeviceResponse) return
            next = commandQueue.poll() ?: return
            if (next.directMsgId != null) {
                lastSentDirectMsgId = next.directMsgId
            }
            activeCommand = next
            isWriting = true
        }

        if (_connectionMode.value == "WIFI") {
            val out = wifiOut
            val sock = wifiSocket
            if (out == null || sock == null || sock.isClosed || !sock.isConnected) {
                synchronized(queueLock) {
                    isWriting = false
                    activeCommand = null
                    commandQueue.addFirst(next)
                }
                if (!wifiConnecting && normalizeHostInput(_wifiHostOrDyndns.value).isNotEmpty()) {
                    connectWifi(_wifiHostOrDyndns.value, _wifiPort.value)
                }
                return
            }
            scope.launch {
                try {
                    val framed = ByteArray(3 + next.data.size)
                    framed[0] = WIFI_FRAME_TO_DEVICE
                    framed[1] = (next.data.size and 0xFF).toByte()
                    framed[2] = ((next.data.size shr 8) and 0xFF).toByte()
                    System.arraycopy(next.data, 0, framed, 3, next.data.size)
                    out.write(framed)
                    out.flush()
                    if (next.expectsDeviceResponse) {
                        synchronized(queueLock) {
                            awaitingDeviceResponse = true
                            startResponseTimeoutLocked()
                        }
                    } else {
                        synchronized(queueLock) {
                            isWriting = false
                            activeCommand = null
                        }
                        val postWriteDelay = if (next.data.isNotEmpty() && next.data[0] == MeshCoreCmd.SET_FLOOD_SCOPE) {
                            SCOPE_TO_MSG_GAP_MS
                        } else {
                            60L
                        }
                        delay(postWriteDelay)
                        processNextCommand()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "WLAN-Schreiben fehlgeschlagen, Verbindung wird zurückgesetzt", e)
                    resetCommandQueueState(clearQueue = false)
                    closeWifiSocketAndStreams()
                    _isConnected.value = false
                    _connectionState.value = tr("WLAN getrennt – verbinde neu...")
                }
            }
            return
        }

        val rx = rxCharacteristic ?: run {
            synchronized(queueLock) {
                isWriting = false
                activeCommand = null
            }
            return
        }
        val gatt = bluetoothGatt ?: run {
            synchronized(queueLock) {
                isWriting = false
                activeCommand = null
            }
            return
        }

        synchronized(queueLock) {
            awaitingWriteCallback = true
            awaitingDeviceResponse = false
        }
        if (next.data.size + ATT_WRITE_HEADER > negotiatedMtu) {
            Log.w(TAG, "Frame mit ${next.data.size} Byte passt nicht in MTU $negotiatedMtu, Write wird als ATT Long Write (Prepare/Execute) gesendet")
        }
        try {
            val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(rx, next.data, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                rx.value = next.data
                rx.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(rx)
            }
            if (started) {
                writeStartFailures = 0
            } else {
                writeStartFailures++
                val giveUp = writeStartFailures >= MAX_WRITE_START_FAILURES
                synchronized(queueLock) {
                    awaitingWriteCallback = false
                    awaitingDeviceResponse = false
                    isWriting = false
                    activeCommand = null
                    if (!giveUp) commandQueue.addFirst(next)
                }
                if (giveUp) {
                    Log.w(TAG, "writeCharacteristic nach $writeStartFailures Versuchen nicht gestartet, verwerfe Befehl (Code 0x${"%02X".format(next.data.firstOrNull() ?: 0)}, ${next.data.size} Byte)")
                    writeStartFailures = 0
                }
                scope.launch {
                    delay(200L)
                    processNextCommand()
                }
                return
            }
            synchronized(queueLock) {
                writeTimeoutJob?.cancel()
                writeTimeoutJob = scope.launch {
                    delay(2500L)
                    val writeTimedOut: Boolean
                    synchronized(queueLock) {
                        if (awaitingWriteCallback) {
                            awaitingWriteCallback = false
                            awaitingDeviceResponse = false
                            isWriting = false
                            activeCommand = null
                            writeTimedOut = true
                        } else {
                            writeTimedOut = false
                        }
                    }
                    if (writeTimedOut) {
                        processNextCommand()
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "BLE-Schreiben fehlgeschlagen, Queue-Status wird zurückgesetzt", e)
            synchronized(queueLock) {
                awaitingWriteCallback = false
                awaitingDeviceResponse = false
                isWriting = false
                activeCommand = null
            }
        }
    }

    private fun resolveGroupSenderAndBody(rawPayload: String): Triple<String?, String?, String> {
        val colonSpaceIdx = rawPayload.indexOf(": ")
        if (colonSpaceIdx in 1..47) {
            val rawSender = rawPayload.substring(0, colonSpaceIdx).trim()
            val body = rawPayload.substring(colonSpaceIdx + 2).trim()
            return Triple(rawSender, resolveContactName(rawSender, _contacts.value), body)
        }
        val colonIdx = rawPayload.indexOf(":")
        if (colonIdx in 1..47) {
            val rawSender = rawPayload.substring(0, colonIdx).trim()
            val body = rawPayload.substring(colonIdx + 1).trim()
            if (body.isNotEmpty()) {
                return Triple(rawSender, resolveContactName(rawSender, _contacts.value), body)
            }
        }
        return Triple(null, null, rawPayload.trim())
    }

    private fun resolveContactName(
        rawSender: String,
        contactsList: List<MeshContact>,
        manualAliases: Map<String, String> = _manualGroupAliases.value
    ): String {
        val trimmedSender = rawSender.trim()
        val senderLower = trimmedSender.lowercase()
        if (senderLower.isEmpty()) return trimmedSender

        for ((rawChatName, rawManualAlias) in manualAliases) {
            val chatRawLower = rawChatName.trim().lowercase()
            val aliasVal = rawManualAlias.trim()
            if (aliasVal.isNotEmpty() && senderLower == chatRawLower) {
                return aliasVal
            }
        }

        for (c in contactsList) {
            val aliasRaw = c.aliasName.trim()
            val origRaw = c.originalName.trim()
            val prefixLower = c.pubKeyPrefixHex.lowercase()

            val knownKeys = listOf(aliasRaw, origRaw)
                .map { it.lowercase() }
                .filter { it.isNotEmpty() }

            val matchesContact = knownKeys.contains(senderLower) ||
                (prefixLower.isNotEmpty() && senderLower.startsWith(prefixLower))

            if (matchesContact) {
                val chosen = if (aliasRaw.isNotEmpty()) aliasRaw else origRaw
                if (chosen.isNotEmpty()) return chosen
            }
        }

        return trimmedSender
    }

    private fun applyBatteryVoltageFromBytes(frame: ByteArray, offset: Int) {
        if (offset < 0 || frame.size < offset + 2) return
        val mv = (frame[offset].toInt() and 0xFF) or ((frame[offset + 1].toInt() and 0xFF) shl 8)
        if (mv in 2500..5500) {
            _deviceBatteryMilliVolts.value = mv
            _deviceBatteryPercent.value = milliVoltsToPercent(mv)
            _deviceBatteryUpdatedAtMs.value = System.currentTimeMillis()
        } else {
            Log.w(TAG, "Unplausible battery voltage received: ${mv}mV (frame len=${frame.size})")
        }
    }

    fun expireStaleBatteryIfNeeded(nowMs: Long = System.currentTimeMillis()) {
        val updatedAt = _deviceBatteryUpdatedAtMs.value ?: return
        if (nowMs - updatedAt > BATTERY_STALE_TIMEOUT_MS) {
            _deviceBatteryPercent.value = null
            _deviceBatteryMilliVolts.value = null
            _deviceBatteryUpdatedAtMs.value = null
        }
    }

    private fun milliVoltsToPercent(mv: Int): Int {
        val curve = arrayOf(
            3300 to 0,
            3600 to 15,
            3700 to 50,
            3800 to 72,
            3950 to 88,
            4200 to 100
        )
        if (mv <= curve.first().first) return curve.first().second
        if (mv >= curve.last().first) return curve.last().second
        for (i in 0 until curve.size - 1) {
            val (v0, p0) = curve[i]
            val (v1, p1) = curve[i + 1]
            if (mv in v0..v1) {
                val ratio = (mv - v0).toFloat() / (v1 - v0).toFloat()
                return (p0 + ratio * (p1 - p0)).toInt().coerceIn(0, 100)
            }
        }
        return 0
    }

    private fun handleIncomingFrame(frame: ByteArray) {
        if (frame.isEmpty()) return
        val opcode = frame[0]
        val answeredCmd = releaseCommandLockAndContinue(opcode)
        if (opcode == MeshCoreResp.CODE_SENT) rememberEstimatedAckTimeout(frame, answeredCmd)
        when (opcode) {
            MeshCoreResp.CODE_SENT -> {
                assignExpectedAckFromSentResponse(frame, answeredCmd)
            }
            MeshCoreResp.BATT_AND_STORAGE -> {
                applyBatteryVoltageFromBytes(frame, 1)
            }
            PUSH_SEND_CONFIRMED -> {
                val ackTag = if (frame.size >= 5) {
                    ByteBuffer.wrap(frame, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
                } else null
                markDirectMessageDelivered(ackTag)
            }
            MeshCoreResp.END_OF_CONTACTS -> {
                contactsSyncStartedAtMs = 0L
                loginAllAllowedRooms()
            }
            MeshCoreResp.NO_MORE_MESSAGES -> {
                Log.v(TAG, "Keine weiteren Nachrichten im Funkgerät")
                if (roomPostCounts.isNotEmpty() || roomDuplicateCounts.isNotEmpty()) {
                    val neu = roomPostCounts.entries.joinToString { "${it.key}=${it.value}" }
                    val doppelt = roomDuplicateCounts.entries.joinToString { "${it.key}=${it.value}" }
                    Log.i(TAG, "Roomserver-Abruf: neue Beiträge [$neu], doppelte verworfen [$doppelt]")
                    roomPostCounts.clear()
                    roomDuplicateCounts.clear()
                }
            }
            PUSH_LOGIN_SUCCESS -> handleRoomLoginResult(frame, true)
            PUSH_LOGIN_FAIL -> handleRoomLoginResult(frame, false)
            PUSH_MSG_WAITING -> {
                enqueueCommand(byteArrayOf(MeshCoreCmd.SYNC_NEXT_MESSAGE), expectsDeviceResponse = true)
            }
            PUSH_LOG_RX_DATA -> {
                handleRepeaterRxEcho(frame)
            }
            MeshCoreResp.CHANNEL_DATA_RECV -> {
                Log.d(TAG, "Kanal-Daten empfangen (Länge %d), Inhalt wird ignoriert".format(frame.size))
                enqueueCommand(byteArrayOf(MeshCoreCmd.SYNC_NEXT_MESSAGE), expectsDeviceResponse = true)
            }
            MeshCoreResp.SELF_INFO -> {
                // APP_START stoppt in der Firmware einen laufenden Kontakt-Iterator
                if (commandQueue.none { it.data.isNotEmpty() && it.data[0] == MeshCoreCmd.GET_CONTACTS }) {
                    contactsSyncStartedAtMs = 0L
                }
                // Layout (MyMesh.cpp, RESP_CODE_SELF_INFO): [0]=Opcode, [1]=Typ, [2]=TX-Power, [3]=Max-TX,
                // [4..35]=Public Key (32 Byte), danach Position, Flags, Radio-Parameter bis [57], ab [58] der Name.
                if (frame.size >= 36) {
                    val pubKeyHex = frame.copyOfRange(4, 36).joinToString("") { "%02x".format(it) }
                    val storedPubKeyHex = prefs.getString("device_pubkey_hex", null)
                    prefs.edit().putString("device_pubkey_hex", pubKeyHex).apply()
                    // Nur ein anderer Public Key bedeutet ein anderes Gerät. Ein umbenannter Knoten behält seine Freigaben,
                    // ebenso ein Wechsel der Verbindungsart (BLE <-> WLAN) oder der Adresse (IP <-> DynDNS).
                    // Ist noch keiner gespeichert (Update von älterer Version), wird nur gespeichert.
                    if (storedPubKeyHex != null && storedPubKeyHex != pubKeyHex) {
                        Log.i(TAG, "Anderer Public Key erkannt, Gerätedaten werden zurückgesetzt")
                        // Kanalnummern gelten nur pro Gerät: Gruppenchat-Verlauf des bisherigen Geräts ablegen,
                        // den des neuen Geräts (falls früher schon verbunden) wiederherstellen
                        archiveChannelMessagesForNode("pk:$storedPubKeyHex")
                        wipeNodeScopedData()
                        restoreChannelMessagesForNode("pk:$pubKeyHex")
                        syncContacts()
                        syncChannelsFromDevice()
                    }
                }
                if (frame.size > 58) {
                    val nameBytes = frame.copyOfRange(58, frame.size)
                    val decoded = decodeCleanUtf8(nameBytes)
                    if (decoded.isNotBlank()) {
                        prefs.edit().putString("device_node_name", decoded).apply()
                        _deviceNodeName.value = decoded
                    }
                }
            }
            MeshCoreResp.CONTACT -> {
                if (frame.size >= 132) {
                    val nodeType = if (frame.size > 33) (frame[33].toInt() and 0xFF) else 1
                    val prefixBytes = frame.copyOfRange(1, 7)
                    val fullKeyHex = frame.copyOfRange(1, 33).joinToString("") { "%02x".format(it) }
                    val prefixHex = prefixBytes.joinToString("") { "%02x".format(it) }
                    if (nodeType == 2) {
                        val filtered = _contacts.value.filterNot { it.pubKeyPrefixHex == prefixHex }
                        if (filtered.size != _contacts.value.size) {
                            _contacts.value = filtered
                            saveCachedContacts(filtered)
                        }
                    } else {
                        val nameBytes = frame.copyOfRange(100, 132)
                        val origName = decodeCleanUtf8(nameBytes).ifBlank { "Node $prefixHex" }
                        val aliasName = prefs.getString("contact_alias_$prefixHex", "") ?: ""

                        val allowedSet = prefs.getStringSet("allowed_contacts", emptySet()) ?: emptySet()
                        val isAllowed = allowedSet.contains(prefixHex)

                        val updated = _contacts.value.filterNot { it.pubKeyPrefixHex == prefixHex } +
                                MeshContact(prefixHex, prefixBytes, origName, aliasName, isAllowed, nodeType, fullPubKeyHex = fullKeyHex)
                        _contacts.value = updated
                        saveCachedContacts(updated)
                        refreshExistingMessageSenderNames(updated)
                    }
                }
            }
            MeshCoreResp.CHANNEL_INFO -> {
                if (frame.size >= 34) {
                    val idx = frame[1].toInt() and 0xFF
                    if (idx in 0 until MAX_CHANNELS) {
                        val nameSlice = frame.copyOfRange(2, 34)
                        val zeroIdx = nameSlice.indexOf(0.toByte()).let { if (it >= 0) it else nameSlice.size }
                        val rawNameUtf8 = String(nameSlice, 0, zeroIdx, Charsets.UTF_8)
                        val decodedName = sanitizeChannelName(rawNameUtf8)
                        val pskBytes = if (frame.size >= 50) frame.copyOfRange(34, 50) else ByteArray(16)
                        val hasPsk = if (frame.size >= 50) {
                            pskBytes.any { it.toInt() != 0 }
                        } else {
                            prefs.getBoolean("device_channel_has_psk_$idx", false)
                        }
                        val channelHashInt = computeChannelHashByte(pskBytes)

                        if (decodedName.isNotBlank()) {
                            prefs.edit()
                                .putString("device_channel_name_$idx", decodedName)
                                .putBoolean("device_channel_has_psk_$idx", hasPsk)
                                .remove("device_channel_secret_hex_$idx")
                                .putInt("device_channel_hash_$idx", channelHashInt ?: -1)
                                .apply()
                        } else {
                            prefs.edit()
                                .remove("device_channel_name_$idx")
                                .remove("device_channel_has_psk_$idx")
                                .remove("device_channel_secret_hex_$idx")
                                .remove("device_channel_hash_$idx")
                                .apply()
                        }

                        _channels.value = loadCachedDeviceChannels()
                    }
                }
            }
            MeshCoreResp.CONTACT_MSG_RECV -> {
                if (frame.size > 13) {
                    val prefixHex = frame.copyOfRange(1, 7).joinToString("") { "%02x".format(it) }
                    processIncomingContactText(prefixHex, frame[8].toInt() and 0xFF, frame.copyOfRange(13, frame.size), extractSenderSec(frame, 9))
                }
                enqueueCommand(byteArrayOf(MeshCoreCmd.SYNC_NEXT_MESSAGE), expectsDeviceResponse = true)
            }
            MeshCoreResp.CONTACT_MSG_RECV_V3 -> {
                if (frame.size > 16) {
                    val prefixHex = frame.copyOfRange(4, 10).joinToString("") { "%02x".format(it) }
                    processIncomingContactText(prefixHex, frame[11].toInt() and 0xFF, frame.copyOfRange(16, frame.size), extractSenderSec(frame, 12))
                }
                enqueueCommand(byteArrayOf(MeshCoreCmd.SYNC_NEXT_MESSAGE), expectsDeviceResponse = true)
            }
            MeshCoreResp.CHANNEL_MSG_RECV -> {
                if (frame.size > 8) {
                    val chIdx = frame[1].toInt() and 0xFF
                    val senderSec = extractSenderSec(frame, 4)
                    val rawText = decodeCleanUtf8(frame.copyOfRange(8, frame.size))
                    if (rawText.isNotBlank()) addIncomingChannelMessageIfAllowed(chIdx, rawText, senderSec)
                }
                enqueueCommand(byteArrayOf(MeshCoreCmd.SYNC_NEXT_MESSAGE), expectsDeviceResponse = true)
            }
            MeshCoreResp.CHANNEL_MSG_RECV_V3 -> {
                if (frame.size > 11) {
                    val chIdx = frame[4].toInt() and 0xFF
                    val senderSec = extractSenderSec(frame, 7)
                    val rawText = decodeCleanUtf8(frame.copyOfRange(11, frame.size))
                    if (rawText.isNotBlank()) addIncomingChannelMessageIfAllowed(chIdx, rawText, senderSec)
                }
                enqueueCommand(byteArrayOf(MeshCoreCmd.SYNC_NEXT_MESSAGE), expectsDeviceResponse = true)
            }
            MeshCoreResp.OK -> {
                Log.v(TAG, "Quittung OK vom Funkgerät")
            }
            MeshCoreResp.ERR -> {
                val errCode = if (frame.size > 1) (frame[1].toInt() and 0xFF) else -1
                Log.w(TAG, "Funkgerät meldet Fehler (ERR), Fehlercode=$errCode")
                failMessageAfterDeviceError(answeredCmd, errCode)
            }
            else -> {
                Log.d(TAG, "Unbekannter Opcode 0x%02X, Länge %d".format(opcode.toInt() and 0xFF, frame.size))
            }
        }
    }

    /** sender_timestamp in Sekunden, oder null bei ungültigem Wert (dann kein Duplikat-Check). */
    private fun extractSenderSec(frame: ByteArray, offset: Int): Long? {
        if (offset < 0 || offset + 4 > frame.size) return null
        val sec = ByteBuffer.wrap(frame, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
        return if (sec in 1_577_836_800L..4_102_444_800L) sec else null
    }

    private fun decodeCleanUtf8(bytes: ByteArray): String {
        val raw = String(bytes, Charsets.UTF_8).trimEnd('\u0000')
        return sanitizeText(raw)
    }

    private fun sanitizeText(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val cp = input.codePointAt(i)
            val charCount = Character.charCount(cp)
            val isControl = Character.isISOControl(cp) && cp != 10 && cp != 13
            val isReplacementChar = cp == 0xFFFD
            val isPrivateUse = cp in 0xE000..0xF8FF
            if (!isControl && !isReplacementChar && !isPrivateUse) {
                sb.appendCodePoint(cp)
            }
            i += charCount
        }
        return sb.toString().replace("\r", " ").replace("\n", " ").trim()
    }

    /** Roomserver-Beiträge (txt_type 2) tragen die ersten 4 Bytes des Autor-Schlüssels vor dem Text. */
    private fun processIncomingContactText(prefixHex: String, txtType: Int, payload: ByteArray, senderTsSec: Long?) {
        var author: String? = null
        var body = payload
        if (txtType == TXT_TYPE_SIGNED_PLAIN && payload.size > 4) {
            val authorHex = payload.copyOfRange(0, 4).joinToString("") { "%02x".format(it) }
            author = _contacts.value.firstOrNull { it.pubKeyPrefixHex.startsWith(authorHex) }?.displayName
                ?: tr("Teilnehmer {0}", authorHex)
            body = payload.copyOfRange(4, payload.size)
        }
        val text = decodeCleanUtf8(body)
        if (text.isNotBlank()) addIncomingContactMessageIfAllowed(prefixHex, text, senderTsSec, author)
    }

    private fun addIncomingContactMessageIfAllowed(prefixHex: String, text: String, senderTsSec: Long? = null, authorName: String? = null) {
        val allowedSet = prefs.getStringSet("allowed_contacts", emptySet()) ?: emptySet()
        if (!allowedSet.contains(prefixHex)) return

        val senderDisplay = _contacts.value.firstOrNull { it.pubKeyPrefixHex == prefixHex }?.displayName
        val receivedTs = System.currentTimeMillis()
        val resolvedTitle = senderDisplay?.takeIf { it.isNotBlank() } ?: tr("Kontakt {0}", prefixHex)
        val senderName = authorName ?: senderDisplay
        var duplicate = false
        updateMessages { list ->
            // Sender wiederholen DMs mit anderem Attempt-Byte; die Firmware stellt jede Kopie einzeln zu
            duplicate = isDuplicateIncomingDm(list, prefixHex, senderTsSec, text, senderName)
            if (duplicate) list else list + ChatMessage(
                targetId = prefixHex,
                senderName = senderName,
                text = text,
                isFromMe = false,
                deliveryStatus = DeliveryStatus.DELIVERED,
                timestamp = receivedTs,
                senderTimestampSec = senderTsSec
            )
        }
        if (duplicate) {
            Log.d(TAG, "Doppelte eingehende Nachricht von $prefixHex verworfen")
            if (authorName != null) roomDuplicateCounts.merge(prefixHex, 1) { a, b -> a + b }
            return
        }
        if (authorName != null) {
            roomPostCounts.merge(prefixHex, 1) { a, b -> a + b }
            Log.d(TAG, "Roomserver-Beitrag von $authorName in $prefixHex (Server-Zeit ${senderTsSec ?: "?"})")
        }
        markTargetUnreadAndPlaySound(prefixHex, resolvedTitle, text)
    }

    // senderTsSec: Zeitstempel des Absenders (Sekunden) oder null, wenn ungültig/fehlend
    private fun addIncomingChannelMessageIfAllowed(channelIndex: Int, rawText: String, senderTsSec: Long?) {
        val allowedSet = prefs.getStringSet("allowed_channels", emptySet()) ?: emptySet()
        if (!allowedSet.contains(channelIndex.toString())) return

        val (rawSender, sender, body) = resolveGroupSenderAndBody(rawText)
        val targetId = "ch_$channelIndex"
        val receivedTs = System.currentTimeMillis()
        val cleanRawSender = rawSender ?: sender
        val currentHistory = _messages.value
        if (isDuplicateIncomingChannelMessage(
                history = currentHistory,
                targetId = targetId,
                text = body,
                senderName = sender,
                rawSenderName = cleanRawSender,
                timestampSec = senderTsSec,
                receivedAtMs = receivedTs
            )
        ) {
            Log.d(TAG, "Doppelte Gruppenchat-Nachricht auf $targetId verworfen")
            return
        }

        val channelTitle = _channels.value.firstOrNull { it.index == channelIndex }?.displayName
            ?: tr("Kanal {0}", channelIndex)
        val notifTitle = if (!sender.isNullOrBlank()) "$channelTitle · $sender" else channelTitle
        updateMessages { list ->
            if (isDuplicateIncomingChannelMessage(
                    history = list,
                    targetId = targetId,
                    text = body,
                    senderName = sender,
                    rawSenderName = cleanRawSender,
                    timestampSec = senderTsSec,
                    receivedAtMs = receivedTs
                )
            ) {
                list
            } else {
                list + ChatMessage(
                    targetId = targetId,
                    senderName = sender,
                    rawSenderName = cleanRawSender,
                    text = body,
                    isFromMe = false,
                    deliveryStatus = DeliveryStatus.DELIVERED,
                    timestamp = receivedTs,
                    senderTimestampSec = senderTsSec
                )
            }
        }
        markTargetUnreadAndPlaySound(targetId, notifTitle, body)
    }

    fun toggleContactAllowed(prefixHex: String, allowed: Boolean) {
        val current = (prefs.getStringSet("allowed_contacts", emptySet()) ?: emptySet()).toMutableSet()
        if (allowed) {
            current.add(prefixHex)
        } else {
            current.remove(prefixHex)
            removeUnreadTargetId(prefixHex)
            clearRoomPassword(prefixHex)
        }
        prefs.edit().putStringSet("allowed_contacts", current).apply()

        val updatedAllowed = _contacts.value.map {
            if (it.pubKeyPrefixHex == prefixHex) it.copy(isAllowedForKid = allowed) else it
        }
        _contacts.value = updatedAllowed
        saveCachedContacts(updatedAllowed)
    }

    fun toggleChannelAllowed(channelIndex: Int, allowed: Boolean) {
        val current = (prefs.getStringSet("allowed_channels", emptySet()) ?: emptySet()).toMutableSet()
        val key = channelIndex.toString()
        if (allowed) {
            current.add(key)
        } else {
            current.remove(key)
            removeUnreadTargetId("ch_$channelIndex")
        }
        prefs.edit().putStringSet("allowed_channels", current).apply()

        _channels.value = _channels.value.map {
            if (it.index == channelIndex) it.copy(isAllowedForKid = allowed) else it
        }
    }
}
