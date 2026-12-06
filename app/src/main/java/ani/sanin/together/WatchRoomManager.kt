package ani.sanin.together

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import ani.sanin.connections.anilist.Anilist
import ani.sanin.connections.mal.MAL
import ani.sanin.settings.saving.PrefManager
import ani.sanin.snackString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs

enum class WatchRoomStatus { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

data class WatchRoomMessage(
    val id: String = UUID.randomUUID().toString(),
    val sender: String,
    val text: String,
    val isSystem: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class StreamPlaybackState(
    val positionMs: Long = 0L,
    val paused: Boolean = true,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val watchers: Set<String> = emptySet(),
)

data class WatchRoomState(
    val status: WatchRoomStatus = WatchRoomStatus.DISCONNECTED,
    val room: String = "",
    val server: String = TogetherLink.DEFAULT_SERVER,
    val username: String = "",
    val role: TogetherRole = TogetherRole.VIEWER,
    val isReady: Boolean = true,
    val rttMs: Int = 0,
    val participants: List<SyncplayParticipant> = emptyList(),
    val messages: List<WatchRoomMessage> = emptyList(),
    val sharedStream: TogetherStream? = null,
    val sharedStreams: List<TogetherStream> = emptyList(),
    val streamSessions: Map<String, StreamPlaybackState> = emptyMap(),
    val watchingStreamId: String? = null,
    val localStreamName: String? = null,
    val errorMessage: String? = null,
) {
    val isConnected: Boolean get() = status == WatchRoomStatus.CONNECTED
    val inviteUrl: String get() = if (room.isNotBlank()) TogetherLink.createUrl(room, server) else ""
}

interface WatchRoomPlayerBridge {
    fun isPlayerReady(): Boolean
    fun getCurrentPositionMs(): Long
    fun isPlayerPaused(): Boolean
    fun syncPlay()
    fun syncPause()
    fun syncSeekTo(positionMs: Long)
    fun syncPlaybackSpeed(speed: Float)
    fun getDefaultPlaybackSpeed(): Float
    fun getCurrentShareableStream(): TogetherStream?
}

object WatchRoomManager {
    private const val PREF_SERVER = "together_last_server"
    private const val PREF_USERNAME = "together_last_username"
    private const val SUPPRESS_SYNC_MS = 1200L
    private const val SYNC_INTERVAL_MS = 1000L
    private const val RETRY_COUNT = 12

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val client = SyncplayClient()
    private val localTagId = UUID.randomUUID().toString().replace("-", "").take(8)

    private val _state = MutableStateFlow(
        WatchRoomState(
            server = loadSavedServer(),
            username = loadDefaultUsername(),
        ),
    )
    val state: StateFlow<WatchRoomState> = _state.asStateFlow()

    @Volatile
    private var playerBridge: WatchRoomPlayerBridge? = null
    private var eventCollectorJob: Job? = null
    private var syncTickerJob: Job? = null
    private var reconnectJob: Job? = null
    private var applyStateJob: Job? = null
    private var suppressOutgoingUntilMs = 0L
    private var speedChanged = false
    private var lastConnect: Triple<String, String, String>? = null
    private var manualDisconnect = false
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    init {
        eventCollectorJob = scope.launch {
            client.events.collect { event ->
                withContext(Dispatchers.Main) { handleClientEvent(event) }
            }
        }
    }

    fun loadSavedServer(): String =
        PrefManager.getNullableCustomVal(PREF_SERVER, null, String::class.java)
            ?.takeIf { it.isNotBlank() } ?: TogetherLink.DEFAULT_SERVER

    fun loadDefaultUsername(): String {
        val saved = PrefManager.getNullableCustomVal(PREF_USERNAME, null, String::class.java)
            ?.takeIf { it.isNotBlank() }
        if (saved != null) return saved
        return Anilist.username?.takeIf { it.isNotBlank() }
            ?: MAL.username?.takeIf { it.isNotBlank() }
            ?: "SaninUser"
    }

    fun generateRandomRoomName(): String = "sn-${UUID.randomUUID().toString().take(6)}"

    fun createRoom(
        roomName: String = generateRandomRoomName(),
        server: String = loadSavedServer(),
        username: String = loadDefaultUsername(),
    ) {
        connect(roomName, server, username, TogetherRole.PRESENTER)
    }

    fun joinRoom(
        roomName: String,
        server: String = loadSavedServer(),
        username: String = loadDefaultUsername(),
    ) {
        connect(roomName, server, username, TogetherRole.VIEWER)
    }

    private fun connect(roomName: String, server: String, username: String, role: TogetherRole) {
        val cleanRoom = roomName.trim().ifBlank { generateRandomRoomName() }
        val cleanServer = TogetherLink.normalizeServer(server)
        val cleanUser = username.trim().ifBlank { loadDefaultUsername() }
        manualDisconnect = false
        reconnectJob?.cancel()
        reconnectJob = null
        lastConnect = Triple(cleanRoom, cleanServer, cleanUser)
        PrefManager.setCustomVal(PREF_SERVER, cleanServer)
        PrefManager.setCustomVal(PREF_USERNAME, cleanUser)
        _state.update {
            it.copy(
                status = WatchRoomStatus.CONNECTING,
                room = cleanRoom,
                server = cleanServer,
                username = cleanUser,
                role = role,
                participants = emptyList(),
                messages = listOf(
                    WatchRoomMessage(
                        sender = "System",
                        text = "Connecting to $cleanRoom ($cleanServer)...",
                        isSystem = true,
                    ),
                ),
                sharedStream = null,
                sharedStreams = emptyList(),
                streamSessions = emptyMap(),
                watchingStreamId = null,
                errorMessage = null,
            )
        }
        appContext?.let { ContextCompat.startForegroundService(it, Intent(it, WatchRoomService::class.java)) }
        client.connect(cleanServer, cleanRoom, cleanUser)
    }

    fun leaveRoom() {
        manualDisconnect = true
        stopWatching(showSnack = false)
        reconnectJob?.cancel()
        reconnectJob = null
        syncTickerJob?.cancel()
        syncTickerJob = null
        client.disconnect()
        appContext?.stopService(Intent(appContext, WatchRoomService::class.java))
        lastConnect = null
        _state.update {
            it.copy(
                status = WatchRoomStatus.DISCONNECTED,
                participants = emptyList(),
                sharedStream = null,
                sharedStreams = emptyList(),
                streamSessions = emptyMap(),
                watchingStreamId = null,
                errorMessage = null,
            )
        }
    }

    fun toggleReady() {
        if (!_state.value.isConnected) return
        val next = !_state.value.isReady
        _state.update { it.copy(isReady = next) }
        client.sendReady(next)
    }

    fun sendChat(message: String) {
        if (!_state.value.isConnected || message.isBlank()) return
        client.sendChat(message)
    }

    fun canControlPlayback(): Boolean = _state.value.isConnected

    fun canShareCurrentStream(): Boolean {
        val stream = playerBridge?.getCurrentShareableStream() ?: return false
        return TogetherStream.isValidShareUrl(stream.videoUrl)
    }

    fun shareCurrentPlayerStream(): Boolean {
        val stream = playerBridge?.getCurrentShareableStream() ?: return false
        return publishSharedStream(stream)
    }

    fun publishSharedStream(stream: TogetherStream): Boolean {
        if (!_state.value.isConnected) return false
        if (!TogetherStream.isValidShareUrl(stream.videoUrl)) return false
        val payload = TogetherStream.serializeStreamPayload(stream)
        val streamId = streamIdOf(stream)
        val safe = stream.copy(
            headers = TogetherStream.safeHeaders(stream.headers),
            sharedBy = _state.value.username,
            sharedById = streamId,
        )
        _state.update {
            it.copy(
                sharedStream = safe,
                sharedStreams = (it.sharedStreams + safe)
                    .distinctBy { item -> streamIdOf(item) }
                    .takeLast(12),
                localStreamName = "${safe.mediaTitle} ${safe.episodeLabel}".trim(),
            )
        }
        updateFileMetadata("${safe.mediaTitle} - ${safe.episodeLabel}")
        client.sendSideband(streamId, payload)
        val title = "${safe.mediaTitle} ${safe.episodeLabel}".trim()
        appendSystemMessage("Shared stream: $title")
        snackString("Stream shared: $title")
        return true
    }

    fun startWatching(stream: TogetherStream) {
        val id = streamIdOf(stream)
        if (_state.value.watchingStreamId == id) return
        stopWatching(showSnack = false)
        val session = sessionOf(id)
        _state.update { it.copy(watchingStreamId = id) }
        updateSession(id, watcher = _state.value.username)
        val title = listOf(stream.mediaTitle, stream.episodeLabel)
            .filter { it.isNotBlank() }.joinToString(" - ")
            .ifBlank { "stream" }
        appendSystemMessage("Joined $title")
        snackString("Joined $title")
        sendWatchSideband(id, "ASK")
        sendWatchSideband(id, "JOIN:${session.positionMs}:${session.paused.toInt()}")
    }

    fun stopWatching(showSnack: Boolean = true) {
        val id = _state.value.watchingStreamId ?: return
        val bridge = playerBridge
        if (bridge != null && bridge.isPlayerReady()) {
            updateSession(id, bridge.getCurrentPositionMs(), bridge.isPlayerPaused())
        }
        sendWatchSideband(id, "LEAVE")
        updateSession(id, watcher = _state.value.username, removeWatcher = true)
        _state.update { it.copy(watchingStreamId = null) }
        if (showSnack) snackString("Left stream")
    }

    fun attachPlayer(bridge: WatchRoomPlayerBridge, initialLabel: String? = null) {
        playerBridge = bridge
        if (!initialLabel.isNullOrBlank()) _state.update { it.copy(localStreamName = initialLabel) }
        if (!_state.value.isConnected) return
        updateFileMetadata(initialLabel ?: _state.value.localStreamName ?: "Sanin Player")
        startSyncTicker()
        val id = _state.value.watchingStreamId
        if (id != null) {
            sendWatchSideband(id, "ASK")
            applyStoredStateToPlayer(forceSeek = true)
        }
    }

    fun detachPlayer(bridge: WatchRoomPlayerBridge) {
        if (playerBridge !== bridge) return
        stopWatching(showSnack = false)
        playerBridge = null
        syncTickerJob?.cancel()
        syncTickerJob = null
        applyStateJob?.cancel()
        applyStateJob = null
        if (_state.value.isConnected) updateFileMetadata("Browsing Sanin")
    }

    fun notifyLocalPlayPause(paused: Boolean, positionMs: Long) {
        if (!_state.value.isConnected || System.currentTimeMillis() < suppressOutgoingUntilMs) return
        val id = _state.value.watchingStreamId ?: return
        val position = positionMs.coerceAtLeast(0L)
        updateSession(id, position, paused)
        sendWatchSideband(id, "PLAY:${position}:${paused.toInt()}")
    }

    fun notifyLocalSeek(positionMs: Long, paused: Boolean) {
        if (!_state.value.isConnected || System.currentTimeMillis() < suppressOutgoingUntilMs) return
        val id = _state.value.watchingStreamId ?: return
        val position = positionMs.coerceAtLeast(0L)
        updateSession(id, position, paused)
        sendWatchSideband(id, "PLAY:${position}:${paused.toInt()}")
    }

    fun pausePlayback() {
        setLocalPlayback(paused = true)
    }

    fun resumePlayback() {
        setLocalPlayback(paused = false)
    }

    private fun setLocalPlayback(paused: Boolean) {
        val bridge = playerBridge ?: return
        scope.launch(Dispatchers.Main) {
            if (!bridge.isPlayerReady()) return@launch
            if (bridge.isPlayerPaused() == paused) return@launch
            suppressOutgoingUntilMs = System.currentTimeMillis() + SUPPRESS_SYNC_MS
            if (paused) bridge.syncPause() else bridge.syncPlay()
            val position = bridge.getCurrentPositionMs().coerceAtLeast(0L)
            val id = _state.value.watchingStreamId
            if (id != null) {
                updateSession(id, position, paused)
                sendWatchSideband(id, "PLAY:${position}:${paused.toInt()}")
            }
        }
    }

    fun streamIdOf(stream: TogetherStream): String =
        stream.sharedById ?: abs(stream.videoUrl.hashCode()).toString().take(6)

    private fun sessionOf(id: String): StreamPlaybackState =
        _state.value.streamSessions[id] ?: StreamPlaybackState()

    private fun Boolean.toInt(): Int = if (this) 1 else 0

    private fun updateSession(
        id: String,
        positionMs: Long? = null,
        paused: Boolean? = null,
        watcher: String? = null,
        removeWatcher: Boolean = false,
    ) {
        _state.update { state ->
            val current = state.streamSessions[id] ?: StreamPlaybackState()
            val watchers = when {
                watcher == null -> current.watchers
                removeWatcher -> current.watchers - watcher
                else -> current.watchers + watcher
            }
            val updated = current.copy(
                positionMs = positionMs ?: current.positionMs,
                paused = paused ?: current.paused,
                updatedAtMs = System.currentTimeMillis(),
                watchers = watchers,
            )
            state.copy(streamSessions = state.streamSessions + (id to updated))
        }
    }

    private fun sendWatchSideband(streamId: String, command: String) {
        if (!_state.value.isConnected) return
        client.sendSideband(streamId, command)
    }

    private fun applyStoredStateToPlayer(forceSeek: Boolean) {
        applyStateJob?.cancel()
        applyStateJob = scope.launch(Dispatchers.Main) {
            val id = _state.value.watchingStreamId ?: return@launch
            repeat(RETRY_COUNT) { attempt ->
                val bridge = playerBridge
                val session = sessionOf(id)
                if (bridge != null && bridge.isPlayerReady()) {
                    applyStreamStateToPlayer(bridge, session.positionMs, session.paused, forceSeek)
                    return@launch
                }
                if (attempt == RETRY_COUNT - 1) snackString("Waiting for player to load")
                delay(250)
            }
        }
    }

    private fun applyStreamStateToPlayer(
        bridge: WatchRoomPlayerBridge,
        positionMs: Long,
        paused: Boolean,
        forceSeek: Boolean,
    ) {
        suppressOutgoingUntilMs = System.currentTimeMillis() + SUPPRESS_SYNC_MS
        if (paused != bridge.isPlayerPaused()) {
            if (paused) bridge.syncPause() else bridge.syncPlay()
        }
        applyRemotePosition(
            bridge = bridge,
            remoteSec = positionMs / 1000.0,
            remotePaused = paused,
            doSeek = false,
            forceSeek = forceSeek,
        )
    }

    private fun startSyncTicker() {
        syncTickerJob?.cancel()
        syncTickerJob = scope.launch(Dispatchers.Main) {
            while (isActive) {
                delay(SYNC_INTERVAL_MS)
                val bridge = playerBridge ?: continue
                val state = _state.value
                if (!state.isConnected || !bridge.isPlayerReady()) continue
                val position = bridge.getCurrentPositionMs().coerceAtLeast(0L)
                val paused = bridge.isPlayerPaused()
                client.sendState(
                    positionSec = position / 1000.0,
                    paused = paused,
                    clientRttSec = state.rttMs / 1000.0,
                )
                val id = state.watchingStreamId ?: continue
                updateSession(id, position, paused)
                sendWatchSideband(id, "PLAY:${position}:${paused.toInt()}")
            }
        }
    }

    private fun updateFileMetadata(label: String) {
        if (!_state.value.isConnected) return
        val roleCode = if (_state.value.role == TogetherRole.PRESENTER) "p" else "v"
        client.sendSetFile("${label.take(220)} [sn|$roleCode|$localTagId]")
    }

    private fun appendSystemMessage(text: String) {
        _state.update {
            it.copy(
                messages = (it.messages + WatchRoomMessage(sender = "System", text = text, isSystem = true))
                    .takeLast(120),
            )
        }
    }

    private fun scheduleReconnect(reason: String?) {
        if (manualDisconnect) return
        val connectData = lastConnect ?: return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            repeat(5) { attempt ->
                val wait = 2000L * (attempt + 1)
                delay(wait)
                if (manualDisconnect || _state.value.isConnected) return@launch
                appendSystemMessage("Reconnecting (${attempt + 1}/5)...")
                client.connect(connectData.third, connectData.second, connectData.first)
                delay(1000)
                if (_state.value.isConnected || _state.value.status == WatchRoomStatus.CONNECTING) return@launch
            }
            appendSystemMessage(reason ?: "Could not reconnect. Tap Join to try again.")
            _state.update { it.copy(status = WatchRoomStatus.ERROR, errorMessage = reason) }
        }
    }

    private fun handleClientEvent(event: SyncplayEvent) {
        when (event) {
            is SyncplayEvent.Connected -> {
                manualDisconnect = false
                reconnectJob?.cancel()
                reconnectJob = null
                _state.update {
                    it.copy(
                        status = WatchRoomStatus.CONNECTED,
                        room = event.room,
                        server = event.server,
                        username = event.username,
                        errorMessage = null,
                    )
                }
                appendSystemMessage("Joined room '${event.room}' as ${event.username}")
                client.sendReady(_state.value.isReady, manuallyInitiated = false)
                val label = playerBridge?.getCurrentShareableStream()?.let {
                    "${it.mediaTitle} - ${it.episodeLabel}"
                } ?: _state.value.localStreamName ?: "Sanin Player"
                updateFileMetadata(label)
                if (playerBridge != null) startSyncTicker()
                val id = _state.value.watchingStreamId
                if (id != null) {
                    sendWatchSideband(id, "ASK")
                    sendWatchSideband(id, "JOIN:${sessionOf(id).positionMs}:${sessionOf(id).paused.toInt()}")
                }
            }

            is SyncplayEvent.Disconnected -> {
                syncTickerJob?.cancel()
                syncTickerJob = null
                _state.update {
                    it.copy(
                        status = WatchRoomStatus.DISCONNECTED,
                        participants = emptyList(),
                        watchingStreamId = null,
                        errorMessage = event.reason,
                    )
                }
                appendSystemMessage(event.reason ?: "Disconnected from room")
                scheduleReconnect(event.reason)
            }

            is SyncplayEvent.Error -> {
                _state.update {
                    it.copy(
                        status = if (it.isConnected) it.status else WatchRoomStatus.ERROR,
                        errorMessage = event.message,
                    )
                }
                appendSystemMessage("Error: ${event.message}")
            }

            is SyncplayEvent.UsersChanged -> {
                _state.update { it.copy(participants = event.participants) }
            }

            is SyncplayEvent.ChatReceived -> _state.update {
                it.copy(
                    messages = (it.messages + WatchRoomMessage(sender = event.username, text = event.message))
                        .takeLast(120),
                )
            }

            is SyncplayEvent.SidebandReceived -> handleSidebandPayload(event)
            is SyncplayEvent.StateUpdate -> {
                if (event.serverRttMs > 0) _state.update { it.copy(rttMs = event.serverRttMs) }
            }
        }
    }

    private fun handleSidebandPayload(event: SyncplayEvent.SidebandReceived) {
        val payload = event.payload
        if (payload.startsWith("S:")) {
            val stream = TogetherStream.deserializeStreamPayload(
                payload,
                sharedBy = event.sender,
                sharedById = event.streamId,
            )
            if (stream != null) {
                _state.update {
                    it.copy(
                        sharedStream = stream,
                        sharedStreams = (it.sharedStreams + stream)
                            .distinctBy { item -> streamIdOf(item) }
                            .takeLast(12),
                    )
                }
                if (event.sender != _state.value.username) {
                    val title = "${stream.mediaTitle} ${stream.episodeLabel}".trim()
                    appendSystemMessage("${event.sender} shared: $title")
                    snackString("${event.sender} shared a stream")
                }
            }
            return
        }

        val parts = payload.split(':')
        when (parts.firstOrNull()) {
            "ASK" -> {
                if (_state.value.watchingStreamId == event.streamId) broadcastCurrentState(event.streamId)
            }

            "JOIN" -> {
                val position = parts.getOrNull(1)?.toLongOrNull() ?: sessionOf(event.streamId).positionMs
                val paused = parts.getOrNull(2)?.toIntOrNull() == 1
                updateSession(event.streamId, position, paused, watcher = event.sender)
                if (event.sender != _state.value.username) {
                    snackString("${event.sender} joined the stream")
                }
                if (_state.value.watchingStreamId == event.streamId) broadcastCurrentState(event.streamId)
            }

            "LEAVE" -> {
                updateSession(event.streamId, watcher = event.sender, removeWatcher = true)
                if (event.sender != _state.value.username) {
                    snackString("${event.sender} left the stream")
                }
            }

            "PLAY" -> {
                val position = parts.getOrNull(1)?.toLongOrNull() ?: return
                val paused = parts.getOrNull(2)?.toIntOrNull() == 1
                updateSession(event.streamId, position, paused, watcher = event.sender)
                if (_state.value.watchingStreamId != event.streamId) return
                if (event.sender == _state.value.username) return
                val bridge = playerBridge ?: return
                if (!bridge.isPlayerReady()) return
                applyStreamStateToPlayer(bridge, position, paused, forceSeek = false)
            }
        }
    }

    private fun broadcastCurrentState(streamId: String) {
        val bridge = playerBridge ?: return
        if (!bridge.isPlayerReady()) return
        val position = bridge.getCurrentPositionMs().coerceAtLeast(0L)
        val paused = bridge.isPlayerPaused()
        updateSession(streamId, position, paused)
        sendWatchSideband(streamId, "PLAY:${position}:${paused.toInt()}")
    }

    private fun applyRemotePosition(
        bridge: WatchRoomPlayerBridge,
        remoteSec: Double,
        remotePaused: Boolean?,
        doSeek: Boolean,
        forceSeek: Boolean = false,
    ) {
        val compensated = if (remotePaused == false) remoteSec + _state.value.rttMs / 2000.0 else remoteSec
        val targetMs = (compensated * 1000.0).toLong().coerceAtLeast(0L)
        val localMs = bridge.getCurrentPositionMs()
        val difference = abs(targetMs - localMs)
        when {
            forceSeek || doSeek || difference > 2500L -> {
                resetSpeed(bridge)
                bridge.syncSeekTo(targetMs)
            }

            remotePaused == false && targetMs - localMs in 500L..2500L -> {
                bridge.syncPlaybackSpeed(1.05f)
                speedChanged = true
            }

            remotePaused == false && localMs - targetMs in 500L..2500L -> {
                bridge.syncPlaybackSpeed(0.95f)
                speedChanged = true
            }

            else -> resetSpeed(bridge)
        }
    }

    private fun resetSpeed(bridge: WatchRoomPlayerBridge) {
        if (!speedChanged) return
        bridge.syncPlaybackSpeed(bridge.getDefaultPlaybackSpeed())
        speedChanged = false
    }
}
