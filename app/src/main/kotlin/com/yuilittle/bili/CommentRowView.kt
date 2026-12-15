package com.yuilittle.bili

import android.app.Activity
import android.text.Spannable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

internal class CommentRowView(
    private val activity: Activity,
    private val sheet: Boolean,
    private val rootTag: Boolean,
    private val openReplies: ((VideoComment) -> Unit)?,
    private val feedback: (String) -> Unit
) : LinearLayout(activity) {
    private var comment: VideoComment? = null
    private val reply = sheet && !rootTag
    private val avatar = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = Ds.circle(COLOR_COVER)
        Ds.clipRounded(this, 999)
    }
    private val avatarFrame = FrameLayout(activity).apply {
        background = Ds.pill(activity, COLOR_COVER, Ds.colors.lineSoft, Ds.hairline(activity))
        val pad = Ds.hairline(activity)
        setPadding(pad, pad, pad, pad)
        Ds.bindPressFeedback(this, 0.93f)
        setOnClickListener { openAuthor() }
    }
    private val name = TextView(activity).apply {
        textSize = if (reply) 13.5f else 14f
        typeface = Ds.body(bold = true)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        setOnClickListener { openAuthor() }
    }
    private val up = CommentSectionUi.buildCommentUpBadge(activity)
    private val rootBadge = CommentSectionUi.buildRoleTag(activity, "楼主")
    private val pinned = CommentSectionUi.buildRoleTag(activity, "置顶")
    private val meta = TextView(activity).apply {
        textSize = 11.5f
        fontFeatureSettings = "tnum"
        includeFontPadding = false
        setTextColor(Ds.colors.muted)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, activity.dp(3), 0, 0)
    }
    private val message = CommentTextView(activity, if (reply) 14f else 15f, feedback)
    private val pictures = LinearLayout(activity).apply { orientation = VERTICAL }
    private val likes = CommentSectionUi.CommentLikeButton(activity, emptyComment(), "", 1, feedback)
    private val replyLabel = TextView(activity).apply {
        textSize = 12.5f
        typeface = Ds.body(bold = true)
        setTextColor(Ds.colors.accent)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val replyLink = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(replyLabel, LayoutParams(-2, -2))
        addView(Ds.chevronRightIcon(activity, Ds.colors.accent, 1.6f), LayoutParams(activity.dp(14), activity.dp(14)))
    }
    private val floor = LinearLayout(activity).apply {
        orientation = VERTICAL
        background = Ds.card(activity, Ds.colors.surfaceRaised, radiusDp = Ds.Radius.chip)
        setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8))
        minimumHeight = activity.dp(36)
        Ds.bindPressFeedback(this, 0.985f)
        setOnClickListener { comment?.let { openReplies?.invoke(it) } }
    }
    private var pictureModels: List<CommentPicture>? = null
    private var previewModels: List<VideoComment>? = null
    private var previewOwner = -1L

    init {
        orientation = HORIZONTAL
        gravity = Gravity.TOP
        setPadding(if (sheet) activity.dp(if (rootTag) 16 else 24) else activity.dp(16),
            activity.dp(if (sheet) 13 else 15), activity.dp(16), activity.dp(if (sheet) 13 else 15))
        avatarFrame.addView(avatar, FrameLayout.LayoutParams(-1, -1))
        addView(avatarFrame, LayoutParams(activity.dp(if (reply) 30 else 36), activity.dp(if (reply) 30 else 36)).apply { topMargin = activity.dp(2) })
        val body = LinearLayout(activity).apply { orientation = VERTICAL; setPadding(activity.dp(12), 0, 0, 0) }
        val header = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val identity = LinearLayout(activity).apply { orientation = VERTICAL }
        val nameLine = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        nameLine.addView(name, LayoutParams(-2, -2, 1f))
        for (badge in listOf(up, rootBadge, pinned)) {
            nameLine.addView(badge, LayoutParams(-2, -2).apply { leftMargin = activity.dp(5) })
        }
        identity.addView(nameLine, LayoutParams(-2, -2))
        identity.addView(meta, LayoutParams(-1, -2))
        header.addView(identity, LayoutParams(0, -2, 1f))
        header.addView(likes, LayoutParams(-2, activity.dp(40)).apply { leftMargin = activity.dp(6) })
        body.addView(header, LayoutParams(-1, -2))
        body.addView(message, LayoutParams(-1, -2))
        body.addView(pictures, LayoutParams(-1, -2))
        body.addView(floor, LayoutParams(-1, -2).apply { topMargin = activity.dp(9) })
        addView(body, LayoutParams(0, -2, 1f))
    }

    fun bind(item: VideoComment, owner: Long, oid: String, type: Int, expanded: Boolean, onExpanded: (Boolean) -> Unit) {
        val different = comment?.id != item.id || comment?.content != item.content ||
            comment?.emotes != item.emotes || comment?.jumpLinks != item.jumpLinks || comment?.mentions != item.mentions
        comment = item
        name.text = item.user
        val byUp = isCommentFromUp(item, owner)
        name.setTextColor(if (byUp) COLOR_ROSE else COLOR_INK)
        avatarFrame.contentDescription = "查看${item.user}的主页"
        name.isClickable = item.userMid > 0L
        avatarFrame.isClickable = item.userMid > 0L
        AvatarVerification.bind(avatarFrame, item.userMid, item.verificationType)
        up.visibility = if (byUp) VISIBLE else GONE
        rootBadge.visibility = if (rootTag) VISIBLE else GONE
        pinned.visibility = if (item.isPinned && !reply) VISIBLE else GONE
        meta.text = buildString {
            append(CommentSectionUi.formatCommentTime(item.publishedAt))
            if (item.location.isNotBlank()) append(" · ${item.location}")
        }
        if (item.avatar.isBlank()) CoverLoader.clear(avatar) else CoverLoader.load(avatar, item.avatar + "@72w_72h_1c.webp", cropThumb = false, thumbEdge = 160)
        if (different) message.bind(item, expanded, onExpanded) else message.setExpanded(expanded, onExpanded)
        if (different) { likes.animate().cancel(); likes.scaleX = 1f; likes.scaleY = 1f }
        if (pictureModels != item.pictures) {
            clearImages(pictures)
            pictures.removeAllViews()
            pictureModels = item.pictures
            if (item.pictures.isNotEmpty()) pictures.addView(CommentSectionUi.buildPicturesRow(activity, item.pictures, feedback), LayoutParams(-1, -2))
        }
        pictures.visibility = if (item.pictures.isEmpty()) GONE else VISIBLE
        likes.bind(item, oid, type)
        val hasReplies = !sheet && openReplies != null && (item.replyCount > 0 || item.replies.isNotEmpty())
        if (hasReplies) replyLabel.text = "查看 ${maxOf(item.replyCount, item.replies.size.toLong())} 条回复"
        floor.visibility = if (hasReplies) VISIBLE else GONE
        val floorParams = floor.layoutParams as LayoutParams
        floorParams.width = if (item.replies.isEmpty()) LayoutParams.WRAP_CONTENT else LayoutParams.MATCH_PARENT
        if (!hasReplies && floor.childCount > 0) {
            floor.removeAllViews()
            previewModels = null
        }
        if (hasReplies && (previewModels != item.replies || previewOwner != owner)) {
            floor.removeAllViews()
            previewModels = item.replies
            previewOwner = owner
            item.replies.take(2).forEachIndexed { index, sub ->
                floor.addView(CommentSectionUi.buildSubCommentItem(activity, sub, owner, resources.displayMetrics.density, feedback), LayoutParams(-1, -2).apply {
                    if (index > 0) topMargin = activity.dp(5)
                })
            }
            floor.addView(replyLink, LayoutParams(-2, -2).apply {
                if (item.replies.isNotEmpty()) topMargin = activity.dp(6)
            })
        }
    }

    fun release() {
        AvatarVerification.bind(avatarFrame, null, null)
        CoverLoader.clear(avatar)
        clearImages(pictures)
        pictures.removeAllViews()
        floor.removeAllViews()
        message.release()
        likes.unbind()
        pictureModels = null
        previewModels = null
        comment = null
    }

    private fun openAuthor() { comment?.takeIf { it.userMid > 0 }?.let { SpaceActivity.open(activity, it.userMid, it.user, it.avatar) } }
    private fun clearImages(view: View) {
        if (view is ImageView) CoverLoader.clear(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) clearImages(view.getChildAt(i))
    }
    private fun emptyComment() = VideoComment(0, "", "", "", 0, 0)
}

