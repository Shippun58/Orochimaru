package ani.sanin.media.comments

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import ani.sanin.R
import ani.sanin.connections.anilist.Anilist
import ani.sanin.connections.comments.Comment
import ani.sanin.connections.trakt.TraktCommentsAPI
import ani.sanin.databinding.ItemCommentPortraitBinding
import ani.sanin.getThemeColor
import ani.sanin.loadImage
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import ani.sanin.util.FocusEffectUtil
import ani.sanin.util.Logger
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class CommentsPortraitAdapter(
    private val fragment: CommentsFragment,
    private val markwon: io.noties.markwon.Markwon,
) : ListAdapter<CommentsPortraitAdapter.FlatComment, CommentsPortraitAdapter.ViewHolder>(DiffCallback()) {

    data class FlatComment(val comment: Comment, val depth: Int)

    private val handler = Handler(Looper.getMainLooper())
    private val longPressRunnables = mutableMapOf<View, Runnable>()
    private val topLevel = mutableListOf<Comment>()
    private val replies = mutableMapOf<Int, List<Comment>>()
    private val expanded = mutableSetOf<Int>()
    private val loading = mutableSetOf<Int>()

    fun submitTopLevel(list: List<Comment>) {
        topLevel.clear()
        topLevel.addAll(list)
        rebuild()
    }

    private fun rebuild() {
        val flat = mutableListOf<FlatComment>()
        fun addNode(comment: Comment, depth: Int) {
            flat += FlatComment(comment, depth)
            if (comment.commentId !in expanded) return
            val children = replies[comment.commentId].orEmpty()
            if (children.isEmpty()) return
            val nextDepth = (depth + 1).coerceAtMost(3)
            children.forEach { addNode(it, nextDepth) }
        }
        topLevel.forEach { addNode(it, 0) }
        submitList(flat.toList())
    }

    private fun toggleReplies(comment: Comment) {
        val id = comment.commentId
        val count = comment.replyCount ?: 0
        Logger.log("REPLY_FOCUS: toggle id=$id count=$count expanded=${id in expanded}")
        if (count <= 0) return
        if (id in expanded) {
            expanded.remove(id)
            rebuild()
            return
        }
        expanded.add(id)
        if (id !in replies && id !in loading) {
            loading.add(id)
            fragment.viewLifecycleOwner.lifecycleScope.launch {
                val result = fragment.fetchReplies(comment)
                Logger.log("REPLY_FOCUS: fetched id=$id replies=${result.size}")
                replies[id] = result
                loading.remove(id)
                rebuild()
            }
        }
        rebuild()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemCommentPortraitBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onViewRecycled(holder: ViewHolder) {
        longPressRunnables.remove(holder.itemView)?.let { handler.removeCallbacks(it) }
        holder.itemView.animate().cancel()
        holder.itemView.alpha = 1f
        super.onViewRecycled(holder)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = getItem(position)
        val comment = item.comment
        val b = holder.binding
        val primary = FocusEffectUtil.getPrimaryColor(b.root.context)
        val density = b.root.resources.displayMetrics.density

        (b.pcIndicator.layoutParams as? ViewGroup.MarginLayoutParams)?.marginStart =
            (item.depth * 12 * density).toInt()

        (b.root.layoutParams as? RecyclerView.LayoutParams)?.let { lp ->
            lp.marginStart = ((if (item.depth > 0) item.depth * 12 else 8) * density).toInt()
            lp.marginEnd = (8 * density).toInt()
            lp.topMargin = ((if (item.depth > 0) 2 else 8) * density).toInt()
            lp.bottomMargin = (4 * density).toInt()
            b.root.layoutParams = lp
        }
        if (item.depth > 0) {
            b.root.setCardBackgroundColor(Color.TRANSPARENT)
            b.root.cardElevation = 0f
        } else {
            b.root.setCardBackgroundColor(
                b.root.context.getThemeColor(com.google.android.material.R.attr.colorSurfaceVariant)
            )
            b.root.cardElevation = 2f
        }

        if (comment.profilePictureUrl != null) {
            b.pcAvatar.loadImage(comment.profilePictureUrl)
        } else {
            b.pcAvatar.setImageResource(R.drawable.ic_round_add_circle_24)
        }
        b.pcName.text = if (item.depth > 0) "↳ ${comment.username}" else comment.username
        b.pcTimestamp.text = formatTimestamp(comment.timestamp)

        val parsed = parseGifCommentContent(comment.content)
        markwon.setMarkdown(b.pcText, parsed.text)
        b.pcText.maxLines = 8
        b.pcReadMore.isVisible = false
        b.pcText.post {
            val layout = b.pcText.layout
            b.pcReadMore.isVisible = layout != null && layout.lineCount >= 8 &&
                layout.getEllipsisCount(layout.lineCount - 1) > 0
        }
        var expandedText = false
        b.pcReadMore.setOnClickListener {
            expandedText = !expandedText
            b.pcText.maxLines = if (expandedText) Integer.MAX_VALUE else 8
            b.pcReadMore.text = if (expandedText) "Show less" else "Read more"
        }

        if (parsed.gifUrl != null) {
            val gifView = if (parsed.gifAbove) b.pcGifAbove else b.pcGifBelow
            b.pcGifAbove.isVisible = parsed.gifAbove
            b.pcGifBelow.isVisible = !parsed.gifAbove
            gifView.loadImage(parsed.gifUrl)
        } else {
            b.pcGifAbove.isVisible = false
            b.pcGifBelow.isVisible = false
        }

        when {
            comment.isAnikoto -> {
                b.pcSourceBadge.isVisible = true
                b.pcSourceBadge.text = "anikoto"
                b.pcSourceBadge.setTextColor(0xFF00E5FF.toInt())
            }
            comment.isTrakt -> {
                b.pcSourceBadge.isVisible = true
                b.pcSourceBadge.text = "trakt"
                b.pcSourceBadge.setTextColor(0xFFFF5252.toInt())
            }
            else -> {
                b.pcSourceBadge.isVisible = true
                b.pcSourceBadge.text = "dantotsu"
                b.pcSourceBadge.setTextColor(0xFFBB86FC.toInt())
            }
        }
        b.pcEpisodeTag.isVisible = comment.anikotoEpisode != null
        if (comment.anikotoEpisode != null) {
            b.pcEpisodeTag.text = "ep ${comment.anikotoEpisode}"
        }
        val traktTag = comment.traktTagLabel
        b.pcTag.isVisible = traktTag != null || (!comment.isTrakt && comment.tag != null)
        if (traktTag != null) {
            b.pcTag.text = traktTag
        } else if (!comment.isTrakt && comment.tag != null) {
            b.pcTag.text = comment.tag.toString()
        }

        val score = comment.upvotes - comment.downvotes
        b.pcVoteCount.text = score.toString()
        val voted = comment.userVoteType == 1 || comment.userVoteType == -1
        b.pcVoteCount.setTextColor(if (voted) primary else 0xFF888888.toInt())
        b.pcUp.setColorFilter(if (comment.userVoteType == 1) primary else 0xFF888888.toInt())
        b.pcDown.setColorFilter(if (comment.userVoteType == -1) primary else 0xFF888888.toInt())

        val replyCount = comment.replyCount ?: 0
        b.pcReplies.isVisible = replyCount > 0
        if (replyCount > 0) {
            b.pcReplies.text = if (comment.commentId in expanded) {
                "Hide replies"
            } else if (replyCount == 1) {
                "View 1 reply"
            } else {
                "View $replyCount replies"
            }
            b.pcReplies.setOnClickListener { toggleReplies(comment) }
        }
        val reactions = TraktCommentsAPI.formatReactions(comment.traktReactions)
        b.pcReactions.isVisible = reactions.isNotBlank()
        b.pcReactions.text = reactions

        b.pcEdit.isVisible = comment.userId == Anilist.userid?.toString()
        b.pcReply.setOnClickListener { fragment.startReply(comment) }
        b.pcEdit.setOnClickListener { fragment.startEdit(comment) }
        b.pcUp.setOnClickListener {
            fragment.voteComment(comment, if (comment.userVoteType == 1) 0 else 1, position)
        }
        b.pcDown.setOnClickListener {
            fragment.voteComment(comment, if (comment.userVoteType == -1) 0 else -1, position)
        }
        b.pcReport.setOnClickListener { fragment.reportComment(comment) }
        longPressRunnables.remove(b.root)?.let { handler.removeCallbacks(it) }
        b.root.animate().cancel()
        b.root.alpha = 1f
        if (comment.isTrakt || PrefManager.getVal<Boolean>(PrefName.PortraitCommentZoom)) {
            b.root.setOnLongClickListener(null)
            b.root.setOnTouchListener(null)
            b.root.setOnClickListener { fragment.openCommentDetail(comment) }
        } else {
            b.root.setOnClickListener(null)
            b.root.isClickable = true
            val openDetail = Runnable {
                longPressRunnables.remove(b.root)
                b.root.alpha = 1f
                fragment.openCommentDetail(comment)
            }
            b.root.setOnLongClickListener {
                longPressRunnables[b.root] = openDetail
                handler.postDelayed(openDetail, 5000L)
                b.root.animate().alpha(0.72f).setDuration(180).start()
                true
            }
            b.root.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_MOVE -> {
                        longPressRunnables.remove(b.root)?.let { handler.removeCallbacks(it) }
                        b.root.animate().alpha(1f).setDuration(120).start()
                    }
                }
                false
            }
        }
    }

    private fun formatTimestamp(timestamp: String): String {
        return try {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            val date = fmt.parse(timestamp) ?: return timestamp
            val diff = System.currentTimeMillis() - date.time
            val minutes = diff / 60000
            val hours = minutes / 60
            val days = hours / 24
            when {
                days > 0 -> "${days}d"
                hours > 0 -> "${hours}h"
                minutes > 0 -> "${minutes}m"
                else -> "now"
            }
        } catch (_: Exception) {
            timestamp
        }
    }

    class DiffCallback : DiffUtil.ItemCallback<FlatComment>() {
        override fun areItemsTheSame(a: FlatComment, b: FlatComment) =
            a.comment.commentId == b.comment.commentId && a.depth == b.depth

        override fun areContentsTheSame(a: FlatComment, b: FlatComment) = a == b
    }

    class ViewHolder(val binding: ItemCommentPortraitBinding) : RecyclerView.ViewHolder(binding.root)
}
