package ani.sanin.together

import android.content.Intent
import android.text.method.ScrollingMovementMethod
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import ani.sanin.R
import ani.sanin.copyToClipboard
import ani.sanin.databinding.ActivityWatchRoomBinding
import ani.sanin.snackString
import ani.sanin.themes.ThemeManager
import ani.sanin.util.FocusEffectUtil
import ani.sanin.util.TvKeyboardUtil
import ani.sanin.util.customAlertDialog
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class WatchRoomActivity : AppCompatActivity() {
    private lateinit var binding: ActivityWatchRoomBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager(this).applyTheme()
        binding = ActivityWatchRoomBinding.inflate(layoutInflater)
        setContentView(binding.root)
        WatchRoomManager.init(this)

        binding.watchRoomChatLog.movementMethod = ScrollingMovementMethod()
        TvKeyboardUtil.retainWindowFocus(window)
        listOf(
            binding.watchRoomUsernameInput,
            binding.watchRoomServerInput,
            binding.watchRoomNameInput,
            binding.watchRoomChatInput,
        ).forEach { input ->
            TvKeyboardUtil.setupTvInput(input)
            input.setOnClickListener { TvKeyboardUtil.showKeyboardDelayed(it) }
        }
        binding.watchRoomUsernameInput.setText(WatchRoomManager.state.value.username)
        binding.watchRoomServerInput.setText(WatchRoomManager.state.value.server)

        binding.watchRoomBack.setOnClickListener { finish() }
        binding.watchRoomRandomButton.setOnClickListener {
            binding.watchRoomNameInput.setText(WatchRoomManager.generateRandomRoomName())
        }
        binding.watchRoomCreateButton.setOnClickListener {
            val room = binding.watchRoomNameInput.text?.toString()?.takeIf { it.isNotBlank() }
                ?: WatchRoomManager.generateRandomRoomName()
            WatchRoomManager.createRoom(
                roomName = room,
                server = binding.watchRoomServerInput.text?.toString().orEmpty(),
                username = binding.watchRoomUsernameInput.text?.toString().orEmpty(),
            )
            binding.watchRoomNameInput.setText(room)
        }
        binding.watchRoomJoinButton.setOnClickListener { joinFromInput() }
        binding.watchRoomNameInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                joinFromInput()
                true
            } else false
        }
        binding.watchRoomAllowControlButton.setOnClickListener { WatchRoomManager.toggleViewerControl() }
        binding.watchRoomPauseButton.setOnClickListener { WatchRoomManager.pausePlayback() }
        binding.watchRoomResumeButton.setOnClickListener { WatchRoomManager.resumePlayback() }
        binding.watchRoomReadyButton.setOnClickListener { WatchRoomManager.toggleReady() }
        binding.watchRoomCopyInviteButton.setOnClickListener {
            val url = WatchRoomManager.state.value.inviteUrl
            if (url.isNotBlank()) copyToClipboard(url, toast = true)
        }
        binding.watchRoomShareInviteButton.setOnClickListener {
            val url = WatchRoomManager.state.value.inviteUrl
            if (url.isBlank()) return@setOnClickListener
            startActivity(
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "Join my Sanin WatchRoom: $url")
                }.let { Intent.createChooser(it, getString(R.string.watch_room_share_invite)) },
            )
        }
        binding.watchRoomLeaveButton.setOnClickListener { WatchRoomManager.leaveRoom() }
        binding.watchRoomPlaySharedButton.setOnClickListener {
            val streams = WatchRoomManager.state.value.sharedStreams
                .ifEmpty { listOfNotNull(WatchRoomManager.state.value.sharedStream) }
            if (streams.isEmpty()) {
                snackString("No shared stream yet")
            } else if (streams.size == 1) {
                lifecycleScope.launch { WatchRoomPlayerLauncher.play(this@WatchRoomActivity, streams.first()) }
            } else {
                val labels = streams.map { stream ->
                    listOf(stream.mediaTitle, stream.episodeLabel)
                        .filter { it.isNotBlank() }
                        .joinToString(" - ")
                        .ifBlank { "Stream" } + " (${stream.sharedBy ?: "room"})"
                }.toTypedArray()
                customAlertDialog().apply {
                    setTitle("Choose a stream")
                    singleChoiceItems(labels, 0) { index ->
                        lifecycleScope.launch {
                            WatchRoomPlayerLauncher.play(this@WatchRoomActivity, streams[index])
                        }
                    }
                    setNegButton("Cancel")
                    show()
                }
            }
        }
        binding.watchRoomChatSend.setOnClickListener { submitChat() }
        binding.watchRoomChatInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitChat()
                true
            } else false
        }

        handleIncoming(intent)
        applyFocus()
        lifecycleScope.launch {
            WatchRoomManager.state.collectLatest { render(it) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    private fun handleIncoming(intent: Intent) {
        val invite = TogetherLink.parse(intent.data)
            ?: TogetherLink.parse(intent.getStringExtra(EXTRA_INVITE_URL))
            ?: return
        binding.watchRoomNameInput.setText(invite.room)
        invite.server?.let { binding.watchRoomServerInput.setText(it) }
        WatchRoomManager.joinRoom(
            roomName = invite.room,
            server = invite.server ?: WatchRoomManager.loadSavedServer(),
            username = binding.watchRoomUsernameInput.text?.toString()
                ?.takeIf { it.isNotBlank() } ?: WatchRoomManager.loadDefaultUsername(),
        )
    }

    private fun joinFromInput() {
        val raw = binding.watchRoomNameInput.text?.toString()?.trim().orEmpty()
        if (raw.isBlank()) {
            snackString(getString(R.string.watch_room_join_hint))
            return
        }
        val invite = TogetherLink.parse(raw)
        val room = invite?.room ?: raw
        val server = invite?.server ?: binding.watchRoomServerInput.text?.toString().orEmpty()
        binding.watchRoomNameInput.setText(room)
        invite?.server?.let { binding.watchRoomServerInput.setText(it) }
        WatchRoomManager.joinRoom(
            roomName = room,
            server = server,
            username = binding.watchRoomUsernameInput.text?.toString().orEmpty(),
        )
    }

    private fun submitChat() {
        val text = binding.watchRoomChatInput.text?.toString()?.trim().orEmpty()
        if (text.isBlank()) return
        WatchRoomManager.sendChat(text)
        binding.watchRoomChatInput.setText("")
    }

    private fun render(state: WatchRoomState) {
        val active = state.isConnected || state.status == WatchRoomStatus.CONNECTING
        binding.watchRoomSetupCard.isVisible = !active
        binding.watchRoomActiveCard.isVisible = active
        binding.watchRoomMembersCard.isVisible = state.isConnected
        binding.watchRoomChatCard.isVisible = active
        binding.watchRoomStreamCard.isVisible = state.isConnected
        val statusColor = when (state.status) {
            WatchRoomStatus.CONNECTED -> getThemeColor(com.google.android.material.R.attr.colorOnSurface)
            WatchRoomStatus.CONNECTING -> getThemeColor(com.google.android.material.R.attr.colorOnSurface)
            WatchRoomStatus.ERROR -> android.graphics.Color.parseColor("#FF5252")
            WatchRoomStatus.DISCONNECTED -> getThemeColor(com.google.android.material.R.attr.colorSurfaceVariant)
        }
        val statusTextColor = when (state.status) {
            WatchRoomStatus.CONNECTED, WatchRoomStatus.CONNECTING ->
                getThemeColor(com.google.android.material.R.attr.colorSurface)
            WatchRoomStatus.ERROR -> android.graphics.Color.WHITE
            WatchRoomStatus.DISCONNECTED ->
                getThemeColor(com.google.android.material.R.attr.colorOnSurface)
        }
        binding.watchRoomStatus.backgroundTintList = android.content.res.ColorStateList.valueOf(statusColor)
        binding.watchRoomStatus.setTextColor(statusTextColor)
        binding.watchRoomStatus.text = when (state.status) {
            WatchRoomStatus.CONNECTED -> getString(R.string.watch_room_connected)
            WatchRoomStatus.CONNECTING -> getString(R.string.watch_room_connecting)
            WatchRoomStatus.ERROR -> getString(R.string.watch_room_error)
            WatchRoomStatus.DISCONNECTED -> getString(R.string.offline)
        }
        binding.watchRoomAllowControlButton.isVisible = state.isPresenter
        binding.watchRoomAllowControlButton.text = getString(
            if (state.allowViewerControl) R.string.watch_room_allow_control_on
            else R.string.watch_room_allow_control,
        )
        binding.watchRoomPauseButton.isVisible = WatchRoomManager.canControlPlayback()
        binding.watchRoomResumeButton.isVisible = WatchRoomManager.canControlPlayback()
        updateFocusChain(state)
        binding.watchRoomActiveName.text = state.room
        val role = if (state.isPresenter) getString(R.string.watch_room_presenter) else getString(R.string.watch_room_viewer)
        val ping = if (state.rttMs > 0) " · ${state.rttMs} ms" else ""
        binding.watchRoomActiveMeta.text = "$role$ping"
        binding.watchRoomReadyButton.text = if (state.isReady) {
            getString(R.string.watch_room_ready)
        } else {
            getString(R.string.watch_room_not_ready)
        }
        val stream = state.sharedStream
        binding.watchRoomSharedTitle.text = stream?.let {
            listOf(it.mediaTitle, it.episodeLabel).filter { it.isNotBlank() }.joinToString(" - ")
        } ?: getString(R.string.watch_room_waiting_stream)
        binding.watchRoomSharedMeta.text = stream?.let { "Shared by ${it.sharedBy ?: "room"}" }
            ?: getString(R.string.watch_room_waiting_stream_hint)
        binding.watchRoomPlaySharedButton.isEnabled = stream != null
        binding.watchRoomMembersList.removeAllViews()
        state.participants.forEach { participant ->
            val roleTag = when (participant.role) {
                TogetherRole.PRESENTER -> " (${getString(R.string.watch_room_presenter)})"
                TogetherRole.VIEWER -> " (${getString(R.string.watch_room_viewer)})"
                null -> ""
            }
            val ready = if (participant.isReady == true) " ✓" else ""
            val self = if (participant.username == state.username) " (You)" else ""
            binding.watchRoomMembersList.addView(
                TextView(this).apply {
                    text = "• ${participant.username}$self$roleTag$ready"
                    textSize = 13f
                    setTextColor(getThemeColor(android.R.attr.colorForeground))
                    setPadding(0, 6, 0, 6)
                },
            )
        }
        binding.watchRoomChatLog.text = state.messages.takeLast(30).joinToString("\n") { message ->
            if (message.isSystem) "[System] ${message.text}" else "${message.sender}: ${message.text}"
        }.ifBlank { getString(R.string.watch_room_no_messages) }
        binding.watchRoomChatLog.post {
            val layout = binding.watchRoomChatLog.layout ?: return@post
            val scrollAmount = layout.height - binding.watchRoomChatLog.height +
                binding.watchRoomChatLog.paddingBottom
            binding.watchRoomChatLog.scrollTo(0, scrollAmount.coerceAtLeast(0))
        }
    }

    private fun getThemeColor(attr: Int): Int {
        val typed = obtainStyledAttributes(intArrayOf(attr))
        val color = typed.getColor(0, android.graphics.Color.WHITE)
        typed.recycle()
        return color
    }

    private fun updateFocusChain(state: WatchRoomState) {
        val active = state.isConnected || state.status == WatchRoomStatus.CONNECTING
        val controlsVisible = active && WatchRoomManager.canControlPlayback()
        val allowVisible = active && state.isPresenter
        val firstControl = when {
            allowVisible -> R.id.watchRoomAllowControlButton
            controlsVisible -> R.id.watchRoomPauseButton
            else -> R.id.watchRoomReadyButton
        }
        binding.watchRoomAllowControlButton.nextFocusUpId = R.id.watchRoomActiveName
        binding.watchRoomAllowControlButton.nextFocusDownId =
            if (controlsVisible) R.id.watchRoomPauseButton else R.id.watchRoomReadyButton
        binding.watchRoomPauseButton.nextFocusUpId =
            if (allowVisible) R.id.watchRoomAllowControlButton else R.id.watchRoomActiveName
        binding.watchRoomPauseButton.nextFocusDownId = R.id.watchRoomReadyButton
        binding.watchRoomPauseButton.nextFocusRightId = R.id.watchRoomResumeButton
        binding.watchRoomResumeButton.nextFocusUpId = binding.watchRoomPauseButton.nextFocusUpId
        binding.watchRoomResumeButton.nextFocusDownId = R.id.watchRoomReadyButton
        binding.watchRoomResumeButton.nextFocusLeftId = R.id.watchRoomPauseButton
        binding.watchRoomReadyButton.nextFocusUpId =
            if (controlsVisible) R.id.watchRoomResumeButton
            else if (allowVisible) R.id.watchRoomAllowControlButton
            else R.id.watchRoomActiveName
        binding.watchRoomReadyButton.nextFocusDownId = R.id.watchRoomPlaySharedButton
        binding.watchRoomPlaySharedButton.nextFocusUpId = R.id.watchRoomReadyButton
        binding.watchRoomPlaySharedButton.nextFocusDownId = R.id.watchRoomChatInput
        binding.watchRoomChatInput.nextFocusUpId = R.id.watchRoomPlaySharedButton
        binding.watchRoomChatSend.nextFocusUpId = R.id.watchRoomChatLog

        val focused = currentFocus
        if (focused != null && !focused.isVisible) {
            val targetId = if (active) firstControl else R.id.watchRoomJoinButton
            findViewById<View>(targetId).post { findViewById<View>(targetId).requestFocus() }
        }
    }

    private fun applyFocus() {
        listOf(
            binding.watchRoomBack,
            binding.watchRoomUsernameInput,
            binding.watchRoomServerInput,
            binding.watchRoomNameInput,
            binding.watchRoomRandomButton,
            binding.watchRoomCreateButton,
            binding.watchRoomJoinButton,
            binding.watchRoomAllowControlButton,
            binding.watchRoomPauseButton,
            binding.watchRoomResumeButton,
            binding.watchRoomReadyButton,
            binding.watchRoomCopyInviteButton,
            binding.watchRoomShareInviteButton,
            binding.watchRoomLeaveButton,
            binding.watchRoomPlaySharedButton,
            binding.watchRoomChatInput,
            binding.watchRoomChatSend,
        ).forEach { FocusEffectUtil.applyFocusListener(it) }
    }

    companion object {
        const val EXTRA_INVITE_URL = "invite_url"
    }
}
