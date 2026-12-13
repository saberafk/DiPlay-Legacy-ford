package com.shilapi.xcertplay.hud

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.shilapi.xcertplay.glance.CarPlayGlance
import java.util.concurrent.ConcurrentHashMap

/**
 * Cluster output for Ford/Lincoln SYNC+ head units. Two exits carry the same data, and both belong
 * to the one switch in [FordClusterSettings]:
 *
 * 1. broadcasts to the preinstalled instrument app (com.baidu.xiaoduos.instrumentcluster), using the
 *    vocabulary Baidu's own navigation app sends;
 * 2. [FordHudGateway], a localhost server the factory instrument process dials by itself.
 *
 * The guidance source is [CarPlayGlance]. iAP2 has no "route ended" flag, so a snapshot with no
 * maneuver, no remaining distance and no arrival time is treated as the end of the route.
 */
object BaiduClusterOutput {
    private const val TAG = "xcertplay-ford-cluster"
    private const val CLUSTER_PACKAGE = "com.baidu.xiaoduos.instrumentcluster"
    private const val DIAGNOSTICS_PREFS = "diplay_cluster_diag"
    private const val NO_MANEUVER_CLOSE_NS = 8_000_000_000L
    private const val DISCONNECT_HOLD_NS = 1_000_000_000L
    private const val REPEAT_INSTRUCTION_NS = 2_000_000_000L
    private const val REMAIN_REPEAT_NS = 15_000_000_000L

    private data class Instruction(val code: Int, val metres: Int, val road: String)

    private val lock = Any()
    private val holdHandler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var listening = false
    private var navigationOpen = false
    private var lastInstruction: Instruction? = null
    private var lastInstructionAt = 0L
    private var lastRemainingAt = 0L
    private var lastRemainingMeters = -1
    private var remainMetres: Int? = null
    private var remainSeconds: Int? = null
    private var lastSong = ""
    private var reportedInstruction = ""
    private var disconnectedSinceNs: Long? = null
    private var noManeuverSinceNs: Long? = null
    private var probeReported = false
    private val loggedActions = ConcurrentHashMap.newKeySet<String>()

    /** Session end must close the card even if this process never opened it. */
    @Volatile private var forceCloseOnClear = false
    private val glanceListener: (CarPlayGlance.Snapshot) -> Unit = { snapshot -> worker.submit { publish(snapshot) } }
    private val worker = NavigationOutputWorker("diplay-ford-cluster") {
        closeNavigation(force = forceCloseOnClear)
        forceCloseOnClear = false
    }
    private val closeAfterHold = Runnable { worker.submit { closeNavigation() } }
    private val closeAfterNoManeuver = Runnable { worker.submit { closeIfStillNoManeuver() } }

    /** True when the instrument app is installed, i.e. when broadcasts have a receiver. */
    fun available(context: Context): Boolean {
        val installed = runCatching {
            context.packageManager.getPackageInfo(CLUSTER_PACKAGE, 0)
        }.isSuccess
        if (!installed) {
            val first = synchronized(lock) {
                if (probeReported) false else {
                    probeReported = true
                    true
                }
            }
            if (first) Log.i(TAG, "instrument app unavailable; broadcasts disabled, gateway unaffected")
        }
        return installed
    }

    /**
     * Starts both exits when the setting is on. The gateway does not depend on the instrument app
     * being installed under that package name: on SYNC+ the cluster process may be a different one
     * that only ever dials the socket.
     */
    fun start(context: Context) {
        val app = context.applicationContext
        if (!FordClusterSettings.enabled(app)) {
            Log.i(TAG, "cluster output switched off in settings")
            return
        }
        val first: Boolean
        synchronized(lock) {
            appContext = app
            first = !listening
            listening = true
        }
        if (first) {
            Log.i(TAG, "cluster output started")
            CarPlayGlance.addListener(glanceListener)
        }
        worker.start { publish(CarPlayGlance.snapshot()) }
        // Remember which port this unit dials; it is bound first from the next start on, so a model
        // whose port is not in the built-in list avoids a whole refetch cycle on every boot.
        FordHudGateway.onPortLearned = { port ->
            if (FordClusterSettings.learnedPort(app) != port) {
                FordClusterSettings.setLearnedPort(app, port)
                Log.i(TAG, "instrument dialled port " + port + "; remembered for the next start")
            }
        }
        FordHudGateway.start(FordClusterSettings.ports(app), ::currentGuidance)
    }

    /** CarPlay session ended: drop queued work and close the card, as the phone's session owns it. */
    fun endSession() {
        forceCloseOnClear = true
        worker.clear()
    }

    /** The switch was turned off: stop following CarPlay, release the ports, close the card. */
    fun shutdown() {
        val wasListening = synchronized(lock) {
            val was = listening
            listening = false
            was
        }
        FordHudGateway.stop()
        worker.clear()
        if (wasListening) CarPlayGlance.removeListener(glanceListener)
        Log.i(TAG, "cluster output switched off; gateway ports released")
    }

