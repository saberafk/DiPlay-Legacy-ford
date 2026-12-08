package com.shilapi.xcertplay.hud

import android.content.Context

/**
 * The settings behind Ford cluster output: one switch for both exits, plus the port list.
 *
 * The switch is on by default, because a SYNC+ unit shows nothing on the cluster until one of the
 * exits talks to it, and that is the point of this build.
 *
 * The ports are configurable because the instrument process does not dial the same port on every
 * model: i.MX8 SYNC+ units use 9293, while other builds (Lincoln Corsair and siblings) listen on
 * 9394 or the 54321..54326 range. Whatever a unit dials, it must be in this list or the gateway
 * never sees it.
 */
object FordClusterSettings {
    private const val PREFS = "diplay_ford_cluster"
    private const val KEY_ENABLED = "ford_cluster_enabled"
    private const val KEY_EXTRA_PORTS = "ford_cluster_ports"

    const val DEFAULT_ENABLED = true

    /** Kept separate from [enabled] so the default is testable without a Context. */
    fun resolve(stored: Boolean?): Boolean = stored ?: DEFAULT_ENABLED

    fun enabled(context: Context): Boolean = resolve(
        prefs(context).let { prefs ->
            if (prefs.contains(KEY_ENABLED)) prefs.getBoolean(KEY_ENABLED, DEFAULT_ENABLED) else null
        },
    )

    fun setEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()

    /** Ports typed in by hand, on top of [BaiduHudWire.NAVIGATION_PORTS]. */
    fun extraPorts(context: Context): List<Int> = parsePorts(prefs(context).getString(KEY_EXTRA_PORTS, null))

    fun setExtraPorts(context: Context, raw: String?) =
        prefs(context).edit().putString(KEY_EXTRA_PORTS, raw.orEmpty().trim()).apply()

    /** Everything the gateway should bind, base list first so the common port wins. */
    fun ports(context: Context): List<Int> = mergePorts(BaiduHudWire.NAVIGATION_PORTS, extraPorts(context))

    /** Pure helpers, kept out of the Context path so they are testable. */
    fun parsePorts(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(',', ' ', '\n')
            .mapNotNull { part -> part.trim().toIntOrNull() }
            .filter { it in 1..65535 }
            .distinct()
    }

    fun mergePorts(base: List<Int>, extra: List<Int>): List<Int> = (base + extra).distinct()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