internal class CommentTextView(private val activity: Activity, textSp: Float, private val feedback: (String) -> Unit) : LinearLayout(activity) {
    private val body = TextView(activity).apply {
        textSize = textSp
        setTextColor(COLOR_INK)
        setLineSpacing(4.5f * resources.displayMetrics.density, 1f)
        setTextIsSelectable(true)
        isCursorVisible = false
        highlightColor = Ds.colors.accentSoft
        setSpannableFactory(object : Spannable.Factory() {
            override fun newSpannable(source: CharSequence?): Spannable = source as? Spannable ?: super.newSpannable(source)
        })
    }
    private val toggle = TextView(activity).apply {
        textSize = 12.5f
        typeface = Ds.body(bold = true)
        setTextColor(COLOR_ROSE)
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = activity.dp(34)
        setPadding(0, 0, activity.dp(12), 0)
        Ds.bindPressFeedback(this, 0.94f)
    }
    private var expanded = false
    private var collapsible = false
    private var onExpanded: (Boolean) -> Unit = {}

    init {
        orientation = VERTICAL
        setPadding(0, activity.dp(6), 0, 0)
        addView(body, LayoutParams(-1, -2))
        addView(toggle, LayoutParams(-2, -2))
        toggle.setOnClickListener { expanded = !expanded; onExpanded(expanded); applyState() }
        CommentSectionUi.installEmoteTapHandler(activity, body, feedback) {
            if (collapsible && !expanded) { expanded = true; onExpanded(true); applyState() }
        }
    }

