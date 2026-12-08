package com.shilapi.xcertplay.hud

import android.content.Intent

/**
 * Broadcast vocabulary of Baidu's own navigation app on the same head unit
 * (com.baidu.xiaoduos.instrumentcluster). The instrument app only listens for these actions, so
 * they are copied verbatim rather than designed.
 */
internal object BaiduClusterBroadcast {
    fun openSequence(): List<Intent> = listOf(
        Intent("ACTION_PHONE_NAV_ACTIVE_OPEN"),
        Intent("com.baidu.naviauto.STANDARD_BROADCAST_SEND")
            .putExtra("KEY_TYPE", "10101").putExtra("MODULE_TYPE", "NAVI"),
        Intent("com.baidu.naviauto.start_navigation"),
        Intent("com.baidu.car.navi.STATE").putExtra("state", "TRUE"),
    )

    fun closeSequence(): List<Intent> = listOf(
        Intent("ACTION_PHONE_NAV_ACTIVE_CLOSE"),
        Intent("com.baidu.naviauto.STANDARD_BROADCAST_SEND")
            .putExtra("KEY_TYPE", "10100").putExtra("MODULE_TYPE", "NAVI"),
        Intent("com.baidu.naviauto.stop_navigation"),
        Intent("com.baidu.car.navi.STATE").putExtra("state", "FALSE"),
    )

    /** One maneuver, with the field names repeated because different instrument builds read different ones. */
    fun maneuver(code: Int, name: String, distance: Int, road: String): Intent {
        val icon = if (name.isEmpty()) "" else name + ".png"
        return Intent("com.baidu.naviauto.action.send")
            .putExtra("KEY_TURNTYPE", code)
            .putExtra("turnType", code)
            .putExtra("maneuverId", code)
            .putExtra("resid", code)
            .putExtra("maneuverName", icon)
            .putExtra("icon_name", icon)
            .putExtra("distance", distance.toString())
            .putExtra("remainDistance", distance)
            .putExtra("remainDist", distance)
            .putExtra("remain_dist", distance)
            .putExtra("DistanceToNextManeuver", distance)
            .putExtra("maneuverTips", distance.toString() + " 米")
            .putExtra("StreetName", road)
            .putExtra("StreetName2", "")
            // The misspelling is the field the instrument app actually reads.
            .putExtra("CurentStreetName", road)
            .putExtra("CurentStreetName2", "")
            .putExtra("road_name", road)
    }

    fun info(name: String, distance: Int, nextRoadName: String): Intent =
        Intent("com.baidu.car.navi.INFO")
            .putExtra("name", name)
            .putExtra("distance", distance)
            .putExtra("nextRoadName", nextRoadName)
            .putExtra("laneCount", 0)
            .putExtra("latitude", 0.0)
            .putExtra("longitude", 0.0)

    fun remain(remainDistance: Int, remainTime: Int): Intent =
        Intent("com.baidu.car.navi.REMAIN")
            .putExtra("remainDistance", remainDistance)
            .putExtra("remainTime", remainTime)

    fun playing(title: String, playing: Boolean): Intent =
        Intent("com.baidu.car.radio.notify.PLAY_INFO")
            .putExtra("id", "diplay-ford-cluster")
            .putExtra("title", title)
            .putExtra("artist", "")
            .putExtra("album_name", "")
            .putExtra("source_name", "CarPlay")
            .putExtra("source_type", 0)
            .putExtra("is_playing", playing)
}
