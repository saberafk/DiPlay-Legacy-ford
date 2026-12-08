package com.shilapi.xcertplay.hud

import android.content.Context

/**
 * The one switch behind Ford cluster output: broadcast to the instrument app plus the local TCP
 * gateway, both or neither. Default on, because a SYNC+ unit shows nothing on the cluster until one
 * of those channels talks to it, and that is the whole point of this build.
 */
object FordClusterSettings {
    private const val PREFS = "diplay_ford_cluster"
    private const val KEY_ENABLED = "ford_cluster_enabled"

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

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
