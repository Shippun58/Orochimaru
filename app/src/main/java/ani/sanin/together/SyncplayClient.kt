package ani.sanin.together

import ani.sanin.util.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

data class SyncplayParticipant(
    val username: String,
    val room: String? = null,
    val filename: String? = null,
    val durationSec: Double? = null,
    val isReady: Boolean? = null,
    val role: TogetherRole? = null,
    val tagId: String? = null,
)

sealed class SyncplayEvent {
    data class Connected(val server: String, val room: String, val username: String) : SyncplayEvent()
    data class Disconnected(val reason: String? = null) : SyncplayEvent()
    data class Error(val message: String) : SyncplayEvent()
    data class StateUpdate(
        val positionSec: Double?,
        val paused: Boolean?,
        val doSeek: Boolean,
        val setBy: String?,
        val serverRttMs: Int,
        val clientLatencySec: Double?,
        val hasClientIgnoring: Boolean,
        val hasServerIgnoring: Boolean,
    ) : SyncplayEvent()
    data class ChatReceived(val username: String, val message: String) : SyncplayEvent()
    data class SidebandReceived(val sender: String, val streamId: String, val payload: String) : SyncplayEvent()
    data class UsersChanged(val participants: List<SyncplayParticipant>) : SyncplayEvent()
}

class SyncplayClient {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private var scope: CoroutineScope? = null
    private var socket: Socket? = null
    private var writer: BufferedWriter? = null
    private var readerJob: Job? = null
    private var keepAliveJob: Job? = null

    private val _events = MutableSharedFlow<SyncplayEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<SyncplayEvent> = _events

    private var serverHost = "syncplay.pl"
    private var serverPort = 8999
    private var currentRoom = ""
    private var currentUsername = ""
    private val participants = linkedMapOf<String, SyncplayParticipant>()
    private val chunkBuffer = linkedMapOf<String, ChunkAccumulator>()

    private data class ChunkAccumulator(
        val sender: String,
        val streamId: String,
        val count: Int,
        val createdAt: Long = System.currentTimeMillis(),
        val parts: MutableMap<Int, String> = mutableMapOf(),
    )

    @Volatile
    var isConnected: Boolean = false
        private set

    fun connect(server: String, room: String, username: String) {
        disconnect()
        val (host, port) = TogetherLink.parseHostPort(server)
        serverHost = host
        serverPort = port
        currentRoom = room.trim().take(35)
        currentUsername = username.trim().take(16).ifBlank { "Sanin-${UUID.randomUUID().toString().take(4)}" }
        val newScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = newScope
        newScope.launch {
            try {
                val rawSocket = Socket()
                rawSocket.connect(InetSocketAddress(host, port), 12_000)
                rawSocket.soTimeout = 0
                attachSocket(rawSocket)
                sendHello()
                requestRoomList()
            } catch (e: Exception) {
                Logger.log("Syncplay: connect failed: ${e.message}")
                _events.tryEmit(SyncplayEvent.Error(e.message ?: "Unable to connect to $host:$port"))
                cleanupConnection(e.message)
            }
        }
    }

