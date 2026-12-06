package com.utlover65.grandvandroid

import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.send
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs

/** Android port of Grand-V's protocol-1 two-player relay. */
class GrandVRelay(private val accessCode: String, private val maxSessions: Int = 64) {
    private data class Peer(
        val id: String,
        val events: Channel<String> = Channel(32),
        val latestPoses: ConcurrentHashMap<String, String> = ConcurrentHashMap(),
        val wake: Channel<Unit> = Channel(Channel.CONFLATED)
    )
    private data class Room(
        val build: String,
        val map: String,
        val peers: LinkedHashMap<String, Peer> = linkedMapOf()
    )

    private val lock = Any()
    private val rooms = linkedMapOf<String, Room>()
    private val peerCount = AtomicInteger(0)

    suspend fun handle(session: WebSocketSession, @Suppress("UNUSED_PARAMETER") expectedOrigin: String?) {
        if (peerCount.incrementAndGet() > maxSessions.coerceIn(1, 64)) {
            peerCount.decrementAndGet()
            closeWith(session, 1013, "Server full")
            return
        }
        var joinedRoom: String? = null
        var joinedId: String? = null
        var senderJob: Job? = null
        try {
            val helloFrame = withTimeoutOrNull(5000) { session.incoming.receive() }
            val hello = (helloFrame as? Frame.Text)?.readText()?.let { runCatching { JSONObject(it) }.getOrNull() }
            if (hello == null) { closeWith(session, 1008, "Invalid or incomplete request"); return }

            val type = hello.optString("type")
            val checked = type == "check"
            if (type !in setOf("check", "join") || hello.optInt("protocol", -1) != 1) {
                closeWith(session, 1008, "Protocol mismatch"); return
            }
            if (!constantTimeEquals(hello.optString("key"), accessCode)) {
                closeWith(session, 1008, "Join key rejected"); return
            }
            val roomName = hello.optString("room")
            val build = hello.optString("build")
            val map = hello.optString("map")
            if (!identifier(roomName, 32, false)) { closeWith(session, 1008, "Invalid room"); return }
            if (!identifier(build, 96, true) || map !in setOf("gta5", "env_test")) {
                closeWith(session, 1008, "Invalid build/map"); return
            }

            val id = randomId()
            val peer = Peer(id)
            var players = 0
            var rejection: String? = null
            synchronized(lock) {
                val current = rooms[roomName]
                when {
                    current != null && (current.build != build || current.map != map) -> rejection = "Room build/map mismatch"
                    current != null && current.peers.size >= 2 -> rejection = "Room full"
                    else -> {
                        players = current?.peers?.size ?: 0
                        if (!checked) {
                            val target = current ?: Room(build, map).also { rooms[roomName] = it }
                            val ids = target.peers.keys.toList()
                            target.peers.values.forEach { enqueue(it, JSONObject().put("type", "joined").put("id", id)) }
                            target.peers[id] = peer
                            enqueue(peer, JSONObject().put("type", "welcome").put("protocol", 1).put("id", id)
                                .put("peers", JSONArray(ids)).put("hz", 20))
                            joinedRoom = roomName
                            joinedId = id
                        }
                    }
                }
            }
            if (rejection != null) { closeWith(session, 1008, rejection!!); return }
            if (checked) {
                session.send(Frame.Text(JSONObject().put("type", "checked").put("players", players).put("capacity", 2).toString()))
                closeWith(session, 1000, "Check complete")
                return
            }

            GrandVDiagnostics.record("Relay", "Player $id joined room $roomName")
            val senderScope = CoroutineScope(session.coroutineContext + Dispatchers.IO)
            senderJob = senderScope.launch { sendPeerQueue(session, peer, id) }

            var lastSeq = -1L
            var tokens = 30.0
            var lastNanos = System.nanoTime()
            for (frame in session.incoming) {
                if (frame is Frame.Close) break
                if (frame !is Frame.Text) continue
                val now = System.nanoTime()
                tokens = (tokens + (now - lastNanos) / 1_000_000_000.0 * 25.0).coerceAtMost(30.0)
                lastNanos = now
                if (tokens < 1.0) { closeWith(session, 1008, "Message rate exceeded"); break }
                tokens -= 1.0

                val pose = runCatching { validatePose(JSONObject(frame.readText())) }.getOrNull()
                if (pose == null) { closeWith(session, 1008, "Invalid pose message"); break }
                val seq = pose.getLong("seq")
                if (seq <= lastSeq) continue
                lastSeq = seq
                pose.put("id", id)
                val payload = pose.toString()

                // Upstream keeps the newest pose per peer rather than queueing every frame.
                synchronized(lock) {
                    rooms[roomName]?.peers?.values?.filter { it.id != id }?.forEach { target ->
                        target.latestPoses[id] = payload
                        target.wake.trySend(Unit)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            GrandVDiagnostics.record("Relay", "Session ended: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            senderJob?.cancelAndJoin()
            if (joinedRoom != null && joinedId != null) {
                synchronized(lock) {
                    rooms[joinedRoom]?.let { room ->
                        room.peers.remove(joinedId)?.let { peer ->
                            peer.events.close()
                            peer.wake.close()
                        }
                        room.peers.values.forEach { other ->
                            other.latestPoses.remove(joinedId)
                            enqueue(other, JSONObject().put("type", "left").put("id", joinedId))
                        }
                        if (room.peers.isEmpty()) rooms.remove(joinedRoom)
                    }
                }
                GrandVDiagnostics.record("Relay", "Player $joinedId left room $joinedRoom")
            }
            peerCount.decrementAndGet()
            runCatching { session.close(CloseReason(CloseReason.Codes.NORMAL, "Connection closed")) }
        }
    }

    private suspend fun sendPeerQueue(session: WebSocketSession, peer: Peer, peerId: String) {
        try {
            while (true) {
                peer.wake.receive()
                while (true) {
                    val result = peer.events.tryReceive()
                    if (result.isSuccess) {
                        session.send(Frame.Text(result.getOrThrow()))
                    } else {
                        if (result.isClosed) {
                            result.exceptionOrNull()?.let { throw IllegalStateException("Relay event channel closed", it) }
                            return
                        }
                        break
                    }
                }
                val snapshots = peer.latestPoses.entries.toList()
                for ((id, payload) in snapshots) {
                    if (peer.latestPoses.remove(id, payload)) session.send(Frame.Text(payload))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            GrandVDiagnostics.record("Relay", "Closing slow peer $peerId: ${e.message ?: "outgoing queue ended"}")
            runCatching { session.close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "Relay receiver is too slow")) }
        }
    }

    private fun validatePose(value: JSONObject): JSONObject? {
        if (value.optString("type") != "pose") return null
        val seqValue = value.opt("seq") as? Number ?: return null
        val modelValue = value.opt("model") as? Number ?: return null
        val seq = seqValue.toLong(); val model = modelValue.toLong()
        if (seq !in 0..2147483647L || model !in 0..4294967295L ||
            seqValue.toDouble() != seq.toDouble() || modelValue.toDouble() != model.toDouble()) return null
        val position = value.optJSONArray("position") ?: return null
        val rotation = value.optJSONArray("rotation") ?: return null
        if (position.length() != 3 || rotation.length() != 3) return null
        val pos = DoubleArray(3)
        val rot = DoubleArray(3)
        for (i in 0..2) {
            val p = position.opt(i) as? Number ?: return null
            val r = rotation.opt(i) as? Number ?: return null
            pos[i] = p.toDouble(); rot[i] = r.toDouble()
            if (!pos[i].isFinite() || abs(pos[i]) > 20000.0 || !rot[i].isFinite() || abs(rot[i]) > 360.0) return null
        }
        return JSONObject().put("type", "pose").put("seq", seq).put("model", model)
            .put("position", JSONArray(pos.toList())).put("rotation", JSONArray(rot.toList()))
    }

    private fun identifier(value: String, max: Int, dots: Boolean): Boolean =
        value.isNotEmpty() && value.length <= max && value.all {
            it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' || (dots && it == '.')
        }

    private fun enqueue(peer: Peer, value: JSONObject) {
        if (!peer.events.trySend(value.toString()).isSuccess) {
            peer.events.close(CancellationException("Receiver too slow"))
        }
        peer.wake.trySend(Unit)
    }

    private fun randomId(): String = ByteArray(8).also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it) }

    private fun constantTimeEquals(a: String, b: String): Boolean = MessageDigest.isEqual(
        a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8)
    )

    private suspend fun closeWith(session: WebSocketSession, code: Int, reason: String) {
        runCatching { session.close(CloseReason(code.toShort(), reason.take(120))) }
    }
}
