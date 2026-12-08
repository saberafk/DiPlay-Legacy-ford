package com.shilapi.xcertplay.hud

import java.nio.charset.StandardCharsets
import org.json.JSONObject

/**
 * The wire format the SYNC+ instrument process speaks: a 4-byte big-endian length, the JSON body,
 * then CRLF, one message per frame. Ports are tried one by one, see [NAVIGATION_PORTS].
 *
 * Envelope: {"data":{"messageType":N,"messageData":{...}},
 *            "error":{"errorCode":0,"errorMessage":"ok"},"msgId":N,"sendTime":ms}
 */
internal object BaiduHudWire {
    /** 9293 is the primary port; the rest are alternates seen on different SYNC+ builds. */
    val NAVIGATION_PORTS: List<Int> = listOf(9293, 9394, 9410) + (54321..54326)

    fun frame(text: String): ByteArray {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        val frame = ByteArray(bytes.size + 6)
        frame[0] = (bytes.size ushr 24).toByte()
        frame[1] = (bytes.size ushr 16).toByte()
        frame[2] = (bytes.size ushr 8).toByte()
        frame[3] = bytes.size.toByte()
        System.arraycopy(bytes, 0, frame, 4, bytes.size)
        frame[bytes.size + 4] = 0x0D
        frame[bytes.size + 5] = 0x0A
        return frame
    }

    fun lengthOf(data: ByteArray, offset: Int = 0): Int =
        ((data[offset].toInt() and 0xff) shl 24) or
            ((data[offset + 1].toInt() and 0xff) shl 16) or
            ((data[offset + 2].toInt() and 0xff) shl 8) or
            (data[offset + 3].toInt() and 0xff)

    fun envelope(
        messageType: Int,
        messageData: JSONObject,
        messageId: Int,
        sendTime: Long = System.currentTimeMillis(),
    ): String = JSONObject()
        .put("data", JSONObject().put("messageType", messageType).put("messageData", messageData))
        .put("error", JSONObject().put("errorCode", 0).put("errorMessage", "ok"))
        .put("msgId", messageId)
        .put("sendTime", sendTime)
        .toString()

    fun maneuver(
        maneuverName: String,
        straight: Boolean,
        distance: Int,
        nextRoadName: String,
        currentRoadName: String,
        maneuverTips: String,
    ): JSONObject = JSONObject()
        .put("maneuverName", maneuverName)
        .put("icon_name", iconOf(maneuverName))
        .put("straight", straight)
        .put("distance", distance)
        .put("nextRoadName", nextRoadName)
        .put("currentRoadName", currentRoadName)
        .put("maneuverTips", maneuverTips)
        .put("isHighWay", false)
        .put("laneCount", 0)
        .put("latitude", 0.0)
        .put("longitude", 0.0)
        // The instrument app reads this misspelling on some builds; keep both keys.
        .put("longtitude", 0.0)

    /** Arrival carries only these seven fields; the wider body above makes some builds ignore it. */
    fun arrived(): JSONObject = JSONObject()
        .put("maneuverName", "turn_dest")
        .put("icon_name", iconOf("turn_dest"))
        .put("straight", false)
        .put("distance", 0)
        .put("nextRoadName", "")
        .put("currentRoadName", "")
        .put("maneuverTips", "")

    fun remain(remainDistance: Int, remainTime: Int): JSONObject =
        JSONObject().put("remainDistance", remainDistance).put("remainTime", remainTime)

    fun road(currentRoadName: String): JSONObject = JSONObject().put("currentRoadName", currentRoadName)

    fun tips(distance: Int, road: String): String {
        val name = road.trim()
        return when {
            distance <= 0 -> if (name.isNotEmpty()) "沿" + name + " 行驶" else ""
            name.isEmpty() -> distance.toString() + "米后"
            else -> distance.toString() + "米后进入" + name
        }
    }

    fun iconOf(name: String): String = if (name.isEmpty()) "" else name + ".png"
}
