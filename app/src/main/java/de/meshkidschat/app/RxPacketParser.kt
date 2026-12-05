package de.meshkidschat.app

/** Parser fuer rohe Mesh-Pakete aus PUSH_LOG_RX_DATA (Layout laut Firmware src/Packet.h und Packet.cpp). */
internal object RxPacketParser {
    private const val ROUTE_TYPE_TRANSPORT_FLOOD = 0x00
    private const val ROUTE_TYPE_TRANSPORT_DIRECT = 0x03
    private const val PAYLOAD_TYPE_GRP_TXT = 0x05
    private const val MAX_PATH_SIZE = 64

    /**
     * Liest das Kanal-Hash-Byte eines GRP_TXT-Pakets.
     * PUSH_LOG_RX_DATA layout: [0]=0x88, [1]=snr*4, [2]=rssi, [3..]=raw wire packet
     * Wire packet: header, [transport_codes 4B], path_len, path, payload
     */
    fun extractGrpTxtChannelHash(frame: ByteArray): Int? {
        if (frame.size < 6) return null
        val pktStart = 3
        val header = frame[pktStart].toInt() and 0xFF
        val routeType = header and 0x03
        val payloadType = (header shr 2) and 0x0F
        if (payloadType != PAYLOAD_TYPE_GRP_TXT) return null

        // Nur TRANSPORT_FLOOD (0) und TRANSPORT_DIRECT (3) tragen 4 Byte transport_codes nach dem Header
        val hasTransportCodes =
            (routeType == ROUTE_TYPE_TRANSPORT_FLOOD || routeType == ROUTE_TYPE_TRANSPORT_DIRECT)
        val pathLenOffset = pktStart + 1 + if (hasTransportCodes) 4 else 0
        if (frame.size <= pathLenOffset) return null

        val pathLenByte = frame[pathLenOffset].toInt() and 0xFF
        val hashSize = ((pathLenByte shr 6) and 0x03) + 1
        val hopCount = pathLenByte and 0x3F
        // Wie Packet::isValidPathLen: Hash-Groesse 4 ist reserviert, Pfad max. 64 Byte
        if (hashSize == 4) return null
        val pathByteLen = hopCount * hashSize
        if (pathByteLen > MAX_PATH_SIZE) return null

        // GRP_TXT payload begins directly after [path_len (1B)] + [path (pathByteLen B)]:
        // payload[0] = channel_hash (1 byte = SHA256(channel_secret)[0])
        val payloadOffset = pathLenOffset + 1 + pathByteLen
        if (frame.size <= payloadOffset) return null

        return frame[payloadOffset].toInt() and 0xFF
    }
}
