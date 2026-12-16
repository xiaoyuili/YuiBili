package com.yuilittle.bili

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.LinearLayout.LayoutParams as RowParams

internal fun followingVideoCard(activity: Activity, item: SpaceDynamic, widthPx: Int): View {
    val video = requireNotNull(item.video)
    val c = Ds.colors
    val card = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = Ds.card(activity, c.surface, c.lineSoft)
        Ds.clipRounded(this, Ds.Radius.card)
        Ds.bindPressFeedback(this, 0.985f)
        setOnClickListener { VideoDetailActivity.open(activity, video.bvid.orEmpty(), video.aid ?: 0L) }
    }
    val art = FrameLayout(activity).apply { setBackgroundColor(c.cover) }
    card.addView(art, RowParams(-1, widthPx * 9 / 16))
    val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    art.addView(image, FrameLayout.LayoutParams(-1, -1))
    video.cover?.let { CoverLoader.load(image, it, thumbEdge = widthPx, allowAnimatedGif = false) }
    val stats = LinearLayout(activity).apply {
        gravity = Gravity.BOTTOM
        isBaselineAligned = false
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0, 0xB0000000.toInt()))
        setPadding(dp(10), dp(18), dp(10), dp(8))
    }
    fun label(value: String) = TextView(activity).apply {
        text = value
        textSize = 11.5f
        includeFontPadding = false
        setTextColor(Color.WHITE)
        maxLines = 1
    }
    fun count(icon: View, value: Long?) {
        if (value == null) return
        stats.addView(icon, RowParams(activity.dp(15), activity.dp(14)).apply {
            if (stats.childCount > 0) marginStart = activity.dp(10)
            marginEnd = activity.dp(4)
        })
        stats.addView(label(BiliSpaceApi.formatNullableCount(value)), RowParams(-2, -2))
    }
    count(VideoCardUi.PlayCountIcon(activity), video.play)
    if (widthPx >= activity.dp(210) * activity.resources.configuration.fontScale)
        count(VideoCardUi.DanmakuCountIcon(activity), video.danmaku)
    stats.addView(View(activity), RowParams(0, 0, 1f))
    stats.addView(label(video.duration.orEmpty()), RowParams(-2, -2))
    art.addView(stats, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
    val pad = activity.dp(12)
    val title = TextView(activity).apply {
        text = video.title
        textSize = if (widthPx >= dp(300)) 15f else 14f
        typeface = Ds.body(true)
        setTextColor(c.text)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    val metrics = title.paint.fontMetricsInt
    card.addView(title, RowParams(-1, maxOf(title.lineHeight, metrics.bottom - metrics.top) * 2 + activity.dp(2)).apply {
        setMargins(pad, activity.dp(9), pad, 0)
    })
    val author = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
        setPadding(pad, dp(5), pad, dp(11))
        item.authorMid?.let { mid -> setOnClickListener {
            SpaceActivity.open(activity, mid, item.authorName.orEmpty(), item.authorFace.orEmpty(), item.authorVerificationType)
        } }
    }
    val avatar = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = Ds.circle(c.cover)
        Ds.clipRounded(this, 999)
    }
    item.authorFace?.let { CoverLoader.load(avatar, it, cropThumb = false, thumbEdge = 128, animate = false) }
    AvatarVerification.bind(avatar, item.authorMid, item.authorVerificationType)
    author.addView(avatar, RowParams(activity.dp(24), activity.dp(24)))
    author.addView(label(item.authorName.orEmpty()).apply {
        textSize = 12.5f
        setTextColor(c.muted)
        ellipsize = TextUtils.TruncateAt.END
    }, RowParams(0, -2, 1f).apply { marginStart = activity.dp(7); marginEnd = activity.dp(6) })
    author.addView(label(SpaceDynamicCardUi.formatDynamicTime(item.pubTs, item.pubTime, precise = true)).apply {
        setTextColor(c.subtle)
        maxWidth = widthPx - activity.dp(96)
        ellipsize = TextUtils.TruncateAt.START
    }, RowParams(-2, -2))
    card.addView(author, RowParams(-1, -2))
    return card
}
