package ani.sanin.together

import android.content.Intent
import android.os.Bundle
import android.text.method.ScrollingMovementMethod
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import ani.sanin.BottomSheetDialogFragment
import ani.sanin.R
import ani.sanin.databinding.BottomSheetWatchRoomBinding
import ani.sanin.snackString
import ani.sanin.util.FocusEffectUtil
import ani.sanin.util.TvKeyboardUtil
import ani.sanin.util.customAlertDialog
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class WatchRoomSheet : BottomSheetDialogFragment() {
    private var _binding: BottomSheetWatchRoomBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = BottomSheetWatchRoomBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        WatchRoomManager.init(requireContext())
        binding.watchSheetChatLog.movementMethod = ScrollingMovementMethod()
        dialog?.window?.let { TvKeyboardUtil.retainWindowFocus(it) }
        listOf(binding.watchSheetJoinInput, binding.watchSheetChatInput).forEach { input ->
            TvKeyboardUtil.setupTvInput(input)
            input.setOnClickListener { TvKeyboardUtil.showKeyboardDelayed(it) }
        }

        binding.watchSheetQuickCreate.setOnClickListener {
            val room = WatchRoomManager.generateRandomRoomName()
            WatchRoomManager.createRoom(roomName = room)
            snackString("Created room $room")
        }
        binding.watchSheetJoinButton.setOnClickListener { joinFromInput() }
        binding.watchSheetJoinInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                joinFromInput()
                true
            } else false
        }
        binding.watchSheetFullPage.setOnClickListener {
            startActivity(Intent(requireContext(), WatchRoomActivity::class.java))
            dismiss()
        }
        binding.watchSheetAllowControlButton.setOnClickListener { WatchRoomManager.toggleViewerControl() }
        binding.watchSheetPauseButton.setOnClickListener { WatchRoomManager.pausePlayback() }
        binding.watchSheetResumeButton.setOnClickListener { WatchRoomManager.resumePlayback() }
        binding.watchSheetShareStream.setOnClickListener {
            if (!WatchRoomManager.shareCurrentPlayerStream()) {
                snackString("Open a public stream in the player first")
            }
        }
        binding.watchSheetPlayShared.setOnClickListener {
            val streams = WatchRoomManager.state.value.sharedStreams
                .ifEmpty { listOfNotNull(WatchRoomManager.state.value.sharedStream) }
            if (streams.isEmpty()) {
                snackString("No shared stream yet")
            } else if (streams.size == 1) {
                lifecycleScope.launch {
                    WatchRoomPlayerLauncher.play(requireContext(), streams.first())
                }
                dismiss()
            } else {
                val labels = streams.map { stream ->
                    listOf(stream.mediaTitle, stream.episodeLabel)
                        .filter { it.isNotBlank() }
                        .joinToString(" - ")
                        .ifBlank { "Stream" } + " (${stream.sharedBy ?: "room"})"
                }.toTypedArray()
                requireContext().customAlertDialog().apply {
                    setTitle("Choose a stream")
                    singleChoiceItems(labels, 0) { index ->
                        lifecycleScope.launch {
                            WatchRoomPlayerLauncher.play(requireContext(), streams[index])
                        }
                        dismiss()
                    }
                    setNegButton("Cancel")
                    show()
                }
            }
        }
        binding.watchSheetChatSend.setOnClickListener { submitChat() }
        binding.watchSheetChatInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitChat()
                true
            } else false
        }
        binding.watchSheetLeave.setOnClickListener { WatchRoomManager.leaveRoom() }

        listOf(
            binding.watchSheetQuickCreate,
            binding.watchSheetJoinInput,
            binding.watchSheetJoinButton,
            binding.watchSheetFullPage,
            binding.watchSheetAllowControlButton,
            binding.watchSheetPauseButton,
            binding.watchSheetResumeButton,
            binding.watchSheetShareStream,
            binding.watchSheetPlayShared,
            binding.watchSheetChatLog,
            binding.watchSheetChatInput,
            binding.watchSheetChatSend,
            binding.watchSheetLeave,
        ).forEach { FocusEffectUtil.applyFocusListener(it) }

        lifecycleScope.launch {
            WatchRoomManager.state.collectLatest { render(it) }
        }
        binding.watchSheetRoot.post {
            if (!isAdded) return@post
            val state = WatchRoomManager.state.value
            if (state.isConnected || state.status == WatchRoomStatus.CONNECTING) {
                binding.watchSheetFullPage.requestFocus()
            } else {
                binding.watchSheetQuickCreate.requestFocus()
            }
        }
    }

    private fun joinFromInput() {
        val raw = binding.watchSheetJoinInput.text?.toString()?.trim().orEmpty()
        if (raw.isBlank()) {
            snackString(getString(R.string.watch_room_join_hint))
            return
        }
        val invite = TogetherLink.parse(raw)
        WatchRoomManager.joinRoom(
            roomName = invite?.room ?: raw,
            server = invite?.server ?: WatchRoomManager.loadSavedServer(),
            username = WatchRoomManager.loadDefaultUsername(),
        )
    }

    private fun updateFocusChain(state: WatchRoomState) {
        val active = state.isConnected || state.status == WatchRoomStatus.CONNECTING
        val controlsVisible = active && WatchRoomManager.canControlPlayback()
        val allowVisible = active && state.isPresenter

        binding.watchSheetFullPage.nextFocusDownId =
            if (allowVisible) R.id.watchSheetAllowControlButton
            else if (controlsVisible) R.id.watchSheetPauseButton
            else R.id.watchSheetShareStream

        binding.watchSheetAllowControlButton.nextFocusUpId = R.id.watchSheetFullPage
        binding.watchSheetAllowControlButton.nextFocusDownId =
            if (controlsVisible) R.id.watchSheetPauseButton else R.id.watchSheetShareStream

        val controlsUp = if (allowVisible) R.id.watchSheetAllowControlButton else R.id.watchSheetFullPage
        binding.watchSheetPauseButton.nextFocusUpId = controlsUp
        binding.watchSheetPauseButton.nextFocusDownId = R.id.watchSheetShareStream
        binding.watchSheetPauseButton.nextFocusRightId = R.id.watchSheetResumeButton
        binding.watchSheetResumeButton.nextFocusUpId = controlsUp
        binding.watchSheetResumeButton.nextFocusDownId = R.id.watchSheetShareStream
        binding.watchSheetResumeButton.nextFocusLeftId = R.id.watchSheetPauseButton

        binding.watchSheetShareStream.nextFocusUpId =
            if (controlsVisible) R.id.watchSheetResumeButton
            else if (allowVisible) R.id.watchSheetAllowControlButton
            else R.id.watchSheetFullPage
        binding.watchSheetShareStream.nextFocusDownId = R.id.watchSheetPlayShared
        binding.watchSheetPlayShared.nextFocusUpId = R.id.watchSheetShareStream
        binding.watchSheetPlayShared.nextFocusDownId = R.id.watchSheetChatLog
        binding.watchSheetChatLog.nextFocusUpId = R.id.watchSheetPlayShared
        binding.watchSheetChatLog.nextFocusDownId = R.id.watchSheetChatInput
        binding.watchSheetChatInput.nextFocusUpId = R.id.watchSheetChatLog
        binding.watchSheetChatSend.nextFocusUpId = R.id.watchSheetChatLog
        binding.watchSheetLeave.nextFocusUpId = R.id.watchSheetChatSend

        val focused = dialog?.currentFocus
        if (focused != null && !focused.isVisible) {
            val target = when {
                !active -> binding.watchSheetQuickCreate
                allowVisible -> binding.watchSheetAllowControlButton
                controlsVisible -> binding.watchSheetPauseButton
                else -> binding.watchSheetFullPage
            }
            target.post { if (isAdded) target.requestFocus() }
        }
    }

    private fun submitChat() {
        val text = binding.watchSheetChatInput.text?.toString()?.trim().orEmpty()
        if (text.isBlank()) return
        WatchRoomManager.sendChat(text)
        binding.watchSheetChatInput.setText("")
    }

    private fun render(state: WatchRoomState) {
        val active = state.isConnected || state.status == WatchRoomStatus.CONNECTING
        binding.watchSheetSetup.isVisible = !active
        binding.watchSheetConnected.isVisible = active
        binding.watchSheetAllowControlButton.isVisible = active && state.isPresenter
        binding.watchSheetAllowControlButton.text = getString(
            if (state.allowViewerControl) R.string.watch_room_allow_control_on
            else R.string.watch_room_allow_control,
        )
        binding.watchSheetPlaybackControls.isVisible = active && WatchRoomManager.canControlPlayback()
        binding.watchSheetLeave.isVisible = active
        updateFocusChain(state)
        binding.watchSheetShareStream.isEnabled = WatchRoomManager.canShareCurrentStream()
        binding.watchSheetPlayShared.isEnabled = state.sharedStream != null
        binding.watchSheetStatus.text = buildString {
            append("Room: ${state.room.ifBlank { "—" }}")
            if (state.rttMs > 0) append(" · ${state.rttMs} ms")
            if (state.status == WatchRoomStatus.ERROR) state.errorMessage?.let { append(" · $it") }
        }
        val presenters = state.participants.count { it.role == TogetherRole.PRESENTER }
        binding.watchSheetMembers.text = "${state.participants.size} members · $presenters presenters"
        binding.watchSheetChatLog.text = state.messages.takeLast(30).joinToString("\n") { message ->
            if (message.isSystem) "[System] ${message.text}" else "${message.sender}: ${message.text}"
        }.ifBlank { getString(R.string.watch_room_no_messages) }
        binding.watchSheetChatLog.post {
            val layout = binding.watchSheetChatLog.layout ?: return@post
            val scrollAmount = layout.height - binding.watchSheetChatLog.height +
                binding.watchSheetChatLog.paddingBottom
            binding.watchSheetChatLog.scrollTo(0, scrollAmount.coerceAtLeast(0))
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