    /** The port list changed: rebind the gateway, leave the broadcast side alone. */
    fun restartGateway(context: Context) {
        val app = context.applicationContext
        if (!FordClusterSettings.enabled(app)) return
        synchronized(lock) { appContext = app }
        FordHudGateway.stop()
        FordHudGateway.start(FordClusterSettings.ports(app), ::currentGuidance)
    }

    /** Another app wants the ports: give them up until the next start. */
    fun releasePort() {
        FordHudGateway.stop()
        Log.i(TAG, "hud gateway port released for another app")
    }

    fun describe(): String {
        val instruction = synchronized(lock) { lastInstruction }
        val turn = if (instruction != null) {
            " turn=" + instruction.code + " metres=" + instruction.metres + " road=" + instruction.road
        } else {
            " turn=-"
        }
        val (rm, rs) = synchronized(lock) { remainMetres to remainSeconds }
        val open = synchronized(lock) { navigationOpen }
        // Package names for the ports other apps hold: the gateway only knows the uids.
        val context = synchronized(lock) { appContext }
        val held = LocalPortTable.describe(context, FordHudGateway.heldPorts())
        return "fordCluster listening=" + listening + " open=" + open + turn +
            " remain=" + (rm ?: -1) + "m/" + (rs ?: -1) + "s " + FordHudGateway.describe() +
            " heldBy=" + held
    }

    private fun publish(snapshot: CarPlayGlance.Snapshot) {
        val context = synchronized(lock) { appContext } ?: return
        if (!snapshot.connected) {
            holdOrCloseAfterDisconnect()
            return
        }
        synchronized(lock) {
            disconnectedSinceNs = null
            remainMetres = snapshot.remainingMeters?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt()
            remainSeconds = snapshot.remainingSeconds?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt()
        }
        holdHandler.removeCallbacks(closeAfterHold)
        val routeEnded = snapshot.maneuverType == null && snapshot.remainingMeters == null &&
            snapshot.remainingSeconds == null && snapshot.arrivalEpochSeconds == null
        if (routeEnded) {
            if (synchronized(lock) { navigationOpen }) {
                Log.i(TAG, "route ended by the phone; closing the card now")
                closeNavigation()
            }
            return
        }
        val appleType = snapshot.maneuverType
        if (appleType == null) {
            val first: Boolean
            synchronized(lock) {
                first = noManeuverSinceNs == null
                if (first) noManeuverSinceNs = System.nanoTime()
            }
            if (first) {
                holdHandler.removeCallbacks(closeAfterNoManeuver)
                holdHandler.postDelayed(closeAfterNoManeuver, NO_MANEUVER_CLOSE_NS / 1_000_000L + 100L)
            }
            repeatCurrent(context)
            return
        }
        recordManeuverDiagnostics(context, appleType)
        val code = BaiduTurn.code(appleType)
        synchronized(lock) { noManeuverSinceNs = null }
        holdHandler.removeCallbacks(closeAfterNoManeuver)
        val remain = synchronized(lock) { remainMetres }
        // The arrival icon carries the remaining route distance, not the distance to the next turn.
        val rawDistance = if (code == 24 && remain != null) remain else snapshot.distanceMeters
        val distance = if (rawDistance < 0) 0 else rawDistance
        val instruction = Instruction(code, distance, clean(snapshot.road))
        if (instruction.metres == 0 && synchronized(lock) { lastInstruction == null }) {
            Log.i(TAG, "holding route-start zero distance turn=" + code)
            return
        }
        val now = System.nanoTime()
        val deliver: Boolean
        synchronized(lock) {
            if (!navigationOpen) openNavigation(context)
            val repeat = now - lastInstructionAt > REPEAT_INSTRUCTION_NS
            deliver = instruction != lastInstruction || repeat
            if (deliver) {
                lastInstruction = instruction
                lastInstructionAt = now
            }
        }
        if (deliver) deliverInstruction(context, instruction)
        publishRemaining(context, snapshot, now)
        publishSong(context, snapshot)
    }

    private fun openNavigation(context: Context) {
        for (intent in BaiduClusterBroadcast.openSequence()) send(context, intent)
        synchronized(lock) {
            navigationOpen = true
            lastInstruction = null
            lastInstructionAt = 0L
            disconnectedSinceNs = null
            noManeuverSinceNs = null
        }
        holdHandler.removeCallbacks(closeAfterHold)
        holdHandler.removeCallbacks(closeAfterNoManeuver)
        Log.i(TAG, "navigation card opened")
    }

    private fun closeNavigation(force: Boolean = false) {
        synchronized(lock) {
            // Without force this does nothing unless this process opened the card. The instrument
            // can open it on its own (it dials the gateway itself), so a session end must not depend
            // on our own flag: otherwise the card survives the disconnect, stuck on 路线计算中.
            if (!navigationOpen && !force) return
            navigationOpen = false
            lastInstruction = null
            lastRemainingMeters = -1
            remainMetres = null
            remainSeconds = null
            lastSong = ""
            reportedInstruction = ""
            noManeuverSinceNs = null
            val context = appContext ?: return
            FordHudGateway.finishRoute()
            for (intent in BaiduClusterBroadcast.closeSequence()) send(context, intent)
            Log.i(TAG, "navigation card closed")
        }
    }

