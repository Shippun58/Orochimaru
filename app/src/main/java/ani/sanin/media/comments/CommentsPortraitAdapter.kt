package ani.sanin.media.comments

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import ani.sanin.R
import ani.sanin.connections.comments.Comment
import ani.sanin.databinding.ItemCommentPortraitBinding
import ani.sanin.loadImage
import ani.sanin.util.FocusEffectUtil
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class CommentsPortraitAdapter(
    private val fragment: CommentsFragment,
    private val markwon: io.noties.markwon.Markwon,
) : ListAdapter<Comment, CommentsPortraitAdapter.ViewHolder>(DiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemCommentPortraitBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val comment = getItem(position)
        val b = holder.binding
        val primary = FocusEffectUtil.getPrimaryColor(b.root.context)

        if (comment.profilePictureUrl != null) {
            b.pcAvatar.loadImage(comment.profilePictureUrl)
        } else {
            b.pcAvatar.setImageResource(R.drawable.ic_round_add_circle_24)
        }
        b.pcName.text = comment.username
        b.pcTimestamp.text = formatTimestamp(comment.timestamp)

        val parsed = parseGifCommentContent(comment.content)
        markwon.setMarkdown(b.pcText, parsed.text)
        b.pcText.maxLines = 8
        if (parsed.gifUrl != null) {
            val gifView = if (parsed.gifAbove) b.pcGifAbove else b.pcGifBelow
            b.pcGifAbove.visibility = if (parsed.gifAbove) View.VISIBLE else View.GONE
            b.pcGifBelow.visibility = if (parsed.gifAbove) View.GONE else View.VISIBLE
            gifView.loadImage(parsed.gifUrl)
        } else {
            b.pcGifAbove.visibility = View.GONE
            b.pcGifBelow.visibility = View.GONE
        }

        when {
            comment.isAnikoto -> {
                b.pcSourceBadge.isVisible = true
                b.pcSourceBadge.text = "anikoto"
                b.pcSourceBadge.setTextColor(0xFF00E5FF.toInt())
            }
            else -> {
                b.pcSourceBadge.isVisible = true
                b.pcSourceBadge.text = "sanin"
                b.pcSourceBadge.setTextColor(0xFFBB86FC.toInt())
            }
        }
        b.pcEpisodeTag.isVisible = comment.anikotoEpisode != null
        if (comment.anikotoEpisode != null) {
            b.pcEpisodeTag.text = "ep ${comment.anikotoEpisode}"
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
            b.pcReplies.text = if (replyCount == 1) "1 reply" else "$replyCount replies"
            b.pcReplies.setOnClickListener { fragment.openCommentDetail(comment) }
        }

        b.pcReply.setOnClickListener { fragment.startReply(comment) }
        b.pcUp.setOnClickListener {
            fragment.voteComment(comment, if (comment.userVoteType == 1) 0 else 1, position)
        }
        b.pcDown.setOnClickListener {
            fragment.voteComment(comment, if (comment.userVoteType == -1) 0 else -1, position)
        }
        b.pcReport.setOnClickListener { fragment.reportComment(comment) }
        b.root.setOnClickListener { fragment.openCommentDetail(comment) }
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

    class DiffCallback : DiffUtil.ItemCallback<Comment>() {
        override fun areItemsTheSame(a: Comment, b: Comment) = a.commentId == b.commentId
        override fun areContentsTheSame(a: Comment, b: Comment) = a == b
    }

    class ViewHolder(val binding: ItemCommentPortraitBinding) : RecyclerView.ViewHolder(binding.root)
}
