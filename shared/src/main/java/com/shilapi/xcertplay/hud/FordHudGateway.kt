package com.shilapi.xcertplay.hud

import android.util.Log
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * Navigation gateway for the SYNC+ instrument process, which dials a fixed set of localhost ports
 * instead of receiving broadcasts:
 *
 * - bind 9293 first, then 9394, 9410 and 54321..54326; whatever binds is kept, and a guard thread
 *   retries every few seconds because Baidu Maps often holds 9293 first
 * - the instrument authenticates with type 11 and expects type 12 carrying AUTHORIZE_SUCCESS_MSG
 *   and serverVersion 3.0.2.124, then the 108/107/112/113 handshake before any guidance data
 * - guidance goes out as 100 (maneuver), 103 (remaining) and 104 (road), 109 ends the route
 *
 * Nothing here touches the UI thread: sockets live on their own threads and the guidance provider is
 * called outside the lock, so it may take its own locks.
 */
internal object FordHudGateway {
    private const val TAG = "xcertplay-ford-hud"
    private const val AUTH_REPLY = "AUTHORIZE_SUCCESS_MSG"
    private const val AUTH_SERVER_VERSION = "3.0.2.124"
    private const val MAX_FRAME_LENGTH = 262144
    private const val MAX_BUFFER = 1048576
    private const val MAX_LOG_PER_CLIENT = 6
    private const val PORT_GUARD_MILLIS = 5000L
    private const val PUSH_INTERVAL_MILLIS = 1000L

    private const val MSG_AUTH_REPLY = 12
    private const val MSG_ACK = 14
    private const val MSG_MANEUVER = 100
    private const val MSG_REMAIN = 103
    private const val MSG_ROAD = 104
    private const val MSG_ROUTE_FINISHED = 109
    private const val RX_HEARTBEAT = 10
    private const val RX_AUTH = 11

    /**
     * All four are sent: 108 comes from an older build and newer ones ignore it, but a build that
     * wants it shows no cluster picture at all without it, and an extra empty message costs nothing.
     */
    private val HANDSHAKE_TYPES = intArrayOf(108, 107, 112, 113)

    data class Guidance(
        val maneuverName: String,
        val straight: Boolean,
        val distance: Int,
        val nextRoadName: String,
        val currentRoadName: String,
        val ended: Boolean,
        val remainingMetres: Int?,
        val remainingSeconds: Int?,
    )

    private class Client(val socket: Socket, val output: OutputStream) {
        @Volatile var authenticated = false
        /** 109 already sent for the current "no route" stretch; reset as soon as guidance returns. */
        @Volatile var routeFinishedAnnounced = false
        @Volatile var appLabel = ""
        var loggedInbound = 0
        var loggedOutbound = 0
    }

    private val lock = Any()
    private val clients = CopyOnWriteArrayList<Client>()
    private val servers = CopyOnWriteArrayList<ServerSocket>()
    // Supplied by the caller: the instrument process does not dial the same port on every model.
    @Volatile private var ports: List<Int> = BaiduHudWire.NAVIGATION_PORTS
    /** The port the instrument dials first; kept apart because it is also the one Baidu Maps holds. */
    @Volatile private var primaryPort: Int = BaiduHudWire.NAVIGATION_PORTS.firstOrNull() ?: 9293
    /** Ports some other app was listening on at the last bind attempt, with the owning uid. */
    @Volatile private var heldByOthers: Map<Int, Int> = emptyMap()
    /** The local port a client last authenticated on, i.e. the port this unit actually dials. */
    @Volatile private var lastAcceptedPort = 0
    /** Called once per authenticating client with the local port it used; the caller persists it. */
    @Volatile var onPortLearned: ((Int) -> Unit)? = null
    @Volatile private var running = false
    @Volatile private var handshaked = false
    @Volatile private var lastManeuver = ""
    @Volatile private var lastRemain = ""
    @Volatile private var lastClientApp = ""
    @Volatile private var heartbeatCount = 0
    @Volatile private var boundPorts = ""
    private var provider: (() -> Guidance?)? = null
    private var connections = 0
    /** Ports already reported as held, so the guard thread does not repeat them every 5 s. */
    private val loggedHeld = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    fun heldPorts(): Map<Int, Int> = heldByOthers
    private var messageId = 0
    private var pushGeneration = 0
    private var guardGeneration = 0

