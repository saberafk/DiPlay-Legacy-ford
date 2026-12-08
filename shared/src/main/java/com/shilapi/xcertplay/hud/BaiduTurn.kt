package com.shilapi.xcertplay.hud

/**
 * Apple maneuver type -> the icon code the SYNC+ instrument app understands.
 *
 * The names match the icon resources of that app one to one (turn_back / turn_front /
 * turn_right_front / turn_right / turn_dest / turn_left / turn_left_front / turn_ring /
 * turn_ring_out). An unmapped type falls back to turn_front, which is safe but silent; [isKnown]
 * is what lets the diagnostics page show which types are still missing.
 */
internal object BaiduTurn {
    fun code(apple: Int): Int = when {
        apple in 28..46 -> 10 // roundabout exits -> ring_out
        apple == 1 -> 7
        apple == 2 -> 3
        apple == 4 -> 0
        apple == 6 -> 9
        apple == 7 -> 10
        apple == 10 -> 24
        apple == 12 -> 24
        apple == 13 -> 8
        apple == 14 -> 2
        apple == 18 || apple == 19 || apple == 26 -> 0
        apple == 20 -> 7
        apple == 21 -> 2
        apple == 22 -> 8
        apple == 23 -> 2
        apple == 24 || apple == 25 || apple == 27 -> 24
        apple == 47 -> 7
        apple == 48 -> 2
        apple == 49 -> 8
        apple == 50 -> 2
        apple == 52 -> 8
        apple == 53 -> 2
        else -> 1
    }

    fun isKnown(apple: Int): Boolean = when (apple) {
        in 28..46 -> true
        1, 2, 4, 6, 7, 10, 12, 13, 14, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 47, 48, 49, 50, 52, 53 -> true
        else -> false
    }

    fun name(code: Int): String = when (code) {
        0 -> "turn_back"
        1 -> "turn_front"
        2 -> "turn_right_front"
        3 -> "turn_right"
        7 -> "turn_left"
        8 -> "turn_left_front"
        9 -> "turn_ring"
        10 -> "turn_ring_out"
        24 -> "turn_dest"
        else -> ""
    }
}
