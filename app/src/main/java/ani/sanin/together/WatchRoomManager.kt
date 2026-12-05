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

data class WatchRoomState(
    val status: WatchRoomStatus = WatchRoomStatus.DISCONNECTED,
    val room: String = "",
    val server: String = TogetherLink.DEFAULT_SERVER,
    val username: String = "",
    val role: TogetherRole = TogetherRole.VIEWER,
    val isReady: Boolean = true,
    val allowViewerControl: Boolean = false,
    val rttMs: Int = 0,
    val participants: List<SyncplayParticipant> = emptyList(),
    val messages: List<WatchRoomMessage> = emptyList(),
    val sharedStream: TogetherStream? = null,
    val sharedStreams: List<TogetherStream> = emptyList(),
    val presenterName: String? = null,
    val localStreamName: String? = null,
    val errorMessage: String? = null,
) {
    val isConnected: Boolean get() = status == WatchRoomStatus.CONNECTED
    val isPresenter: Boolean get() = role == TogetherRole.PRESENTER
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

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val client = SyncplayClient()
    private val localTagId = UUID.randomUUID().toString().replace("-", "").take(8)
    private var lastStreamId = ""
    private var lastParticipantCount = 0
    private var lastParticipantNames = emptySet<String>()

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
        lastParticipantCount = 0
        lastParticipantNames = emptySet()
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
                allowViewerControl = false,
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
                presenterName = if (role == TogetherRole.PRESENTER) cleanUser else null,
                errorMessage = null,
            )
        }
        appContext?.let { ContextCompat.startForegroundService(it, Intent(it, WatchRoomService::class.java)) }
        client.connect(cleanServer, cleanRoom, cleanUser)
    }

    fun leaveRoom() {
        manualDisconnect = true
        reconnectJob?.cancel()
        reconnectJob = null
        syncTickerJob?.cancel()
        syncTickerJob = null
        if (_state.value.isPresenter && _state.value.isConnected) {
            client.sendSideband(lastStreamId.ifBlank { "room" }, "X:close")
        }
        client.disconnect()
        appContext?.stopService(Intent(appContext, WatchRoomService::class.java))
        lastConnect = null
        _state.update {
            it.copy(
                status = WatchRoomStatus.DISCONNECTED,
                participants = emptyList(),
                sharedStream = null,
                sharedStreams = emptyList(),
                presenterName = null,
                allowViewerControl = false,
                errorMessage = null,
            )
        }
    }

    fun toggleReady() {
        val current = _state.value
        if (!current.isConnected) return
        val next = !current.isReady
        _state.update { it.copy(isReady = next) }
        client.sendReady(next)
    }

    fun sendChat(message: String) {
        if (!_state.value.isConnected || message.isBlank()) return
        client.sendChat(message)
    }

    fun canControlPlayback(): Boolean =
        _state.value.isConnected && (_state.value.isPresenter || _state.value.allowViewerControl)

    fun toggleViewerControl() {
        if (!_state.value.isConnected || !_state.value.isPresenter) return
        val next = !_state.value.allowViewerControl
        _state.update { it.copy(allowViewerControl = next) }
        client.sendSideband(localTagId, "A:${if (next) "1" else "0"}")
    }

    fun pausePlayback() {
        if (!canControlPlayback()) return
        if (_state.value.isPresenter) {
            scope.launch(Dispatchers.Main) { playerBridge?.syncPause() }
        } else {
            client.sendSideband(localTagId, "R:pause")
        }
    }

    fun resumePlayback() {
        if (!canControlPlayback()) return
        if (_state.value.isPresenter) {
            scope.launch(Dispatchers.Main) { playerBridge?.syncPlay() }
        } else {
            client.sendSideband(localTagId, "R:resume")
        }
    }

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
        val streamId = UUID.randomUUID().toString().replace("-", "").take(6)
        lastStreamId = streamId
        val safe = stream.copy(
            headers = TogetherStream.safeHeaders(stream.headers),
            sharedBy = _state.value.username,
            sharedById = streamId,
        )
        _state.update {
            it.copy(
                role = TogetherRole.PRESENTER,
                sharedStream = safe,
                sharedStreams = (_state.value.sharedStreams + safe)
                    .distinctBy { it.sharedById ?: it.videoUrl }
                    .takeLast(12),
                presenterName = _state.value.username,
                localStreamName = "${safe.mediaTitle} ${safe.episodeLabel}".trim(),
            )
        }
        updateFileMetadata("${safe.mediaTitle} - ${safe.episodeLabel}")
        client.sendSideband(streamId, payload)
        appendSystemMessage("Shared stream: ${safe.mediaTitle} (${safe.episodeLabel})")
        return true
    }

    fun attachPlayer(bridge: WatchRoomPlayerBridge, initialLabel: String? = null) {
        playerBridge = bridge
        val current = _state.value
        if (!initialLabel.isNullOrBlank()) _state.update { it.copy(localStreamName = initialLabel) }
        if (current.isConnected) {
            updateFileMetadata(initialLabel ?: current.localStreamName ?: "Sanin Player")
            startSyncTicker()
            if (current.isPresenter) {
                bridge.getCurrentShareableStream()?.let {
                    if (TogetherStream.isValidShareUrl(it.videoUrl)) publishSharedStream(it)
                }
            }
        }
    }

    fun detachPlayer(bridge: WatchRoomPlayerBridge) {
        if (playerBridge !== bridge) return
        playerBridge = null
        syncTickerJob?.cancel()
        syncTickerJob = null
        if (_state.value.isConnected) updateFileMetadata("Browsing Sanin")
    }

    fun notifyLocalPlayPause(paused: Boolean, positionMs: Long) {
        if (!_state.value.isConnected || System.currentTimeMillis() < suppressOutgoingUntilMs) return
        val state = _state.value
        if (!state.isPresenter && !state.allowViewerControl) return
        if (!state.isPresenter) {
            client.sendSideband(localTagId, if (paused) "R:pause" else "R:resume")
            return
        }
        client.sendState(
            positionSec = (positionMs / 1000.0).coerceAtLeast(0.0),
            paused = paused,
            doSeek = false,
            clientRttSec = state.rttMs / 1000.0,
        )
    }

    fun notifyLocalSeek(positionMs: Long, paused: Boolean) {
        if (!_state.value.isConnected || System.currentTimeMillis() < suppressOutgoingUntilMs) return
        val state = _state.value
        if (!state.isPresenter && !state.allowViewerControl) return
        if (!state.isPresenter) {
            client.sendSideband(localTagId, "R:seek:${(positionMs / 1000.0).coerceAtLeast(0.0)}")
            return
        }
        client.sendState(
            positionSec = (positionMs / 1000.0).coerceAtLeast(0.0),
            paused = paused,
            doSeek = true,
            clientRttSec = state.rttMs / 1000.0,
        )
    }

    private fun startSyncTicker() {
        syncTickerJob?.cancel()
        syncTickerJob = scope.launch(Dispatchers.Main) {
            while (isActive) {
                delay(1500)
                val bridge = playerBridge ?: continue
                if (!_state.value.isConnected || !bridge.isPlayerReady()) continue
                if (!_state.value.isPresenter && _state.value.presenterName != null) continue
                client.sendState(
                    positionSec = bridge.getCurrentPositionMs() / 1000.0,
                    paused = bridge.isPlayerPaused(),
                    clientRttSec = _state.value.rttMs / 1000.0,
                )
            }
        }
    }

    private fun updateFileMetadata(label: String) {
        if (!_state.value.isConnected) return
        val roleCode = if (_state.value.isPresenter) "p" else "v"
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
                if (_state.value.isPresenter) {
                    _state.update { it.copy(presenterName = _state.value.username) }
                    playerBridge?.getCurrentShareableStream()?.let {
                        if (TogetherStream.isValidShareUrl(it.videoUrl)) publishSharedStream(it)
                    }
                }
                val label = playerBridge?.getCurrentShareableStream()?.let {
                    "${it.mediaTitle} - ${it.episodeLabel}"
                } ?: _state.value.localStreamName ?: "Sanin Player"
                updateFileMetadata(label)
                if (playerBridge != null) startSyncTicker()
                if (!_state.value.isPresenter) client.sendSideband(localTagId, "W:$localTagId")
            }

            is SyncplayEvent.Disconnected -> {
                syncTickerJob?.cancel()
                syncTickerJob = null
                _state.update {
                    it.copy(
                        status = WatchRoomStatus.DISCONNECTED,
                        participants = emptyList(),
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
                val previous = lastParticipantCount
                val previousNames = lastParticipantNames
                val currentNames = event.participants.map { it.username }.toSet()
                lastParticipantCount = event.participants.size
                lastParticipantNames = currentNames
                _state.update { it.copy(participants = event.participants) }
                val joined = event.participants.firstOrNull { it.username !in previousNames }
                if (_state.value.isPresenter && previous > 0 && event.participants.size > previous) {
                    val message = "${joined?.username ?: "A viewer"} joined the WatchRoom"
                    appendSystemMessage(message)
                    snackString(message)
                }
            }

            is SyncplayEvent.ChatReceived -> _state.update {
                it.copy(
                    messages = (it.messages + WatchRoomMessage(sender = event.username, text = event.message))
                        .takeLast(120),
                )
            }

            is SyncplayEvent.SidebandReceived -> handleSidebandPayload(event)
            is SyncplayEvent.StateUpdate -> handleRemoteState(event)
        }
    }

    private fun handleSidebandPayload(event: SyncplayEvent.SidebandReceived) {
        val payload = event.payload
        when {
            payload.startsWith("S:") -> {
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
                                .distinctBy { item -> item.sharedById ?: item.videoUrl }
                                .takeLast(12),
                            presenterName = it.presenterName ?: stream.sharedBy ?: event.sender,
                        )
                    }
                    if (event.sender != _state.value.username) {
                        appendSystemMessage("${event.sender} shared: ${stream.mediaTitle} (${stream.episodeLabel})")
                    }
                }
            }

            payload.startsWith("W:") -> {
                if (_state.value.isPresenter) {
                    playerBridge?.getCurrentShareableStream()?.let { publishSharedStream(it) }
                        ?: _state.value.sharedStream?.let { publishSharedStream(it) }
                }
            }

            payload == "X:close" -> {
                if (event.sender != _state.value.username) appendSystemMessage("Presenter closed the WatchRoom")
            }

            payload == "A:1" || payload == "A:0" -> {
                val fromPresenter = event.sender == _state.value.presenterName ||
                    _state.value.participants.any {
                        it.username == event.sender && it.role == TogetherRole.PRESENTER
                    }
                if (fromPresenter || _state.value.isPresenter) {
                    _state.update { it.copy(allowViewerControl = payload == "A:1") }
                }
            }

            payload == "R:pause" -> {
                val bridge = playerBridge ?: return
                if (_state.value.isPresenter && _state.value.allowViewerControl &&
                    bridge.isPlayerReady() && !bridge.isPlayerPaused()
                ) {
                    scope.launch(Dispatchers.Main) { bridge.syncPause() }
                }
            }

            payload == "R:resume" -> {
                val bridge = playerBridge ?: return
                if (_state.value.isPresenter && _state.value.allowViewerControl &&
                    bridge.isPlayerReady() && bridge.isPlayerPaused()
                ) {
                    scope.launch(Dispatchers.Main) { bridge.syncPlay() }
                }
            }

            payload.startsWith("R:seek:") -> {
                val bridge = playerBridge ?: return
                val target = payload.removePrefix("R:seek:").toDoubleOrNull() ?: return
                if (_state.value.isPresenter && _state.value.allowViewerControl && bridge.isPlayerReady()) {
                    scope.launch(Dispatchers.Main) {
                        bridge.syncSeekTo((target * 1000.0).toLong().coerceAtLeast(0L))
                    }
                }
            }

        }
    }

    private fun handleRemoteState(update: SyncplayEvent.StateUpdate) {
        if (update.serverRttMs > 0) _state.update { it.copy(rttMs = update.serverRttMs) }
        val state = _state.value
        val bridge = playerBridge ?: return
        if (!bridge.isPlayerReady()) return
        if (update.setBy == state.username) return
        if (state.presenterName != null && update.setBy != state.presenterName) return
        if (update.hasClientIgnoring || update.hasServerIgnoring) return
        scope.launch(Dispatchers.Main) {
            suppressOutgoingUntilMs = System.currentTimeMillis() + SUPPRESS_SYNC_MS
            if (update.paused != null && update.paused != bridge.isPlayerPaused()) {
                if (update.paused) bridge.syncPause() else bridge.syncPlay()
            }
            update.positionSec?.let { applyRemotePosition(bridge, it, update.paused, update.doSeek) }
        }
    }

    private fun applyRemotePosition(
        bridge: WatchRoomPlayerBridge,
        remoteSec: Double,
        remotePaused: Boolean?,
        doSeek: Boolean,
    ) {
        val compensated = if (remotePaused == false) remoteSec + _state.value.rttMs / 2000.0 else remoteSec
        val targetMs = (compensated * 1000.0).toLong().coerceAtLeast(0L)
        val localMs = bridge.getCurrentPositionMs()
        val difference = abs(targetMs - localMs)
        when {
            doSeek || difference > 2500L -> {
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