    fun start(ports: List<Int> = BaiduHudWire.NAVIGATION_PORTS, guidanceProvider: () -> Guidance?) {
        // Binding under the lock keeps two concurrent starts from each taking half the ports.
        val bound = synchronized(lock) {
            provider = guidanceProvider
            this.ports = ports.ifEmpty { BaiduHudWire.NAVIGATION_PORTS }
            this.primaryPort = this.ports.firstOrNull() ?: 9293
            if (running) return
            val sockets = bindPorts(ports)
            if (sockets.isNotEmpty()) {
                servers.clear()
                servers.addAll(sockets)
                boundPorts = sockets.joinToString(",") { it.localPort.toString() }
                running = true
            }
            sockets
        }
        if (bound.isEmpty()) {
            Log.i(TAG, "no free navigation port; gateway stays off")
            return
        }
        Log.i(TAG, "listening on 127.0.0.1:" + boundPorts)
        attach(bound)
        startPushing()
        startPortGuard()
    }

    fun stop() {
        val closing = synchronized(lock) {
            running = false
            provider = null
            lastAcceptedPort = 0
            guardGeneration += 1
            val snapshot = ArrayList(servers)
            servers.clear()
            snapshot
        }
        for (server in closing) runCatching { server.close() }
        for (client in clients) runCatching { client.socket.close() }
        clients.clear()
        Log.i(TAG, "gateway stopped; ports released")
    }

    fun finishRoute() {
        val authenticated = snapshotClients().filter { it.authenticated }
        for (client in authenticated) {
            send(client, MSG_ROUTE_FINISHED, envelope(MSG_ROUTE_FINISHED, JSONObject()))
        }
        lastManeuver = ""
        lastRemain = ""
        for (client in authenticated) {
            runCatching { client.socket.shutdownOutput() }
            runCatching { client.socket.close() }
        }
        clients.clear()
        Log.i(TAG, "route finished; " + authenticated.size + " client(s) disconnected")
    }

    fun describe(): String = synchronized(lock) {
        "hudGateway running=" + running + " primary=" + primaryPort + " ports=" + boundPorts +
            " clients=" + connections + " handshaked=" + handshaked +
            " heartbeat=" + heartbeatCount +
            // Which local port the instrument dialled: the number to add when a model's port is unknown.
            " dialledPort=" + (if (lastAcceptedPort == 0) "none" else lastAcceptedPort.toString()) +
            " lastApp=" + (lastClientApp.ifEmpty { "none" })
    }

    private fun bindPorts(list: List<Int>): List<ServerSocket> {
        val localhost = runCatching { InetAddress.getByName("127.0.0.1") }.getOrNull() ?: return emptyList()
        // Ask the kernel before binding: a port another app already listens on cannot be ours, and
        // failing to bind it tells us nothing about who holds it. Empty tables mean "no information",
        // which is the case on newer Android, so binding still decides for itself.
        val held = LocalPortTable.heldByOthers(LocalPortTable.listening())
        if (held.isNotEmpty()) {
            heldByOthers = held
            for (port in list) {
                val uid = held[port] ?: continue
                if (loggedHeld.add(port)) Log.i(TAG, "port " + port + " held by uid " + uid + "; leaving it alone")
            }
        }
        val bound = ArrayList<ServerSocket>()
        for (port in list) {
            if (port in held) continue
            // A failed bind leaves a half-made socket behind; close it or every retry leaks an fd.
            val raw = ServerSocket()
            val candidate = runCatching {
                raw.reuseAddress = true
                raw.bind(InetSocketAddress(localhost, port))
                raw
            }.getOrNull()
            if (candidate == null) {
                runCatching { raw.close() }
                continue
            }
            bound.add(candidate)
        }
        return bound
    }

    private fun attach(list: List<ServerSocket>) {
        for (serverSocket in list) {
            thread(name = "ford-hud-gateway-" + serverSocket.localPort, isDaemon = true) {
                acceptLoop(serverSocket)
            }
        }
    }

