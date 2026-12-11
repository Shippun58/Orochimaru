package ani.sanin.media.comments
import ani.sanin.settings.AnimUtils

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context.INPUT_METHOD_SERVICE
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import androidx.appcompat.widget.PopupMenu
import androidx.core.animation.doOnEnd
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ani.sanin.R
import com.google.android.material.chip.Chip
import ani.sanin.buildMarkwon
import ani.sanin.getThemeColor
import ani.sanin.connections.anilist.Anilist
import ani.sanin.connections.comments.Comment
import ani.sanin.connections.mal.MAL
import ani.sanin.connections.LogoApi
import ani.sanin.connections.comments.AnikotoAPI
import ani.sanin.connections.comments.CommentsAPI
import ani.sanin.connections.trakt.TraktCommentsAPI
import ani.sanin.databinding.DialogEdittextBinding
import ani.sanin.media.MediaListDialogFragment
import ani.sanin.databinding.FragmentCommentsBinding
import ani.sanin.loadImage
import ani.sanin.media.MediaDetailsActivity
import ani.sanin.cloudstream.TmdbDetailsActivity
import ani.sanin.media.MediaDetailsViewModel
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import ani.sanin.snackString
import ani.sanin.util.Logger
import ani.sanin.util.TvKeyboardUtil
import ani.sanin.util.customAlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

@SuppressLint("ClickableViewAccessibility")
class CommentsFragment : Fragment() {
    lateinit var binding: FragmentCommentsBinding
    lateinit var hostActivity: androidx.fragment.app.FragmentActivity
    private var traktOnly = false
    private var traktTmdbId: Int? = null
    private var traktMediaType = "movie"
    private var traktYear: Int? = null
    private var traktSeason: Int? = null
    private var traktEpisode: Int? = null
    private var traktTotalEpisodes: Int? = null
    private var traktEpisodeOptions: List<Pair<Int, Int>> = emptyList()
    private var traktPage = 1
    private var traktHasMore = true
    private var traktLoading = false
    private var interactionState = InteractionState.NONE
    private var commentWithInteraction: Comment? = null
    private var tag: Int? = null
    private var filterTag: Int? = null
    private var mediaId: Int = -1
    var mediaName: String = ""
    var pagesLoaded = 1
    var totalPages = 1
    private var userProgress: Int? = null
    private var commentsLoaded = false
    private var isAutoFilterOn = false
    private var isSpoilerMode = false
    private var totalEpisodesOrChapters: Int? = null
    private var commentPosting = false
    private val pendingVotes = mutableSetOf<Int>()

    private var displayedComments = mutableListOf<Comment>()
    private val anikotoCommentPool = mutableListOf<Comment>()
    private val saninComments = mutableListOf<Comment>()
    private var anikotoLoadDone = false
    private var saninRevealed = false
    private var revealInProgress = false
    private lateinit var carouselAdapter: CommentsCarouselAdapter
    private lateinit var portraitAdapter: CommentsPortraitAdapter
    private lateinit var portraitSourceChip: Chip
    private lateinit var markwon: io.noties.markwon.Markwon
    private val isPortrait: Boolean
        get() = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    enum class InteractionState { NONE, EDIT, REPLY }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentCommentsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        hostActivity = requireActivity()

        val mediaId = arguments?.getInt("mediaId") ?: -1
        mediaName = arguments?.getString("mediaName") ?: "unknown"
        traktOnly = arguments?.getBoolean("traktOnly", false) == true
        if (mediaId == -1 && !traktOnly) {
            snackString("Invalid Media ID")
            return
        }
        this.mediaId = mediaId
        markwon = buildMarkwon(hostActivity, fragment = this)
        setupCommentsView()

        if (traktOnly) {
            traktTmdbId = arguments?.getInt("tmdbId", -1)?.takeIf { it > 0 }
            traktMediaType = arguments?.getString("tmdbType") ?: "movie"
            traktYear = arguments?.getInt("tmdbYear", -1)?.takeIf { it > 0 }
            traktSeason = arguments?.getInt("tmdbSeason", -1)?.takeIf { it > 0 }
            traktEpisode = arguments?.getInt("tmdbEpisode", -1)?.takeIf { it > 0 }
            traktTotalEpisodes = arguments?.getInt("tmdbEpisodes", -1)?.takeIf { it > 0 }
            val seasons = arguments?.getIntArray("tmdbSeasons") ?: IntArray(0)
            val counts = arguments?.getIntArray("tmdbEpisodeCounts") ?: IntArray(0)
            traktEpisodeOptions = seasons.indices.flatMap { i ->
                val season = seasons[i]
                val count = counts.getOrNull(i) ?: 0
                (1..count).map { season to it }
            }
            arguments?.getString("posterUrl")?.let { binding.commentsPoster.loadImage(it) }
            binding.commentsLogo.setImageDrawable(null)
            binding.commentsTitle.visibility = View.GONE
            val logoUrl = arguments?.getString("logoUrl")
            if (logoUrl.isNullOrBlank()) {
                binding.commentsLogo.visibility = View.GONE
                binding.commentsLogoart?.visibility = View.GONE
                binding.commentsTitle.visibility = View.VISIBLE
                binding.commentsTitle.text = mediaName
            } else {
                binding.commentsLogo.visibility = View.VISIBLE
                binding.commentsLogo.loadImage(logoUrl)
                binding.commentsLogoart?.setImageDrawable(null)
                binding.commentsLogoart?.visibility = View.GONE
            }
            userProgress = arguments?.getInt("userProgress", 0)?.takeIf { it > 0 }
            totalEpisodesOrChapters = traktTotalEpisodes
            updateCurrentProgressButton()
            updateListEditorText(arguments?.getString("userStatus"))
            binding.commentsListEditor.visibility = View.VISIBLE
            binding.commentsListEditor.setOnClickListener {
                (hostActivity as? TmdbDetailsActivity)?.openListEditorForComments()
                    ?: snackString("List editing is not available")
            }
            binding.commentMessageContainer.visibility = View.GONE
            setupInputListeners()
            lifecycleScope.launch { loadAndDisplayComments() }
            return
        }

