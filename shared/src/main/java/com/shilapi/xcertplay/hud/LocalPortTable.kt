package com.shilapi.xcertplay.hud

import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.util.Log
import java.io.File

/**
 * Who is listening on which local port, read straight out of the kernel's socket table.
 *
 * A TCP connect probe can only answer "is this port answering right now", needs a timeout per port
 * and produces nothing when the answer is no. The tables answer the same question for every port at
 * once, in one file read, including the uid that owns the socket - which is what tells us whether
 * 9293 is held by Baidu Maps or by ourselves.
 *
 * Unreadable tables are not an error: /proc/net/tcp stopped being readable to apps on newer Android,
 * so callers treat an empty result as "no information" and keep their old behaviour.
 */
internal object LocalPortTable {
    private const val TAG = "xcertplay-ford-hud"
    private const val STATE_LISTEN = "0A"

    data class Entry(val port: Int, val uid: Int)

    /** Every listening socket the process can see, from both tables. */
    fun listening(): List<Entry> {
        val out = ArrayList<Entry>()
        for (path in listOf("/proc/net/tcp", "/proc/net/tcp6")) {
            val text = runCatching { File(path).readText() }.getOrNull() ?: continue
            out += parse(text)
        }
        return out
    }

    /**
     * Parses one table. Columns: sl, local_address, rem_address, st, tx:rx, tr:tm, retrnsmt, uid,
     * timeout, inode. Only LISTEN rows matter, and the port is the hex half of "IP:PORT".
     */
    fun parse(text: String): List<Entry> {
        val out = ArrayList<Entry>()
        for ((index, line) in text.lineSequence().withIndex()) {
            if (index == 0) continue // header
            val columns = line.trim().split(Regex("\\s+"))
            if (columns.size < 10) continue
            if (!columns[3].equals(STATE_LISTEN, ignoreCase = true)) continue
            val port = hexPort(columns[1])
            if (port <= 0) continue
            val uid = columns[7].toIntOrNull() ?: -1
            out += Entry(port, uid)
        }
        return out
    }

    private fun hexPort(local: String): Int {
        val colon = local.lastIndexOf(':')
        if (colon <= 0) return -1
        return local.substring(colon + 1).toIntOrNull(16) ?: -1
    }

    /** Ports held by some other app: trying to bind those would only fail. */
    fun heldByOthers(
        entries: List<Entry>,
        /** Our own uid, so our sockets are not reported as somebody else holding the port. */
        ownUid: Int = runCatching { Process.myUid() }.getOrDefault(-1),
    ): Map<Int, Int> = entries.filter { it.uid != ownUid }.associate { it.port to it.uid }

    /** "9293=com.baidu.BaiduMap" style summary; uid is used when no package owns it. */
    fun describe(context: Context?, held: Map<Int, Int>): String {
        if (held.isEmpty()) return "none"
        return held.entries.joinToString(",") { (port, uid) ->
            port.toString() + "=" + packageOf(context, uid)
        }
    }

    fun packageOf(context: Context?, uid: Int): String {
        if (context == null || uid < 0) return "uid:" + uid
        val packages = runCatching {
            context.packageManager.getPackagesForUid(uid)
        }.getOrNull()
        return packages?.firstOrNull() ?: "uid:" + uid
    }

    /** Logged once per bind attempt, bounded: a busy unit can hold a dozen candidates. */
    fun logHeld(held: Map<Int, Int>, context: Context?) {
        if (held.isEmpty()) return
        runCatching { Log.i(TAG, "candidate ports held by other apps: " + describe(context, held)) }
    }

    fun isAvailable(): Boolean = runCatching { File("/proc/net/tcp").canRead() }.getOrDefault(false)

    /** Kept for the diagnostics line: package manager lookups belong to the caller's Context. */
    fun ignored(): PackageManager? = null
}