    private fun acceptLoop(serverSocket: ServerSocket) {
        while (running) {
            val socket = try {
                serverSocket.accept()
            } catch (e: Exception) {
                servers.remove(serverSocket)
                return
            }
            thread(name = "ford-hud-client", isDaemon = true) { serve(socket) }
        }
    }

    private fun startPortGuard() {
        val generation = synchronized(lock) {
            guardGeneration += 1
            guardGeneration
        }
        thread(name = "ford-hud-port-guard", isDaemon = true) {
            while (true) {
                try {
                    Thread.sleep(PORT_GUARD_MILLIS)
                } catch (_: InterruptedException) {
                    return@thread
                }
                val alive = synchronized(lock) {
                    if (!running || generation != guardGeneration) return@thread
                    provider != null
                }
                if (!alive) return@thread
                // A closed ServerSocket still reports its old localPort, so drop those first or a
                // port taken over by another app looks held and never gets retried.
                val closed = servers.filter { it.isClosed }
                if (closed.isNotEmpty()) servers.removeAll(closed)
                val held = servers.mapNotNull { runCatching { it.localPort }.getOrNull() }.toSet()
                val missing = ports.filter { it !in held }
                if (missing.isEmpty()) continue
                val added = bindPorts(missing)
                if (added.isEmpty()) continue
                synchronized(lock) {
                    if (!running || generation != guardGeneration) {
                        for (server in added) runCatching { server.close() }
                        return@thread
                    }
                    servers.addAll(added)
                    boundPorts = servers.mapNotNull { runCatching { it.localPort }.getOrNull() }
                        .joinToString(",")
                }
                for (server in added) {
                    Log.i(TAG, "port guard took over 127.0.0.1:" + server.localPort)
                }
                attach(added)
            }
        }
    }

    private fun serve(socket: Socket) {
        val number = synchronized(lock) {
            connections += 1
            connections
        }
        if (number <= 20) {
            Log.i(TAG, "client #" + number + " connected local=" + socket.localPort)
        }
        try {
            socket.soTimeout = 120000
            socket.tcpNoDelay = true
            val client = Client(socket, socket.getOutputStream())
            clients.add(client)
            try {
                if (!running) {
                    clients.remove(client)
                    runCatching { socket.close() }
                    return
                }
                try {
                    readFrames(socket.getInputStream(), client, number)
                    clients.remove(client)
                    runCatching { socket.close() }
                    if (number <= 20) Log.i(TAG, "client #" + number + " closed")
                } catch (e: Exception) {
                    Log.i(TAG, "client #" + number + " ended: " + e.javaClass.simpleName)
                    clients.remove(client)
                    runCatching { socket.close() }
                }
            } catch (t: Throwable) {
                clients.remove(client)
                runCatching { socket.close() }
                if (number <= 20) Log.i(TAG, "client #" + number + " closed")
                throw t
            }
        } catch (e: Exception) {
            Log.i(TAG, "client #" + number + " unusable: " + e.javaClass.simpleName)
            runCatching { socket.close() }
        }
    }

    private fun readFrames(input: InputStream, client: Client, number: Int) {
        val scratch = ByteArray(8192)
        var buffer = ByteArray(0)
        while (running) {
            val read = input.read(scratch)
            if (read <= 0) return
            buffer += scratch.copyOf(read)
            if (buffer.size > MAX_BUFFER) {
                Log.i(TAG, "client #" + number + " sent an oversized frame")
                return
            }
            while (buffer.size >= 4) {
                val length = BaiduHudWire.lengthOf(buffer)
                if (length <= 0 || length > MAX_FRAME_LENGTH) {
                    Log.i(TAG, "client #" + number + " frame length=" + length + " refused")
                    return
                }
                val total = length + 6
                if (buffer.size < total) break
                val json = String(buffer, 4, length, StandardCharsets.UTF_8)
                buffer = buffer.copyOfRange(total, buffer.size)
                handle(json, client, number)
            }
        }
    }

