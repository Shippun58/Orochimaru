package ani.sanin.together

import android.content.Intent
import android.os.Bundle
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
        binding.watchSheetShareStream.setOnClickListener {
            if (!WatchRoomManager.shareCurrentPlayerStream()) {
                snackString("Only public URLs and magnet links can be shared")
            }
        }
        binding.watchSheetPlayShared.setOnClickListener {
            val stream = WatchRoomManager.state.value.sharedStream
            if (stream == null) {
                snackString("No shared stream")
            } else {
                WatchRoomPlayerLauncher.play(requireContext(), stream)
                dismiss()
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
            binding.watchSheetShareStream,
            binding.watchSheetPlayShared,
            binding.watchSheetChatInput,
            binding.watchSheetChatSend,
            binding.watchSheetLeave,
        ).forEach { FocusEffectUtil.applyFocusListener(it) }

        lifecycleScope.launch {
            WatchRoomManager.state.collectLatest { render(it) }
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
        binding.watchSheetLeave.isVisible = active
        binding.watchSheetPlayShared.isEnabled = state.sharedStream != null
        binding.watchSheetStatus.text = buildString {
            append("Room: ${state.room.ifBlank { "—" }}")
            if (state.rttMs > 0) append(" · ${state.rttMs} ms")
            if (state.status == WatchRoomStatus.ERROR) state.errorMessage?.let { append(" · $it") }
        }
        val presenter = state.participants.filter { it.role == TogetherRole.PRESENTER }.size
        binding.watchSheetMembers.text = "${state.participants.size} members · $presenter presenters"
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