    private fun closeIfStillNoManeuver() {
        synchronized(lock) {
            if (!navigationOpen) return
            val since = noManeuverSinceNs ?: return
            if (System.nanoTime() - since > NO_MANEUVER_CLOSE_NS) {
                Log.i(TAG, "no maneuver for 8s; closing the card")
                closeNavigation()
            }
        }
    }

    private fun holdOrCloseAfterDisconnect() {
        val now = System.nanoTime()
        synchronized(lock) {
            if (!navigationOpen) return
            val first = disconnectedSinceNs == null
            if (first) disconnectedSinceNs = now
            val elapsed = now - (disconnectedSinceNs ?: 0L)
            if (elapsed > DISCONNECT_HOLD_NS) {
                closeNavigation()
            } else if (first) {
                holdHandler.removeCallbacks(closeAfterHold)
                holdHandler.postDelayed(closeAfterHold, 1100L)
            }
        }
    }

    private fun deliverInstruction(context: Context, instruction: Instruction, quiet: Boolean = false) {
        val name = BaiduTurn.name(instruction.code)
        val metres = instruction.metres
        val road = instruction.road
        if (!available(context)) return
        send(context, BaiduClusterBroadcast.maneuver(instruction.code, name, metres, road))
        send(context, BaiduClusterBroadcast.info(name, metres, road))
        if (!quiet) {
            Log.i(TAG, "instruction turn=" + instruction.code + " name=" + name + " metres=" + metres + " road=" + road)
        }
        val key = instruction.code.toString() + "|" + road
        val changed = synchronized(lock) {
            if (key == reportedInstruction) false else {
                reportedInstruction = key
                true
            }
        }
        if (changed) Log.i(TAG, "turn=" + instruction.code + " name=" + name + " metres=" + metres + " road=" + road)
    }

    private fun repeatCurrent(context: Context) {
        val now = System.nanoTime()
        val instruction = synchronized(lock) {
            val current = lastInstruction ?: return
            if (now - lastInstructionAt <= REPEAT_INSTRUCTION_NS) return
            lastInstructionAt = now
            current
        }
        deliverInstruction(context, instruction, quiet = true)
    }

    /** The instrument app drops frames, so the current instruction is repeated on a timer. */
    private fun recordManeuverDiagnostics(context: Context, appleType: Int) {
        runCatching {
            val diag = context.getSharedPreferences(DIAGNOSTICS_PREFS, Context.MODE_PRIVATE)
            val unknown = ManeuverWatch.record(diag.getString("unknown_types", null), appleType)
            diag.edit()
                .putInt("apple_type", appleType)
                .putString("unknown_types", unknown)
                .putLong("maneuver_at", System.currentTimeMillis())
                .apply()
        }
    }

    private fun publishRemaining(context: Context, snapshot: CarPlayGlance.Snapshot, now: Long) {
        val metres = snapshot.remainingMeters?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt() ?: return
        val seconds = snapshot.remainingSeconds?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt() ?: -1
        val changed = synchronized(lock) {
            val repeat = now - lastRemainingAt > REMAIN_REPEAT_NS
            if (metres != lastRemainingMeters || repeat) {
                lastRemainingMeters = metres
                lastRemainingAt = now
                true
            } else {
                false
            }
        }
        if (changed && available(context)) send(context, BaiduClusterBroadcast.remain(metres, seconds))
    }

    private fun publishSong(context: Context, snapshot: CarPlayGlance.Snapshot) {
        val title = clean(snapshot.song ?: "")
        val playing = snapshot.playing
        val key = title + "|" + playing
        val changed = synchronized(lock) {
            if (key == lastSong) false else {
                lastSong = key
                true
            }
        }
        if (changed && available(context)) send(context, BaiduClusterBroadcast.playing(title, playing))
    }

    private fun currentGuidance(): FordHudGateway.Guidance? = synchronized(lock) {
        val instruction = lastInstruction ?: return@synchronized null
        val name = BaiduTurn.name(instruction.code)
        FordHudGateway.Guidance(
            maneuverName = name,
            straight = instruction.code == 1,
            distance = instruction.metres,
            nextRoadName = instruction.road,
            currentRoadName = instruction.road,
            ended = instruction.code == 24,
            remainingMetres = remainMetres,
            remainingSeconds = remainSeconds,
        )
    }

    private fun send(context: Context, intent: Intent) {
        val action = intent.action ?: ""
        if (loggedActions.add(action)) Log.i(TAG, "broadcast sent action=" + action)
        intent.setPackage(CLUSTER_PACKAGE)
        intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        runCatching { context.sendBroadcast(intent) }.onFailure {
            Log.i(TAG, "broadcast failed action=" + action + " error=" + it.javaClass.simpleName)
        }
    }

    private fun clean(text: String): String =
        text.replace('\n', ' ').replace('\r', ' ').trim().take(21)
}