    private fun handle(text: String, client: Client, number: Int) {
        val data = runCatching { JSONObject(text).optJSONObject("data") }.getOrNull()
        val type = data?.optInt("messageType", -1) ?: -1
        if (type == RX_HEARTBEAT) {
            // Counted, not logged: a chatty heartbeat would push the real frames out of the log.
            heartbeatCount += 1
        } else if (client.loggedInbound < MAX_LOG_PER_CLIENT) {
            client.loggedInbound += 1
            Log.i(TAG, "client #" + number + " rx type=" + type + " " + text.take(160).replace('\n', ' '))
        }
        if (data == null) return
        if (type == RX_AUTH && !client.authenticated) {
            recordClientApp(client, data.optJSONObject("messageData"))
            authenticate(client, number)
            return
        }
        if (type == RX_HEARTBEAT) {
            send(client, MSG_ACK, envelope(MSG_ACK, JSONObject()))
        }
    }

    /** The auth frame names the instrument build; it is the only way to tell which one is talking. */
    private fun recordClientApp(client: Client, messageData: JSONObject?) {
        if (messageData == null) return
        val pkg = messageData.optString("packageName").ifEmpty { "unknown" }
        val sdk = messageData.optString("hudSdkVersion").ifEmpty { "unknown" }
        client.appLabel = pkg + "/" + sdk
        lastClientApp = client.appLabel
        Log.i(TAG, "client app=" + pkg + " hudSdkVersion=" + sdk)
    }

    private fun authenticate(client: Client, number: Int) {
        val dialled = runCatching { client.socket.localPort }.getOrDefault(0)
        lastAcceptedPort = dialled
        if (dialled != 0) runCatching { onPortLearned?.invoke(dialled) }
        val reply = JSONObject()
            .put("serverType", 1)
            .put("serverVersion", AUTH_SERVER_VERSION)
            .put("repMsg", AUTH_REPLY)
        send(client, MSG_AUTH_REPLY, envelope(MSG_AUTH_REPLY, reply))
        client.authenticated = true
        synchronized(lock) { handshaked = true }
        Log.i(TAG, "client #" + number + " authenticated (v" + AUTH_SERVER_VERSION + ")")
        for (handshake in HANDSHAKE_TYPES) {
            send(client, handshake, envelope(handshake, JSONObject()))
        }
        pushCurrent(client, force = true)
        pushRemain(client)
        // An instrument that authenticates while nothing is being guided would otherwise keep the
        // picture it had before (on SYNC+ that is the "calculating route" card) because every push
        // below returns early on empty guidance. Tell it the route is not running so it falls back
        // to its own default screen.
        pushRouteFinishedIfIdle(client)
    }

    private fun pushCurrent(client: Client, force: Boolean) {
        val guidance = synchronized(lock) { provider }?.invoke() ?: return
        val body = bodyOf(guidance)
        if (force || body != lastManeuver) {
            lastManeuver = body
            send(client, MSG_MANEUVER, envelope(MSG_MANEUVER, JSONObject(body)))
            send(client, MSG_ROAD, envelope(MSG_ROAD, road(guidance)))
        }
    }

    private fun pushRemain(client: Client) {
        val guidance = synchronized(lock) { provider }?.invoke() ?: return
        val body = remainBody(guidance) ?: return
        lastRemain = body
        send(client, MSG_REMAIN, envelope(MSG_REMAIN, JSONObject(body)))
    }

    /**
     * "Nothing is being guided right now", said once per client and per idle stretch.
     *
     * The instrument keeps whatever it last drew until something replaces it, so silence after a
     * CarPlay disconnect leaves the route card up (the field report: stuck on 路线计算中 while the
     * phone is not even connected). 109 is what makes it drop the card and show its own default
     * screen - the compass on SYNC+.
     */
    private fun pushRouteFinishedIfIdle(client: Client) {
        val hasGuidance = synchronized(lock) { provider }?.invoke() != null
        if (RouteFinishNotice.shouldReset(hasGuidance)) {
            client.routeFinishedAnnounced = false
            return
        }
        if (!RouteFinishNotice.shouldSend(hasGuidance, client.routeFinishedAnnounced)) return
        client.routeFinishedAnnounced = true
        lastManeuver = ""
        lastRemain = ""
        send(client, MSG_ROUTE_FINISHED, envelope(MSG_ROUTE_FINISHED, JSONObject()))
        Log.i(TAG, "no route to push; told the instrument the route is not running")
    }