    private fun attachSocket(socket: Socket) {
        this.socket = socket
        writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
        readerJob?.cancel()
        readerJob = scope?.launch {
            try {
                while (isActive) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    handleIncomingLine(line)
                }
                cleanupConnection("Connection closed by server")
            } catch (e: Exception) {
                if (isActive) cleanupConnection(e.message ?: "Connection lost")
            }
        }
        keepAliveJob?.cancel()
        keepAliveJob = scope?.launch {
            while (isActive) {
                delay(25_000)
                if (isConnected) requestRoomList()
            }
        }
    }

    private fun sendLine(obj: JsonObject) {
        val line = obj.toString() + "\r\n"
        scope?.launch {
            runCatching {
                synchronized(this@SyncplayClient) {
                    writer?.write(line)
                    writer?.flush()
                }
            }.onFailure { Logger.log("Syncplay: send failed: ${it.message}") }
        }
    }

    private fun sendHello() {
        sendLine(buildJsonObject {
            put("Hello", buildJsonObject {
                put("username", JsonPrimitive(currentUsername))
                put("room", buildJsonObject { put("name", JsonPrimitive(currentRoom)) })
                put("version", JsonPrimitive("1.2.255"))
                put("realversion", JsonPrimitive("1.7.3"))
                put("features", buildJsonObject {
                    put("sharedPlaylists", JsonPrimitive(false))
                    put("chat", JsonPrimitive(true))
                    put("featureList", JsonPrimitive(true))
                    put("readiness", JsonPrimitive(true))
                    put("managedRooms", JsonPrimitive(false))
                })
            })
        })
    }

    fun requestRoomList() {
        sendLine(buildJsonObject { put("List", JsonPrimitive(true)) })
    }

    fun sendSetFile(name: String, durationSec: Double? = null, sizeBytes: Long = 1024L) {
        sendLine(buildJsonObject {
            put("Set", buildJsonObject {
                put("file", buildJsonObject {
                    put("name", JsonPrimitive(name.take(250)))
                    durationSec?.let { put("duration", JsonPrimitive(it)) }
                    put("size", JsonPrimitive(sizeBytes))
                })
            })
        })
    }

    fun sendReady(isReady: Boolean, manuallyInitiated: Boolean = true) {
        sendLine(buildJsonObject {
            put("Set", buildJsonObject {
                put("ready", buildJsonObject {
                    put("isReady", JsonPrimitive(isReady))
                    put("manuallyInitiated", JsonPrimitive(manuallyInitiated))
                })
            })
        })
    }

    fun sendState(
        positionSec: Double,
        paused: Boolean,
        doSeek: Boolean = false,
        clientRttSec: Double = 0.05,
        latencyCalculation: Double? = null,
        clientIgnoringOnTheFly: Int? = null,
        serverIgnoringOnTheFly: Int? = null,
    ) {
        sendLine(buildJsonObject {
            put("State", buildJsonObject {
                put("playstate", buildJsonObject {
                    put("position", JsonPrimitive(positionSec))
                    put("paused", JsonPrimitive(paused))
                    if (doSeek) put("doSeek", JsonPrimitive(true))
                })
                put("ping", buildJsonObject {
                    put("clientRtt", JsonPrimitive(clientRttSec))
                    latencyCalculation?.let { put("latencyCalculation", JsonPrimitive(it)) }
                    put("clientLatencyCalculation", JsonPrimitive(System.currentTimeMillis() / 1000.0))
                })
                if (clientIgnoringOnTheFly != null || serverIgnoringOnTheFly != null) {
                    put("ignoringOnTheFly", buildJsonObject {
                        clientIgnoringOnTheFly?.let { put("client", JsonPrimitive(it)) }
                        serverIgnoringOnTheFly?.let { put("server", JsonPrimitive(it)) }
                    })
                }
            })
        })
    }

    fun sendChat(message: String) {
        val clean = message.trim().take(150)
        if (clean.isBlank()) return
        sendLine(buildJsonObject { put("Chat", JsonPrimitive(clean)) })
    }

    fun sendSideband(streamId: String, payload: String) {
        TogetherStream.encodeSidebandChunks(streamId, payload).forEach { chunk ->
            sendChat(chunk)
        }
    }

    private fun handleIncomingLine(line: String) {
        val root = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return
        root["Hello"]?.jsonObject?.let { hello ->
            isConnected = true
            currentUsername = hello["username"]?.jsonPrimitive?.contentOrNull ?: currentUsername
            currentRoom = hello["room"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull ?: currentRoom
            _events.tryEmit(SyncplayEvent.Connected("$serverHost:$serverPort", currentRoom, currentUsername))
        }
        root["Error"]?.jsonObject?.let { error ->
            _events.tryEmit(
                SyncplayEvent.Error(error["message"]?.jsonPrimitive?.contentOrNull ?: "Syncplay server error"),
            )
        }
        root["State"]?.jsonObject?.let { handleStatePacket(it) }
        root["Set"]?.jsonObject?.let { handleSetPacket(it) }
        root["List"]?.jsonObject?.let { handleListPacket(it) }
        root["Chat"]?.jsonObject?.let { handleChatPacket(it) }
    }

    private fun handleStatePacket(state: JsonObject) {
        val playstate = state["playstate"] as? JsonObject
        val position = playstate?.get("position")?.jsonPrimitive?.doubleOrNull
        val paused = playstate?.get("paused")?.jsonPrimitive?.booleanOrNull
        val doSeek = playstate?.get("doSeek")?.jsonPrimitive?.booleanOrNull ?: false
        val setBy = playstate?.get("setBy")?.jsonPrimitive?.contentOrNull
        val ping = state["ping"] as? JsonObject
        val clientLatency = ping?.get("latencyCalculation")?.jsonPrimitive?.doubleOrNull
        val serverRttSec = ping?.get("serverRtt")?.jsonPrimitive?.doubleOrNull ?: 0.0
        val ignoring = state["ignoringOnTheFly"] as? JsonObject
        val serverIgn = ignoring?.get("server")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val clientIgn = ignoring?.get("client")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        if (clientLatency != null) {
            sendState(
                positionSec = position ?: 0.0,
                paused = paused ?: true,
                doSeek = false,
                clientRttSec = serverRttSec,
                latencyCalculation = clientLatency,
                clientIgnoringOnTheFly = clientIgn,
                serverIgnoringOnTheFly = serverIgn,
            )
        }
        _events.tryEmit(
            SyncplayEvent.StateUpdate(
                positionSec = position,
                paused = paused,
                doSeek = doSeek,
                setBy = setBy,
                serverRttMs = (serverRttSec * 1000.0).toInt().coerceAtLeast(0),
                clientLatencySec = clientLatency,
                hasClientIgnoring = clientIgn != null && clientIgn > 0,
                hasServerIgnoring = serverIgn != null && serverIgn > 0,
            ),
        )
    }

    private fun handleSetPacket(set: JsonObject) {
        (set["user"] as? JsonObject)?.forEach { (name, value) ->
            val obj = value as? JsonObject ?: return@forEach
            if (obj["event"]?.jsonObject?.get("left")?.jsonPrimitive?.booleanOrNull == true) {
                participants.remove(name)
            } else {
                val file = obj["file"] as? JsonObject
                val rawName = file?.get("name")?.jsonPrimitive?.contentOrNull
                val tag = parseRoleTag(rawName)
                val existing = participants[name]
                participants[name] = SyncplayParticipant(
                    username = name,
                    room = obj["room"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull ?: existing?.room,
                    filename = rawName ?: existing?.filename,
                    durationSec = file?.get("duration")?.jsonPrimitive?.doubleOrNull ?: existing?.durationSec,
                    isReady = existing?.isReady,
                    role = tag?.first ?: existing?.role,
                    tagId = tag?.second ?: existing?.tagId,
                )
            }
        }
        if (set.containsKey("user")) _events.tryEmit(SyncplayEvent.UsersChanged(participants.values.toList()))
        val ready = set["ready"] as? JsonObject ?: return
        val name = ready["username"]?.jsonPrimitive?.contentOrNull ?: return
        val existing = participants[name] ?: SyncplayParticipant(name)
        participants[name] = existing.copy(isReady = ready["isReady"]?.jsonPrimitive?.booleanOrNull)
        _events.tryEmit(SyncplayEvent.UsersChanged(participants.values.toList()))
    }

    private fun handleListPacket(list: JsonObject) {
        val members = list[currentRoom] as? JsonObject ?: return
        val updated = linkedMapOf<String, SyncplayParticipant>()
        members.forEach { (name, value) ->
            val obj = value as? JsonObject ?: return@forEach
            val file = obj["file"] as? JsonObject
            val rawName = file?.get("name")?.jsonPrimitive?.contentOrNull
            val tag = parseRoleTag(rawName)
            updated[name] = SyncplayParticipant(
                username = name,
                room = currentRoom,
                filename = rawName,
                durationSec = file?.get("duration")?.jsonPrimitive?.doubleOrNull,
                isReady = obj["isReady"]?.jsonPrimitive?.booleanOrNull,
                role = tag?.first,
                tagId = tag?.second,
            )
        }
        participants.clear()
        participants.putAll(updated)
        _events.tryEmit(SyncplayEvent.UsersChanged(participants.values.toList()))
    }

    private fun handleChatPacket(chat: JsonObject) {
        val sender = chat["username"]?.jsonPrimitive?.contentOrNull ?: "Room"
        val message = chat["message"]?.jsonPrimitive?.contentOrNull ?: return
        if (message.startsWith(TogetherStream.WIRE_PREFIX)) processSidebandChunk(sender, message)
        else _events.tryEmit(SyncplayEvent.ChatReceived(sender, message))
    }

    private fun processSidebandChunk(sender: String, raw: String) {
        val parts = raw.removePrefix(TogetherStream.WIRE_PREFIX).split('|', limit = 4)
        if (parts.size < 4) return
        val streamId = parts[0]
        val index = parts[1].toIntOrNull() ?: return
        val count = parts[2].toIntOrNull() ?: return
        val now = System.currentTimeMillis()
        chunkBuffer.entries.removeIf { now - it.value.createdAt > 12_000L }
        val key = "$sender|$streamId"
        val accumulator = chunkBuffer.getOrPut(key) { ChunkAccumulator(sender, streamId, count) }
        accumulator.parts[index] = parts[3]
        if (accumulator.parts.size >= accumulator.count) {
            chunkBuffer.remove(key)
            val payload = (0 until accumulator.count).joinToString("") { accumulator.parts[it].orEmpty() }
            if (payload.isNotBlank()) _events.tryEmit(SyncplayEvent.SidebandReceived(sender, streamId, payload))
        }
    }

    private fun parseRoleTag(filename: String?): Pair<TogetherRole, String>? {
        if (filename.isNullOrBlank()) return null
        val match = Regex("""\[(?:sn|dt)\|([phvg])\|([a-fA-F0-9]+)]""").find(filename) ?: return null
        val presenter = match.groupValues[1] in setOf("p", "h")
        val role = if (presenter) TogetherRole.PRESENTER else TogetherRole.VIEWER
        return role to match.groupValues[2]
    }

    fun disconnect() {
        cleanupConnection(null)
    }

    private fun cleanupConnection(reason: String?) {
        val wasConnected = isConnected || socket != null
        isConnected = false
        readerJob?.cancel()
        keepAliveJob?.cancel()
        readerJob = null
        keepAliveJob = null
        runCatching { writer?.close() }
        runCatching { socket?.close() }
        writer = null
        socket = null
        participants.clear()
        chunkBuffer.clear()
        scope?.cancel()
        scope = null
        if (wasConnected && reason != null) _events.tryEmit(SyncplayEvent.Disconnected(reason))
    }
}