    fun bind(comment: VideoComment, expanded: Boolean, changed: (Boolean) -> Unit) {
        release()
        this.expanded = expanded
        onExpanded = changed
        visibility = if (comment.content.isEmpty()) GONE else VISIBLE
        body.text = CommentSectionUi.commentSpannable(activity, comment.content, comment.emotes, jumpLinks = comment.jumpLinks, mentions = comment.mentions)
        CommentSectionUi.resolveBiliTitles(activity, body, comment.content, comment.emotes, comment.jumpLinks, comment.mentions) { body.requestLayout() }
        CommentSectionUi.attachEmoteSpans(body)
        applyState()
    }

    fun setExpanded(value: Boolean, changed: (Boolean) -> Unit) {
        onExpanded = changed
        if (expanded != value) { expanded = value; applyState() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val layout = body.layout ?: return
        val longText = layout.lineCount > 4 || (layout.lineCount == 4 &&
            (layout.getEllipsisCount(3) > 0 || layout.getLineEnd(3) < body.length()))
        if (collapsible != longText) {
            collapsible = longText
            toggle.visibility = if (longText) VISIBLE else GONE
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private fun applyState() {
        body.maxLines = if (expanded) Int.MAX_VALUE else 4
        body.ellipsize = if (expanded) null else TextUtils.TruncateAt.END
        toggle.visibility = if (collapsible) VISIBLE else GONE
        toggle.text = if (expanded) "收起" else "展开全文"
    }

    fun release() {
        body.setTag(R.id.comment_title_bind_tag, Any())
        body.clearFocus()
        body.text = ""
        collapsible = false
        onExpanded = {}
    }
}