    private fun startPushing() {
        val generation = synchronized(lock) {
            pushGeneration += 1
            pushGeneration
        }
        thread(name = "ford-hud-push", isDaemon = true) {
            var tick = 0
            while (true) {
                // Read the provider under the lock, call it outside: it takes its own locks.
                val providerNow = synchronized(lock) {
                    if (!running || generation != pushGeneration) return@thread
                    provider
                }
                val guidance = providerNow?.invoke()
                if (guidance == null) {
                    // Keep the thread alive: the phone can start guiding again without the
                    // instrument having to reconnect, and an idle stretch is what 109 is for.
                    for (client in snapshotClients().filter { it.authenticated }) {
                        pushRouteFinishedIfIdle(client)
                    }
                    tick += 1
                    try {
                        Thread.sleep(PUSH_INTERVAL_MILLIS)
                    } catch (_: InterruptedException) {
                        return@thread
                    }
                    continue
                }
                for (client in snapshotClients().filter { it.authenticated }) {
                    client.routeFinishedAnnounced = false
                }
                val body = bodyOf(guidance)
                val authenticated = snapshotClients().filter { it.authenticated }
                if (authenticated.isNotEmpty() && body != lastManeuver) {
                    lastManeuver = body
                    for (client in authenticated) {
                        send(client, MSG_MANEUVER, envelope(MSG_MANEUVER, JSONObject(body)))
                        send(client, MSG_ROAD, envelope(MSG_ROAD, road(guidance)))
                    }
                }
                val remain = remainBody(guidance)
                if (remain != null && remain != lastRemain && authenticated.isNotEmpty()) {
                    lastRemain = remain
                    for (client in authenticated) {
                        send(client, MSG_REMAIN, envelope(MSG_REMAIN, JSONObject(remain)))
                    }
                }
                // About one type-14 heartbeat every two seconds; without it the instrument drops us.
                tick += 1
                if (tick % 2 == 0 && authenticated.isNotEmpty()) {
                    for (client in authenticated) {
                        send(client, MSG_ACK, envelope(MSG_ACK, JSONObject()))
                    }
                }
                try {
                    Thread.sleep(PUSH_INTERVAL_MILLIS)
                } catch (_: InterruptedException) {
                    return@thread
                }
            }
        }
    }

    private fun bodyOf(guidance: Guidance): String =
        if (!guidance.ended) maneuver(guidance) else BaiduHudWire.arrived().toString()

    private fun maneuver(guidance: Guidance): String =
        BaiduHudWire.maneuver(
            guidance.maneuverName,
            guidance.straight,
            guidance.distance,
            guidance.nextRoadName,
            guidance.currentRoadName,
            BaiduHudWire.tips(guidance.distance, guidance.currentRoadName),
        ).toString()

    private fun road(guidance: Guidance): JSONObject =
        BaiduHudWire.road(if (guidance.ended) "" else guidance.currentRoadName)

    private fun remainBody(guidance: Guidance): String? {
        val metres = guidance.remainingMetres ?: return null
        return BaiduHudWire.remain(metres, guidance.remainingSeconds ?: 0).toString()
    }

    private fun envelope(messageType: Int, messageData: JSONObject): String {
        val id = synchronized(lock) {
            messageId += 1
            messageId
        }
        return BaiduHudWire.envelope(messageType, messageData, id)
    }

    private fun send(client: Client, type: Int, text: String) {
        if (client.loggedOutbound < MAX_LOG_PER_CLIENT) {
            client.loggedOutbound += 1
            Log.i(TAG, "client sent type=" + type + " bytes=" + text.length)
        }
        val frame = BaiduHudWire.frame(text)
        try {
            synchronized(client.output) {
                client.output.write(frame)
                client.output.flush()
            }
        } catch (t: Throwable) {
            clients.remove(client)
            runCatching { client.socket.close() }
        }
    }

    private fun snapshotClients(): List<Client> = ArrayList(clients)
}
