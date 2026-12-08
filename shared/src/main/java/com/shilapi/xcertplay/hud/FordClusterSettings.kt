package com.shilapi.xcertplay.hud

import android.content.Context

/**
 * The settings behind Ford cluster output: one switch for both exits, plus the ports.
 *
 * The switch is on by default, because a SYNC+ unit shows nothing on the cluster until one of the
 * exits talks to it, and that is the point of this build.
 *
 * The ports are configurable because the instrument process does not dial the same port on every
 * model: i.MX8 SYNC+ units use 9293, other builds (Lincoln Corsair and siblings) listen on 9394 or
 * the 54321..54326 range. Whatever a unit dials has to be bound here or the gateway never sees it.
 *
 * Nothing can be detected on a port we do not listen on - a refused connect leaves no trace we are
 * allowed to read on the car - so the way to "find" a port is to bind a candidate set, notice which
 * one actually authenticates, and remember it for the next start ([learnedPort]).
 */
object FordClusterSettings {
    private const val PREFS = "diplay_ford_cluster"
    private const val KEY_ENABLED = "ford_cluster_enabled"
    private const val KEY_EXTRA_PORTS = "ford_cluster_ports"
    private const val KEY_LEARNED_PORT = "ford_cluster_learned_port"

    const val DEFAULT_ENABLED = true

    /** A typed range is expanded; this keeps a typo like 1-65535 from claiming every fd. */
    const val MAX_PORTS = 256

    /** Kept separate from [enabled] so the default is testable without a Context. */
    fun resolve(stored: Boolean?): Boolean = stored ?: DEFAULT_ENABLED

    fun enabled(context: Context): Boolean = resolve(
        prefs(context).let { prefs ->
            if (prefs.contains(KEY_ENABLED)) prefs.getBoolean(KEY_ENABLED, DEFAULT_ENABLED) else null
        },
    )

    fun setEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()

    /** Ports typed in by hand, on top of [BaiduHudWire.NAVIGATION_PORTS]. Accepts 9294,9300-9310. */
    fun extraPorts(context: Context): List<Int> = parsePorts(prefs(context).getString(KEY_EXTRA_PORTS, null))

    fun setExtraPorts(context: Context, raw: String?) =
        prefs(context).edit().putString(KEY_EXTRA_PORTS, raw.orEmpty().trim()).apply()

    /**
     * The port an instrument authenticated on, remembered from a previous run. 0 when nothing has
     * been learned yet.
     */
    fun learnedPort(context: Context): Int = prefs(context).getInt(KEY_LEARNED_PORT, 0)

    fun setLearnedPort(context: Context, port: Int) =
        prefs(context).edit().putInt(KEY_LEARNED_PORT, if (port in 1..65535) port else 0).apply()

    /**
     * Everything the gateway should bind. The learned port comes first so a known unit answers on
     * its first dial; the base list follows so a different model still lands, and the typed extras
     * come last.
     */
    fun ports(context: Context): List<Int> {
        val learned = learnedPort(context)
        val hands = extraPorts(context)
        return mergePorts(
            if (learned in 1..65535) listOf(learned) + BaiduHudWire.NAVIGATION_PORTS else BaiduHudWire.NAVIGATION_PORTS,
            hands,
        )
    }

    /** Pure helpers, kept out of the Context path so they are testable. */
    fun parsePorts(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<Int>()
        for (token in raw.split(',', ';', ' ', '\n', '\t', '，')) {
            val text = token.trim()
            if (text.isEmpty()) continue
            val dash = text.indexOf('-')
            if (dash > 0) {
                val from = text.substring(0, dash).trim().toIntOrNull() ?: continue
                val to = text.substring(dash + 1).trim().toIntOrNull() ?: continue
                if (from > to) continue
                for (port in from..minOf(to, from + MAX_PORTS - 1)) {
                    if (port in 1..65535 && port !in out) out += port
                    if (out.size >= MAX_PORTS) break
                }
            } else {
                val port = text.toIntOrNull() ?: continue
                if (port in 1..65535 && port !in out) out += port
            }
            if (out.size >= MAX_PORTS) break
        }
        return out.take(MAX_PORTS)
    }

    fun mergePorts(base: List<Int>, extra: List<Int>): List<Int> = (base + extra).distinct()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
