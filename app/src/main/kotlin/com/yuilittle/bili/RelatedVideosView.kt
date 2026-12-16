package com.yuilittle.bili

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

internal class RelatedVideosView(context: Context) : LinearLayout(context) {
    companion object {
        const val PREF_ENABLED = "show_related_videos"
    }

    private var source = ""
    private var request: BiliRequest? = null
    private var videos = emptyList<VideoItem>()
    private var renderedWidth = 0
    private val covers = mutableListOf<ImageView>()

    init {
        orientation = VERTICAL
        visibility = GONE
    }

    fun bind(bvid: String) {
        if (source == bvid && (videos.isNotEmpty() || request != null)) return
        dispose()
        source = bvid
        videos = emptyList()
        visibility = GONE
        if (source.isBlank()) return
        request = BiliApi.fetchRelated(bvid) { items, error ->
            if (source != bvid) return@fetchRelated
            request = null
            videos = items.take(12)
            if (videos.isNotEmpty()) {
                visibility = VISIBLE
                requestLayout()
            } else if (error != null) {
                addView(TextView(context).apply {
                    text = "相关视频加载失败，点击重试"
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(Ds.colors.muted)
                    setOnClickListener { bind(bvid) }
                }, LayoutParams(-1, dp(48)))
                visibility = VISIBLE
            }
        }
    }

    private fun clearRows() {
        covers.forEach { CoverLoader.clear(it) }
        covers.clear()
        removeAllViews()
    }

    fun dispose() {
        request?.cancel()
        request = null
        source = ""
        renderedWidth = 0
        clearRows()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(widthMeasureSpec)
        if (available > 0 && available != renderedWidth && videos.isNotEmpty()) {
            renderedWidth = available
            clearRows()
            val c = Ds.colors
            addView(View(context).apply { setBackgroundColor(c.lineSoft) },
                LayoutParams(-1, Ds.hairline(context)).apply { topMargin = dp(10) })
            addView(TextView(context).apply {
                text = "相关视频"
                typeface = Ds.display(true)
                textSize = 16f
                setTextColor(c.text)
                setPadding(0, dp(14), 0, dp(4))
            }, LayoutParams(-1, -2))
            val scale = resources.configuration.fontScale.coerceAtLeast(1f)
            val dual = LayoutMode.isTablet && available >= dp(660) * scale
            val gap = dp(20)
            val cellWidth = if (dual) (available - gap) / 2 else available
            val coverWidth = minOf((cellWidth * 0.41f).toInt(), dp(if (LayoutMode.isTablet) 184 else 158))
            if (dual) {
                for (pair in videos.chunked(2)) {
                    val row = LinearLayout(context).apply { isBaselineAligned = false }
                    pair.forEachIndexed { i, video ->
                        row.addView(videoRow(video, coverWidth), LayoutParams(cellWidth, -2).apply {
                            if (i > 0) marginStart = gap
                        })
                    }
                    addView(row, LayoutParams(-1, -2))
                }
            } else videos.forEach { addView(videoRow(it, coverWidth), LayoutParams(-1, -2)) }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun videoRow(video: VideoItem, coverWidth: Int): View {
        val c = Ds.colors
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            setPadding(0, dp(8), 0, dp(8))
            isFocusable = true
            Ds.bindPressFeedback(this, 0.985f)
            setOnClickListener { VideoDetailActivity.open(context, video.bvid, video.aid, video.cid) }
        }
        val art = FrameLayout(context).apply {
            setBackgroundColor(c.cover)
            Ds.clipRounded(this, Ds.Radius.chip)
        }
        row.addView(art, LayoutParams(coverWidth, coverWidth * 9 / 16))
        val image = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        covers.add(image)
        art.addView(image, FrameLayout.LayoutParams(-1, -1))
        CoverLoader.load(image, video.cover, thumbEdge = coverWidth, priority = CoverLoader.PRIORITY_LOW, allowAnimatedGif = false)
        art.addView(TextView(context).apply {
            text = formatDuration(video.duration)
            typeface = Ds.body(true)
            textSize = 11f
            includeFontPadding = false
            setTextColor(c.onAccent)
            background = Ds.card(context, c.scrim, null, 5)
            setPadding(dp(5), dp(2), dp(5), dp(2))
        }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            marginEnd = dp(5); bottomMargin = dp(5)
        })
        val info = LinearLayout(context).apply { orientation = VERTICAL }
        row.addView(info, LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        info.addView(TextView(context).apply {
            text = video.title
            textSize = if (LayoutMode.isTablet && coverWidth >= dp(150)) 15f else 14f
            typeface = Ds.body(true)
            setTextColor(c.text)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LayoutParams(-1, -2))
        info.addView(TextView(context).apply {
            text = video.owner
            textSize = 12f
            setTextColor(c.muted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LayoutParams(-1, -2).apply { topMargin = dp(4) })
        val stats = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
        }
        fun count(icon: View, label: String, value: Long) {
            stats.addView(icon, LayoutParams(dp(15), dp(14)).apply { if (stats.childCount > 0) marginStart = dp(12) })
            stats.addView(TextView(context).apply {
                text = if (value == 0L) "0" else formatViews(value)
                contentDescription = "$label $text"
                textSize = 11.5f
                setTextColor(c.muted)
                isSingleLine = true
                includeFontPadding = false
            }, LayoutParams(-2, -2).apply { marginStart = dp(4) })
        }
        count(VideoCardUi.PlayCountIcon(context, c.muted), "播放量", video.views)
        count(VideoCardUi.DanmakuCountIcon(context, c.muted), "弹幕", video.danmakuCount)
        info.addView(stats, LayoutParams(-1, -2).apply { topMargin = dp(3) })
        return row
    }
}