        binding.commentUserAvatar.loadImage(Anilist.avatar)
        val markwonEditor = io.noties.markwon.editor.MarkwonEditor.create(markwon)
        binding.commentInput.addTextChangedListener(
            io.noties.markwon.editor.MarkwonEditorTextWatcher.withProcess(markwonEditor)
        )

        val isOfflineOrLocal = !ani.sanin.isOnline(hostActivity)

        val model: MediaDetailsViewModel by activityViewModels()
        model.getMedia().observe(viewLifecycleOwner) { newMedia ->
            if (newMedia != null && newMedia.id != 0) {
                binding.commentsPoster.loadImage(newMedia.cover)
                binding.commentsLogo.setImageDrawable(null)
                binding.commentsTitle.visibility = View.GONE

                lifecycleScope.launch {
                    val logoUrl = LogoApi.getLogoUrl(newMedia.id)
                    if (logoUrl != null) {
                        binding.commentsLogo.visibility = View.VISIBLE
                        binding.commentsTitle.visibility = View.GONE
                        binding.commentsLogo.loadImage(logoUrl)
                    } else {
                        binding.commentsLogo.visibility = View.GONE
                        binding.commentsTitle.visibility = View.VISIBLE
                        binding.commentsTitle.text = newMedia.userPreferredName ?: newMedia.name
                    }
                }

                userProgress = newMedia.userProgress
                totalEpisodesOrChapters = newMedia.anime?.totalEpisodes
                updateCurrentProgressButton()

                updateListEditorText(newMedia.userStatus)
                setupListEditor()

                if (!commentsLoaded || newMedia.id != this.mediaId) {
                    this.mediaId = newMedia.id
                    commentsLoaded = true

                    if (isOfflineOrLocal) {
                        binding.commentsOfflineText.visibility = View.VISIBLE
                        binding.commentsList.visibility = View.GONE
                        binding.commentCurrentProgress.visibility = View.GONE
                        binding.commentMessageContainer.visibility = View.GONE
                        binding.commentsProgressBar.visibility = View.GONE
                    } else {
                        binding.commentsProgressBar.visibility = View.VISIBLE
                        binding.commentsList.visibility = View.GONE
                        Logger.log("Comments: starting load media=$mediaId (offline=false)")
                        lifecycleScope.launch {
                            val commentId = arguments?.getInt("commentId")
                            if (commentId != null && commentId > 0) {
                                loadSingleComment(commentId)
                            } else {
                                loadAndDisplayComments()
                            }
                        }
                    }
                    if (CommentsAPI.authToken == null) {
                        binding.commentMessageContainer.visibility = View.GONE
                    }
                }
            }
        }

        setupInputListeners()
        updateCurrentProgressButton()
    }

    private fun updateListEditorText(userStatus: String?) {
        val statuses: Array<String> = resources.getStringArray(R.array.status)
        val statusStrings = resources.getStringArray(R.array.status_anime)
        val userStatusText =
            if (userStatus != null) statusStrings[statuses.indexOf(userStatus).coerceAtLeast(0)] else null
        if (userStatusText != null) {
            binding.commentsListEditor.text = userStatusText
        } else {
            binding.commentsListEditor.setText(R.string.add_list)
        }
    }

    private fun setupListEditor() {
        binding.commentsListEditor.setOnClickListener {
            val rescueMode: Boolean = PrefManager.getVal(PrefName.RescueMode)
            val fm = requireActivity().supportFragmentManager
            if (fm.findFragmentByTag("dialog") == null) {
                if (rescueMode) {
                    if (MAL.token != null) {
                        MediaListDialogFragment().show(fm, "dialog")
                    } else snackString("Please login to MAL")
                } else if (Anilist.userid != null) {
                    MediaListDialogFragment().show(fm, "dialog")
                } else snackString("Please login to AniList")
            }
        }
        binding.commentsListEditor.setOnLongClickListener {
            PrefManager.setCustomVal("${mediaId}_progressDialog", true)
            snackString(getString(R.string.auto_update_reset))
            true
        }
    }

    private fun setupCommentsView() {
        carouselAdapter = CommentsCarouselAdapter(this, markwon)
        portraitAdapter = CommentsPortraitAdapter(this, markwon)
        if (!isPortrait) {
            setupCarousel()
            return
        }

        val density = resources.displayMetrics.density
        binding.commentsLogoart?.apply {
            maxWidth = (140 * density).toInt()
            maxHeight = (72 * density).toInt()
        }
        binding.commentsLogo?.apply {
            maxWidth = (140 * density).toInt()
            maxHeight = (56 * density).toInt()
        }

        if (traktOnly) {
            binding.commentsList.clipToPadding = false
            binding.commentsList.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            binding.commentsList.layoutManager = LinearLayoutManager(hostActivity)
            binding.commentsList.adapter = portraitAdapter
            binding.commentsList.itemAnimator = null
            binding.commentsList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                    val lm = rv.layoutManager as? LinearLayoutManager ?: return
                    if (lm.findLastVisibleItemPosition() >= portraitAdapter.itemCount - 3) {
                        revealNextBatch()
                    }
                }
            })
            return
        }

        portraitSourceChip = Chip(hostActivity).apply {
            text = CommentSourceFilter.label()
            isCheckable = false
            isClickable = true
            isFocusable = true
            chipIcon = androidx.core.content.ContextCompat.getDrawable(
                hostActivity,
                R.drawable.ic_round_filter_list_24,
            )
            chipIconSize = 16f * density
            chipStartPadding = 10f * density
            chipEndPadding = 10f * density
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = (8 * density).toInt() }
            setOnClickListener { showSourceFilterMenu(it) }
        }
        val controlsRow = binding.commentSort.parent as LinearLayout
        val sortIndex = (0 until controlsRow.childCount).firstOrNull {
            controlsRow.getChildAt(it) === binding.commentSort
        } ?: controlsRow.childCount - 1
        controlsRow.addView(portraitSourceChip, (sortIndex + 1).coerceAtMost(controlsRow.childCount))

        binding.commentsList.clipToPadding = false
        binding.commentsList.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS

        val lm = LinearLayoutManager(hostActivity)
        binding.commentsList.layoutManager = lm
        binding.commentsList.adapter = portraitAdapter
        binding.commentsList.itemAnimator = null
        binding.commentsList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (lm.findLastVisibleItemPosition() >= portraitAdapter.itemCount - 3) {
                    revealNextBatch()
                }
            }
        })
    }

    private fun activeCommentCount(): Int =
        if (isPortrait) portraitAdapter.itemCount else carouselAdapter.itemCount

    private fun submitComments(list: List<Comment>) {
        if (isPortrait) {
            portraitAdapter.submitTopLevel(list.filter { it.parentCommentId == null })
        } else {
            carouselAdapter.submitList(list)
        }
    }

    private fun refreshComment(position: Int) {
        if (isPortrait) portraitAdapter.notifyItemChanged(position)
        else carouselAdapter.notifyItemChanged(position)
    }

    private fun indexOfComment(commentId: Int): Int {
        return if (isPortrait) {
            portraitAdapter.currentList.indexOfFirst { it.comment.commentId == commentId }
        } else {
            carouselAdapter.currentList.indexOfFirst { it.commentId == commentId }
        }
    }

    private fun requestCommentFocus() {
        if (!isPortrait) {
            carouselAdapter.requestFocusedCard()
            return
        }
        binding.commentsList.post {
            binding.commentsList.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                ?: binding.commentsList.requestFocus()
        }
    }

    private fun setupCarousel() {
        carouselAdapter = CommentsCarouselAdapter(this, markwon)
        val lm = CommentsCarouselLayoutManager(hostActivity)
        binding.commentsList.layoutManager = lm
        binding.commentsList.adapter = carouselAdapter
        binding.commentsList.itemAnimator = null
        binding.commentsList.clipChildren = false
        binding.commentsList.clipToPadding = false

        binding.commentsList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    carouselAdapter.setFocusedPosition(lm.focusedPosition)
                }
            }
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                carouselAdapter.setFocusedPosition(lm.focusedPosition)
                val lastVisible = lm.findLastVisibleItemPosition()
                if (lastVisible >= carouselAdapter.itemCount - 3) {
                    revealNextBatch()
                }
            }
        })

        binding.commentsList.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) {
                if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
                    view.nextFocusRightId = R.id.commentsPoster
                }
            }
            override fun onChildViewDetachedFromWindow(view: View) {}
        })

        binding.commentsList.setOnKeyListener { v, keyCode, event ->
            if (event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (lm.focusedPosition < carouselAdapter.itemCount - 1) {
                        lm.scrollToNext()
                        carouselAdapter.setFocusedPosition(lm.focusedPosition)
                    }
                    true
                }
                android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                    if (lm.focusedPosition > 0) {
                        lm.scrollToPrevious()
                        carouselAdapter.setFocusedPosition(lm.focusedPosition)
                    }
                    true
                }
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
                        (hostActivity as? MediaDetailsActivity)?.let {
                            it.showNavPills()
                            it.focusNavPillForSelectedTab()
                        }
                    }
                    true
                }
                android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> {
                    val pos = lm.focusedPosition
                    if (pos in 0 until carouselAdapter.itemCount) {
                        carouselAdapter.currentList.getOrNull(pos)?.let { openCommentDetail(it) }
                    }
                    true
                }
                else -> false
            }
        }

        binding.commentsList.post { carouselAdapter.requestFocusedCard() }
    }

    private fun setupInputListeners() {
        binding.commentSend.setOnClickListener {
            if (CommentsAPI.isBanned) {
                snackString("You are banned from commenting :(")
                return@setOnClickListener
            }
            if (PrefManager.getVal(PrefName.FirstComment)) {
                showCommentRulesDialog()
            } else {
                showTagDialogThenProcess()
            }
        }

        binding.commentReplyToCancel.setOnClickListener {
            resetOldState()
        }

        binding.commentSpoiler.setOnClickListener {
            isSpoilerMode = !isSpoilerMode
            binding.commentSpoiler.alpha = if (isSpoilerMode) 1f else 0.5f
            binding.commentSpoiler.setImageResource(
                if (isSpoilerMode) R.drawable.format_spoiler_24
                else R.drawable.ic_round_remove_red_eye_24
            )
        }

        binding.commentGif.setOnClickListener {
            val gifPicker = GifPickerBottomDialog.newInstance()
            gifPicker.setOnGifSelectedListener { gifUrl ->
                val currentText = binding.commentInput.text.toString()
                val gifMarkdown = "![gif]($gifUrl)"
                val newText = if (currentText.isEmpty()) gifMarkdown else "$currentText\n$gifMarkdown"
                binding.commentInput.setText(newText)
                binding.commentInput.setSelection(newText.length)
            }
            gifPicker.show(childFragmentManager, "gifPicker")
        }

        binding.commentLabel.setOnClickListener {
            val previousTag = tag
            hostActivity.customAlertDialog().apply {
                val customView = DialogEdittextBinding.inflate(layoutInflater)
                setTitle("Enter a chapter/episode number tag")
                setCustomView(customView.root)
                setPosButton("OK") {
                    val text = customView.dialogEditText.text.toString()
                    tag = text.toIntOrNull()
                    if (tag == null) {
                        binding.commentLabel.setImageResource(R.drawable.ic_label_off_24)
                    } else {
                        binding.commentLabel.setImageResource(R.drawable.ic_label_24)
                    }
                }
                setNeutralButton("Clear") {
                    tag = null
                    binding.commentLabel.setImageResource(R.drawable.ic_label_off_24)
                }
                setNegButton("Cancel") {
                    tag = previousTag
                    binding.commentLabel.setImageResource(
                        if (previousTag == null) R.drawable.ic_label_off_24 else R.drawable.ic_label_24
                    )
                }
                show()
            }
        }

        binding.commentSort.setOnClickListener { showSortMenu(it) }

        binding.openRules.setOnClickListener {
            hostActivity.customAlertDialog().apply {
                setTitle("Commenting Rules")
                setMessage(
                    "BREAK ANY RULE = YOU'RE GONE\n\n" +
                            "1. NO RACISM, DISCRIMINATION, OR HATE SPEECH\n" +
                            "2. NO SPAMMING OR SELF-PROMOTION\n" +
                            "3. ABSOLUTELY NO NSFW CONTENT\n" +
                            "4. ENGLISH ONLY - NO EXCEPTIONS\n" +
                            "5. NO IMPERSONATION, HARASSMENT, OR ABUSE\n" +
                            "6. NO ILLEGAL CONTENT OR EXTREME DISRESPECT TOWARDS ANY FANDOM\n" +
                            "7. DO NOT REQUEST OR SHARE REPOSITORIES/EXTENSIONS\n" +
                            "8. SPOILERS ALLOWED ONLY WITH SPOILER TAGS AND A WARNING\n" +
                            "9. NO SEXUALIZING OR INAPPROPRIATE COMMENTS ABOUT MINOR CHARACTERS\n" +
                            "10. IF IT'S WRONG, DON'T POST IT!\n\n"
                )
                setNegButton("I Understand") {}
                show()
            }
        }

        fun updateZoomToggle() {
            val enabled = PrefManager.getVal<Boolean>(PrefName.PortraitCommentZoom)
            binding.commentZoomToggle?.imageTintList = android.content.res.ColorStateList.valueOf(
                if (enabled) requireContext().getThemeColor(com.google.android.material.R.attr.colorPrimary)
                else 0xFF888888.toInt()
            )
        }
        updateZoomToggle()
        binding.commentZoomToggle?.setOnClickListener {
            val enabled = !PrefManager.getVal<Boolean>(PrefName.PortraitCommentZoom)
            PrefManager.setVal(PrefName.PortraitCommentZoom, enabled)
            updateZoomToggle()
            snackString(if (enabled) "Full comment view on" else "Full comment view off")
        }

        if (isPortrait) {
            ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
                val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                binding.commentMessageContainer.translationY = -keyboard.toFloat()
                insets
            }
        }

        binding.commentCurrentProgress.setOnClickListener {
            if (traktOnly && traktEpisodeOptions.isNotEmpty()) {
                val options = traktEpisodeOptions
                val items = options.map { "S${it.first}E${it.second}" }.toTypedArray()
                val current = options.indexOfFirst { it.first == traktSeason && it.second == filterTag }
                hostActivity.customAlertDialog().apply {
                    setTitle("Filter by Episode")
                    singleChoiceItems(items, current.coerceAtLeast(0)) { selected ->
                        val option = options[selected]
                        traktSeason = option.first
                        filterTag = option.second
                        isAutoFilterOn = true
                        updateCurrentProgressButton()
                        lifecycleScope.launch { loadAndDisplayComments() }
                    }
                    show()
                }
                return@setOnClickListener
            }
            val progress = userProgress ?: return@setOnClickListener
            if (progress <= 0) return@setOnClickListener
            val total = totalEpisodesOrChapters ?: progress
            val maxEp = maxOf(total, progress)

            val items = Array(maxEp) { i -> "Ep ${i + 1}" }
            val currentSelection = if (filterTag != null) filterTag!! - 1 else progress - 1
            hostActivity.customAlertDialog().apply {
                setTitle("Filter by Episode")
                singleChoiceItems(items, currentSelection) { selected ->
                    filterTag = selected + 1
                    isAutoFilterOn = true
                    updateCurrentProgressButton()
                    lifecycleScope.launch {
                        loadAndDisplayComments()
                    }
                }
                show()
            }
        }

        binding.commentClearFilter.setOnClickListener {
            filterTag = null
            isAutoFilterOn = false
            updateCurrentProgressButton()
            lifecycleScope.launch {
                loadAndDisplayComments()
            }
        }

        binding.commentInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                TvKeyboardUtil.showKeyboardDelayed(binding.commentInput)

                val targetWidth = binding.commentInputLayout.width -
                        binding.commentGif.width -
                        binding.commentSpoiler.width -
                        binding.commentLabel.width -
                        binding.commentSend.width -
                        binding.commentUserAvatar.width - 12
                val anim = ValueAnimator.ofInt(binding.commentInput.width, targetWidth)
                anim.addUpdateListener { valueAnimator ->
                    val layoutParams = binding.commentInput.layoutParams
                    layoutParams.width = valueAnimator.animatedValue as Int
                    binding.commentInput.layoutParams = layoutParams
                }
                anim.duration = if (AnimUtils.enabled(ani.sanin.settings.saving.PrefName.CommentInputAnimations)) 300 else 0
                anim.start()
                anim.doOnEnd {
                    binding.commentGif.visibility = View.VISIBLE
                    binding.commentSpoiler.visibility = View.VISIBLE
                    binding.commentLabel.visibility = View.VISIBLE
                    binding.commentSend.visibility = View.VISIBLE
                    binding.commentGif.animate().translationX(0f).setDuration(if (AnimUtils.enabled(ani.sanin.settings.saving.PrefName.CommentInputAnimations)) 300 else 0).start()
                    binding.commentSpoiler.animate().translationX(0f).setDuration(if (AnimUtils.enabled(ani.sanin.settings.saving.PrefName.CommentInputAnimations)) 300 else 0).start()
                    binding.commentLabel.animate().translationX(0f).setDuration(if (AnimUtils.enabled(ani.sanin.settings.saving.PrefName.CommentInputAnimations)) 300 else 0).start()
                    binding.commentSend.animate().translationX(0f).setDuration(if (AnimUtils.enabled(ani.sanin.settings.saving.PrefName.CommentInputAnimations)) 300 else 0).start()
                }
            }
        }
    }

    private fun showSortMenu(view: View) {
        val popup = PopupMenu(requireContext(), view)
        popup.setOnMenuItemClickListener { item ->
            val sortOrder = when (item.itemId) {
                R.id.comment_sort_newest -> "newest"
                R.id.comment_sort_oldest -> "oldest"
                R.id.comment_sort_highest_rated -> "highest_rated"
                R.id.comment_sort_lowest_rated -> "lowest_rated"
                else -> return@setOnMenuItemClickListener false
            }
            PrefManager.setVal(PrefName.CommentSortOrder, sortOrder)
            if (traktOnly) {
                lifecycleScope.launch { loadAndDisplayComments() }
                return@setOnMenuItemClickListener true
            }
            sortComments(displayedComments)
            submitComments(displayedComments)
            binding.commentsList.scrollToPosition(0)
            true
        }
        popup.inflate(R.menu.comments_sort_menu)
        popup.show()
    }

    private fun showSourceFilterMenu(view: View) {
        val density = resources.displayMetrics.density
        val container = LinearLayout(hostActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * density).toInt(), (4 * density).toInt(), (16 * density).toInt(), 0)
        }
        var suppress = false
        val checked = mutableMapOf<String, Boolean>()
        CommentSourceFilter.available.forEach { (key, label) ->
            val box = android.widget.CheckBox(hostActivity).apply {
                text = label
                isChecked = key in CommentSourceFilter.enabled()
                textSize = 14f
                setOnCheckedChangeListener { _, value ->
                    if (suppress) return@setOnCheckedChangeListener
                    checked[key] = value
                    if (checked.values.none { it }) {
                        suppress = true
                        this.isChecked = true
                        suppress = false
                        checked[key] = true
                        snackString("At least one source must stay on")
                    }
                }
            }
            checked[key] = box.isChecked
            container.addView(box)
        }
        hostActivity.customAlertDialog().apply {
            setTitle("Comment sources")
            setCustomView(container)
            setPosButton("Apply") {
                CommentSourceFilter.save(checked.filterValues { it }.keys.toSet())
                if (::portraitSourceChip.isInitialized) {
                    portraitSourceChip.text = CommentSourceFilter.label()
                }
                lifecycleScope.launch { loadAndDisplayComments() }
            }
            setNegButton("Cancel")
            show()
        }
    }

    private fun updateCurrentProgressButton() {
        if (traktOnly) {
            if (traktEpisodeOptions.isEmpty()) {
                binding.commentCurrentProgress.visibility = View.GONE
                binding.commentClearFilter.visibility = View.GONE
                return
            }
            val isFiltered = filterTag != null
            binding.commentCurrentProgress.text =
                if (isFiltered) "S${traktSeason}E$filterTag" else "Episodes"
            binding.commentCurrentProgress.visibility = View.VISIBLE
            if (isFiltered) {
                binding.commentCurrentProgress.alpha = 1f
                binding.commentCurrentProgress.setBackgroundResource(R.drawable.btn_solid_primary)
                binding.commentCurrentProgress.setTextColor(resolveColorAttr(android.R.attr.colorBackground, requireContext()))
                binding.commentClearFilter.visibility = View.VISIBLE
            } else {
                binding.commentCurrentProgress.alpha = 0.6f
                binding.commentCurrentProgress.setBackgroundResource(R.drawable.btn_transparent_round)
                binding.commentCurrentProgress.setTextColor(0xFFAAAAAA.toInt())
                binding.commentClearFilter.visibility = View.GONE
            }
            return
        }
        val progress = userProgress ?: 0
        if (progress <= 0) {
            binding.commentCurrentProgress.visibility = View.GONE
            binding.commentClearFilter.visibility = View.GONE
            return
        }
        val isFiltered = filterTag != null
        val activeFilter = filterTag ?: progress
        binding.commentCurrentProgress.text = "Ep $activeFilter"
        binding.commentCurrentProgress.visibility = View.VISIBLE

        if (isFiltered) {
            binding.commentCurrentProgress.alpha = 1f
            binding.commentCurrentProgress.setBackgroundResource(R.drawable.btn_solid_primary)
            binding.commentCurrentProgress.setTextColor(resolveColorAttr(android.R.attr.colorBackground, requireContext()))
            binding.commentClearFilter.visibility = View.VISIBLE
        } else {
            binding.commentCurrentProgress.alpha = 0.6f
            binding.commentCurrentProgress.setBackgroundResource(R.drawable.btn_transparent_round)
            binding.commentCurrentProgress.setTextColor(0xFFAAAAAA.toInt())
            binding.commentClearFilter.visibility = View.GONE
        }
    }

    private suspend fun fetchTraktPage(page: Int): List<Comment> = withContext(Dispatchers.IO) {
        TraktCommentsAPI.loadComments(
            tmdbId = traktTmdbId,
            mediaType = traktMediaType,
            title = mediaName,
            year = traktYear,
            season = traktSeason,
            episode = filterTag ?: traktEpisode,
            page = page,
            sort = PrefManager.getVal(PrefName.CommentSortOrder, "newest"),
            includeReactions = true,
        )
    }

    private fun loadMoreTrakt() {
        if (!traktOnly || !traktHasMore || traktLoading) return
        traktLoading = true
        lifecycleScope.launch {
            try {
                val nextPage = traktPage + 1
                val more = fetchTraktPage(nextPage)
                if (more.isNotEmpty()) {
                    traktPage = nextPage
                    displayedComments.addAll(more)
                    sortComments(displayedComments)
                    submitComments(displayedComments)
                }
                traktHasMore = more.size >= TraktCommentsAPI.PAGE_SIZE
            } catch (e: Exception) {
                Logger.log(Log.ERROR, "Comments: Trakt page $traktPage failed: ${e.message}")
                traktHasMore = false
            } finally {
                traktLoading = false
            }
        }
    }

    suspend fun loadAndDisplayComments() {
        binding.commentsProgressBar.visibility = View.VISIBLE
        binding.commentsList.visibility = View.GONE
        binding.commentsOfflineText.visibility = View.GONE
        displayedComments.clear()
        if (traktOnly) {
            traktPage = 1
            traktHasMore = true
            traktLoading = false
            val comments = fetchTraktPage(1)
            displayedComments.addAll(comments)
            traktHasMore = comments.size >= TraktCommentsAPI.PAGE_SIZE
            sortComments(displayedComments)
            renderComments()
            return
        }
        anikotoCommentPool.clear()
        saninComments.clear()
        anikotoLoadDone = false
        saninRevealed = false
        pagesLoaded = 1

        val sources = CommentSourceFilter.enabled()
        val hasAnikoto = CommentSourceFilter.ANIKOTO in sources
        val hasSanin = CommentSourceFilter.DANTOTSU in sources
        anikotoLoadDone = !hasAnikoto
        Logger.log("Comments: loading comments for media $mediaId sources=$sources")

        coroutineScope {
            val jobs = mutableListOf<Job>()
            if (hasAnikoto) {
                jobs += launch { loadAnikotoComments() }
            }
            if (hasSanin) {
                jobs += launch { loadProvider("Dantotsu") { loadSaninComments() } }
            }
            jobs.forEach { it.join() }
        }

        revealNextBatch()
        renderComments()
    }

    private suspend fun loadProvider(tag: String, block: suspend () -> Unit) {
        try {
            withTimeoutOrNull(PROVIDER_TIMEOUT_MS) { block() }
        } catch (e: Exception) {
            Logger.log(Log.ERROR, "Comments: $tag comments failed: ${e.message}")
        }
        renderComments()
    }

    private fun renderComments() {
        Logger.log("Comments: rendered ${displayedComments.size} comments")
        submitComments(displayedComments)
        binding.commentsProgressBar.visibility = View.GONE
        binding.commentsList.visibility = View.VISIBLE
        if (displayedComments.isNotEmpty()) requestCommentFocus()
    }

    private fun revealNextBatch() {
        if (traktOnly) {
            loadMoreTrakt()
            return
        }
        if (revealInProgress) return
        revealInProgress = true
        try {
            var added = false
            var count = 0
            while (count < REVEAL_BATCH_SIZE && anikotoCommentPool.isNotEmpty()) {
                displayedComments.add(anikotoCommentPool.removeAt(0))
                count++
                added = true
            }
            if (count < REVEAL_BATCH_SIZE && anikotoCommentPool.isEmpty() && anikotoLoadDone &&
                !saninRevealed && saninComments.isNotEmpty()
            ) {
                val batch = saninComments.take(REVEAL_BATCH_SIZE - count)
                saninComments.removeAll(batch)
                displayedComments.addAll(batch)
                added = true
                if (saninComments.isEmpty()) saninRevealed = true
            }
            if (added) {
                submitComments(displayedComments)
                binding.commentsProgressBar.visibility = View.GONE
                binding.commentsList.visibility = View.VISIBLE
                if (displayedComments.isNotEmpty()) requestCommentFocus()
            }
        } finally {
            revealInProgress = false
        }
    }

    private suspend fun loadSaninComments() {
        val effectiveFilter = getEffectiveFilter()
        val sortOrder = PrefManager.getVal(PrefName.CommentSortOrder, "newest")
        Logger.log("Comments: fetching Sanin comments media=$mediaId tag=$effectiveFilter sort=$sortOrder")
        try {
            val comments = withContext(Dispatchers.IO) {
                CommentsAPI.getCommentsForId(mediaId, page = 1, tag = effectiveFilter, sort = sortOrder)
            }
            saninComments.addAll(comments?.comments ?: emptyList())
            sortComments(saninComments)
            totalPages = comments?.totalPages ?: 1
            Logger.log("Comments: Sanin fetched ${saninComments.size} comments (totalPages=${comments?.totalPages})")
        } catch (e: Exception) {
            Logger.log(Log.ERROR, "Comments: Sanin fetch FAILED: ${e.message}")
        }
    }

    private fun sortComments(list: MutableList<Comment>) {
        val sortOrder = PrefManager.getVal(PrefName.CommentSortOrder, "newest")
        when (sortOrder) {
            "oldest" -> list.sortBy { timestampToMillis(it.timestamp) }
            "highest_rated" -> list.sortByDescending { it.upvotes - it.downvotes }
            "lowest_rated" -> list.sortBy { it.upvotes - it.downvotes }
            else -> list.sortByDescending { timestampToMillis(it.timestamp) }
        }
    }

    private suspend fun loadAnikotoComments() {
        if (mediaName.isBlank()) {
            anikotoLoadDone = true
            return
        }
        Logger.log("Comments: fetching Anikoto comments title=$mediaName progress=$userProgress")
        try {
            var startIndex = 0
            var hasMore = true
            while (hasMore) {

                while (anikotoCommentPool.size >= ANIKOTO_POOL_LOW_WATERMARK) {
                    delay(500)
                }
                var producedAny = false
                hasMore = AnikotoAPI.fetchAnikotoChunk(
                    mediaId, mediaName, userProgress, startIndex, ANIKOTO_CHUNK_EPISODES,
                    filterEpisode = getEffectiveFilter()
                ) { batch ->
                    if (batch.isNotEmpty()) producedAny = true
                    anikotoCommentPool.addAll(batch)
                    revealNextBatch()
                }
                startIndex += ANIKOTO_CHUNK_EPISODES

                if (!producedAny) delay(1_500L)
            }
        } catch (e: Exception) {
            Logger.log(Log.ERROR, "Comments: Anikoto comments failed: ${e.message}")
        } finally {
            anikotoLoadDone = true
            revealNextBatch()
        }
    }

    private suspend fun loadSingleComment(commentId: Int) {
        binding.commentsProgressBar.visibility = View.VISIBLE
        binding.commentsList.visibility = View.GONE
        displayedComments.clear()
        Logger.log("Comments: loading single comment $commentId for media $mediaId")

        val comment = withContext(Dispatchers.IO) {
            CommentsAPI.getSingleComment(commentId)
        }
        if (comment != null) displayedComments.add(comment)
        else Logger.log(Log.ERROR, "Comments: single comment $commentId NOT FOUND")

        submitComments(displayedComments)
        binding.commentsProgressBar.visibility = View.GONE
        binding.commentsList.visibility = View.VISIBLE
    }

    private fun timestampToMillis(timestamp: String): Long {
        return try {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            fmt.parse(timestamp)?.time ?: 0L
        } catch (_: Exception) { 0L }
    }

    private suspend fun ensureAnikotoAuth(): Boolean {
        if (AnikotoAPI.ensureAuth()) return true
        withContext(Dispatchers.Main) {
            snackString("Sign in to Anikoto comments in Account settings")
        }
        return false
    }

    private fun applyVoteLocally(comment: Comment, voteType: Int) {
        val previous = comment.userVoteType ?: 0
        if (previous == 1) comment.upvotes = (comment.upvotes - 1).coerceAtLeast(0)
        if (previous == -1) comment.downvotes = (comment.downvotes - 1).coerceAtLeast(0)
        if (previous == voteType) {
            // Voting the same way again removes the vote server-side.
            comment.userVoteType = 0
            return
        }
        if (voteType == 1) comment.upvotes++
        else if (voteType == -1) comment.downvotes++
        comment.userVoteType = voteType
    }

    fun voteComment(comment: Comment, voteType: Int, position: Int) {
        if (comment.isTrakt) {
            snackString("Voting is not available for Trakt comments")
            return
        }
        if (!pendingVotes.add(comment.commentId)) return
        if (comment.isAnikoto) {
            lifecycleScope.launch {
                if (!ensureAnikotoAuth()) return@launch
                // Anikoto uses 1 = upvote and 0 = downvote, and toggles when the
                // same type is sent again. The UI uses 0 to mean "clear", so a
                // cleared upvote must resend 1 (not 0, which would downvote).
                val previous = comment.userVoteType ?: 0
                val anikotoType = when {
                    voteType == 1 -> 1
                    voteType == -1 -> 0
                    previous == 1 -> 1
                    previous == -1 -> 0
                    else -> 0
                }
                val ok = withContext(Dispatchers.IO) {
                    AnikotoAPI.voteComment(comment.commentId, anikotoType)
                }
                if (ok) {
                    applyVoteLocally(comment, voteType)
                    refreshComment(position)
                } else snackString("Vote failed")
            }.invokeOnCompletion { pendingVotes.remove(comment.commentId) }
            return
        }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                CommentsAPI.vote(comment.commentId, voteType)
            }
            if (result != null) {
                applyVoteLocally(comment, voteType)
                refreshComment(position)
            } else {
                snackString("Vote failed")
            }
        }.invokeOnCompletion { pendingVotes.remove(comment.commentId) }
    }

    fun startReply(comment: Comment) {
        if (comment.isTrakt) {
            snackString("Replying is not available for Trakt comments")
            return
        }
        commentWithInteraction = comment
        binding.commentReplyToContainer.visibility = View.VISIBLE
        binding.commentReplyTo.text = "Replying to ${comment.username}"
        binding.commentInput.requestFocus()
        TvKeyboardUtil.showKeyboardDelayed(binding.commentInput)
        interactionState = InteractionState.REPLY
    }

    fun showCommentMenu(comment: Comment, position: Int) {
        hostActivity.customAlertDialog().apply {
            setTitle(comment.username)
            singleChoiceItems(arrayOf("View Full", "Copy Text", "Report")) { which ->
                when (which) {
                    0 -> openCommentDetail(comment)
                    1 -> {
                        val clipboard = requireContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("comment", comment.content))
                        snackString("Copied")
                    }
                    2 -> reportComment(comment)
                }
            }
            show()
        }
    }

    suspend fun fetchReplies(comment: Comment): List<Comment> = withContext(Dispatchers.IO) {
        if (comment.isTrakt) {
            TraktCommentsAPI.getReplies(comment.commentId)
        } else if (comment.isAnikoto) {
            AnikotoAPI.getReplies(
                comment.commentId,
                comment.anikotoEpisode ?: 0,
                mediaId,
            )
        } else {
            CommentsAPI.getRepliesFromId(comment.commentId)?.comments.orEmpty()
        }
    }

    fun startEdit(comment: Comment) {
        if (comment.isTrakt) {
            snackString("Editing is not available for Trakt comments")
            return
        }
        commentWithInteraction = comment
        interactionState = InteractionState.EDIT
        binding.commentReplyToContainer.visibility = View.GONE
        binding.commentInput.setText(comment.content)
        binding.commentInput.requestFocus()
        TvKeyboardUtil.showKeyboardDelayed(binding.commentInput)
    }

    fun reportComment(comment: Comment) {
        if (comment.isTrakt) {
            snackString("Reporting is not available for Trakt comments")
            return
        }
        if (comment.isAnikoto) {
            lifecycleScope.launch {
                if (!ensureAnikotoAuth()) return@launch
                val ok = withContext(Dispatchers.IO) {
                    AnikotoAPI.reportComment(comment.commentId, 1)
                }
                snackString(if (ok) "Reported" else "Report failed")
            }
            return
        }
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                CommentsAPI.reportComment(comment.commentId, comment.username, mediaName, comment.userId)
            }
            snackString("Reported")
        }
    }

    fun openCommentDetail(comment: Comment) {
        if (childFragmentManager.findFragmentByTag("commentZoom") != null) return
        val dialog = CommentZoomDialog()
        val bundle = Bundle().apply {
            putInt("commentId", comment.commentId)
            putString("content", comment.content)
            putString("username", comment.username)
            putString("avatarUrl", comment.profilePictureUrl)
            putString("timestamp", comment.timestamp)
            putString("tag", if (comment.isTrakt) (comment.traktTagLabel ?: comment.tag?.let { "ep $it" }) else null)
            putInt("upvotes", comment.upvotes)
            putInt("downvotes", comment.downvotes)
            putInt("userVoteType", comment.userVoteType ?: 0)
            putInt("replyCount", comment.replyCount ?: 0)
            putBoolean("isAnikoto", comment.isAnikoto)
            putBoolean("isTrakt", comment.isTrakt)
            putInt("mediaId", mediaId)
            putInt("anikotoEpisode", comment.anikotoEpisode ?: 0)
        }
        dialog.arguments = bundle
        dialog.listener = object : CommentZoomDialog.ZoomActionListener {
            override fun onReply(commentId: Int, username: String) {
                startReply(comment)
            }
            override fun onVote(commentId: Int, voteType: Int, currentVoteType: Int) {
                val idx = indexOfComment(commentId)
                if (idx >= 0) voteComment(comment, voteType, idx)
            }
        }
        dialog.show(childFragmentManager, "commentZoom")
    }

    private fun getEffectiveFilter(): Int? = when {
        filterTag != null -> filterTag
        isAutoFilterOn && userProgress != null && userProgress!! > 0 -> userProgress
        else -> null
    }

    private fun resetOldState(): InteractionState {
        val oldState = interactionState
        interactionState = InteractionState.NONE
        commentWithInteraction = null
        binding.commentReplyToContainer.visibility = View.GONE
        binding.commentInput.setText("")
        val imm = hostActivity.getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.commentInput.windowToken, 0)
        return when (oldState) {
            InteractionState.EDIT -> InteractionState.EDIT
            InteractionState.REPLY -> InteractionState.REPLY
            else -> InteractionState.NONE
        }
    }

    private fun showTagDialogThenProcess() {
        if (interactionState == InteractionState.EDIT) {
            processComment()
            return
        }
        val commentText = binding.commentInput.text.toString()
        if (commentText.isEmpty()) {
            snackString("Comment cannot be empty")
            return
        }
        processComment()
    }

    private fun processComment() {
        val commentText = binding.commentInput.text.toString()
        if (commentText.isEmpty()) {
            snackString("Comment cannot be empty")
            return
        }
        val finalText = if (isSpoilerMode) "||$commentText||" else commentText
        if (commentPosting) return
        commentPosting = true
        binding.commentSend.isEnabled = false

        lifecycleScope.launch {
            try {
                when (interactionState) {
                    InteractionState.EDIT -> handleEditComment(finalText)
                    else -> handleNewComment(finalText)
                }
            } finally {
                commentPosting = false
                binding.commentSend.isEnabled = true
                resetOldState()
            }
        }
    }

    private suspend fun handleNewComment(text: String) {
        val parent = if (interactionState == InteractionState.REPLY) commentWithInteraction else null
        val parentId = parent?.commentId
        val sources = CommentSourceFilter.enabled()
        val useAnikoto = parent?.isAnikoto == true ||
            (CommentSourceFilter.DANTOTSU !in sources && CommentSourceFilter.ANIKOTO in sources)
        val episode = parent?.anikotoEpisode ?: getEffectiveFilter() ?: userProgress ?: 1

        val posted = if (useAnikoto) {
            if (!ensureAnikotoAuth()) return
            withContext(Dispatchers.IO) {
                AnikotoAPI.addComment(mediaName, episode, text, parentId, isSpoilerMode)
            }
        } else {
            withContext(Dispatchers.IO) {
                CommentsAPI.comment(mediaId, parentId, text, tag) != null
            }
        }

        if (posted) {
            Logger.log("Comments: posted comment media=$mediaId parent=$parentId anikoto=$useAnikoto")
            val newComment = Comment(
                commentId = -(System.currentTimeMillis() % 1_000_000_000L).toInt() - 1,
                userId = (Anilist.userid ?: 0).toString(),
                mediaId = mediaId,
                parentCommentId = parentId,
                content = text,
                timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(System.currentTimeMillis()),
                deleted = false,
                tag = tag,
                upvotes = 0,
                downvotes = 0,
                userVoteType = 0,
                username = Anilist.username ?: "Unknown",
                profilePictureUrl = Anilist.avatar,
                totalVotes = 0,
                isAnikoto = useAnikoto,
                anikotoEpisode = if (useAnikoto) episode else null,
            )
            displayedComments.add(0, newComment)
            submitComments(displayedComments)
            if (!isPortrait) carouselAdapter.notifyItemInserted(0)
            snackString("Comment posted")
        } else {
            Logger.log(Log.ERROR, "Comments: FAILED to post comment media=$mediaId parent=$parentId")
            snackString("Failed to post comment")
        }
    }

    private suspend fun handleEditComment(text: String) {
        val target = commentWithInteraction ?: return
        val result = if (target.isAnikoto) {
            if (!ensureAnikotoAuth()) return
            withContext(Dispatchers.IO) {
                AnikotoAPI.editComment(target.commentId, text)
            }
        } else {
            withContext(Dispatchers.IO) {
                CommentsAPI.editComment(target.commentId, text) != null
            }
        }
        if (result) {
            Logger.log("Comments: edited comment id=${target.commentId}")
            target.content = text
            val idx = indexOfComment(target.commentId)
            if (idx >= 0) refreshComment(idx)
            snackString("Comment edited")
        } else {
            Logger.log(Log.ERROR, "Comments: FAILED to edit comment id=${target.commentId}")
            snackString("Failed to edit comment")
        }
    }

    private fun showCommentRulesDialog() {
        hostActivity.customAlertDialog().apply {
            setTitle("Welcome to Comments")
            setMessage("By commenting, you agree to follow the community rules. Be respectful, no spam, no NSFW.")
            setPosButton("Got it") {
                PrefManager.setVal(PrefName.FirstComment, false)
                showTagDialogThenProcess()
            }
            setNegButton("Cancel") { }
            show()
        }
    }

    companion object {
        private const val PROVIDER_TIMEOUT_MS = 12_000L
        private const val REVEAL_BATCH_SIZE = 15
        private const val ANIKOTO_CHUNK_EPISODES = 10
        private const val ANIKOTO_POOL_LOW_WATERMARK = 15

        fun resolveColorAttr(attr: Int, context: android.content.Context): Int {
            val typedArray = context.obtainStyledAttributes(intArrayOf(attr))
            val color = typedArray.getColor(0, 0xFFBB86FC.toInt())
            typedArray.recycle()
            return color
        }
    }
}
