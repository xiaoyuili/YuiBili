package com.yuilittle.bili

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal class CreatorFans {
    private val counts = mutableMapOf<Long, Long?>()
    private val waiting = mutableMapOf<Long, MutableList<(Long?) -> Unit>>()

    fun bind(mid: Long, update: (Long?) -> Unit) {
        if (counts.containsKey(mid)) return update(counts[mid])
        val listeners = waiting.getOrPut(mid) { mutableListOf() }
        listeners.add(update)
        if (listeners.size == 1) BiliApi.fetchFans(mid) { value, _ ->
            counts[mid] = value
            waiting.remove(mid)?.forEach { it(value) }
        }
    }
}

internal class CreatorCards(
    context: Context,
    private val people: List<VideoCreator>,
    private val expanded: Boolean,
    private val fans: CreatorFans,
    private val toggle: () -> Unit
) : LinearLayout(context) {
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }
    private var columns = 0
    private val gap = dp(Ds.Space.sm)
    private val header = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(context).apply {
            text = "共同创作 · ${people.size} 人"
            typeface = Ds.body(true)
            textSize = 14f
            setTextColor(Ds.colors.text)
        }, LayoutParams(0, -2, 1f))
        addView(Ds.chevronRightIcon(context, Ds.colors.muted).apply {
            rotation = if (expanded) -90f else 90f
        }, LayoutParams(dp(20), dp(20)))
        contentDescription = if (expanded) "收起共创者列表" else "展开全部 ${people.size} 位共创者"
        isFocusable = true
        Ds.bindPressFeedback(this, 0.99f)
        setOnClickListener { toggle() }
    }

    init {
        orientation = VERTICAL
        addView(header, LayoutParams(-1, dp(48)))
        if (expanded) {
            addView(ScrollView(context).apply {
                addView(rows, FrameLayout.LayoutParams(-1, -2))
            }, LayoutParams(-1, -2))
        } else addView(rows, LayoutParams(-1, -2))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val limit = if (LayoutMode.isTablet) 5 else 2
        val count = ((available + gap) / (dp(132) + gap)).coerceIn(1, limit).coerceAtMost(people.size)
        if (count != columns) {
            columns = count
            rows.removeAllViews()
            header.visibility = if (expanded || people.size > count) VISIBLE else GONE
            rows.setPadding(0, if (header.visibility == GONE) dp(14) else 0, 0, 0)
            val visible = if (expanded) people else people.take(count)
            visible.chunked(count).forEachIndexed { index, group ->
                val row = LinearLayout(context).apply { weightSum = count.toFloat() }
                group.forEachIndexed { i, creator ->
                    row.addView(card(creator), LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = gap })
                }
                if (group.size < count) row.setPadding(0, 0, gap * (count - group.size), 0)
                if (!expanded && people.size > count) {
                    val more = TextView(context).apply {
                        text = "+${people.size - count}"
                        textSize = 14f
                        typeface = Ds.display()
                        setTextColor(Ds.colors.accent)
                        gravity = Gravity.CENTER_VERTICAL or Gravity.END
                        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(Color.TRANSPARENT, Ds.colors.surface, Ds.colors.surface))
                        contentDescription = "还有 ${people.size - count} 位共创者，点击展开"
                        isFocusable = true
                        Ds.bindPressFeedback(this)
                        setOnClickListener { toggle() }
                    }
                    val strip = FrameLayout(context).apply {
                        addView(row, FrameLayout.LayoutParams(-1, -2).apply { rightMargin = dp(36) })
                        addView(more, FrameLayout.LayoutParams(dp(56), -1, Gravity.END))
                    }
                    rows.addView(strip, LayoutParams(-1, -2))
                } else rows.addView(row, LayoutParams(-1, -2).apply { if (index > 0) topMargin = gap })
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun card(person: VideoCreator): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = Ds.card(context, Ds.colors.surfaceRaised, Ds.colors.lineSoft, Ds.Radius.control)
        setPadding(gap, gap, gap, gap)
        isFocusable = true
        Ds.bindPressFeedback(this)
        setOnClickListener {
            SpaceActivity.open(context, person.mid, person.name, person.face, person.officialType.takeIf { it >= 0 })
        }
        val avatar = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ds.circle(Ds.colors.cover)
            clipToOutline = true
        }
        val size = dp(if (LayoutMode.isTablet) 38 else 32)
        addView(avatar, LayoutParams(size, size))
        AvatarVerification.bind(avatar, person.mid, person.officialType.takeIf { it >= 0 })
        if (person.face.isNotBlank()) CoverLoader.load(avatar, person.face + "@128w_128h_1c.webp")
        val labels = LinearLayout(context).apply { orientation = VERTICAL }
        addView(labels, LayoutParams(0, -2, 1f).apply { marginStart = gap })
        labels.addView(TextView(context).apply {
            text = person.name.ifBlank { "哔哩哔哩用户" }
            textSize = 13f
            typeface = Ds.body(true)
            setTextColor(Ds.colors.text)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val follower = TextView(context).apply {
            textSize = 11f
            typeface = Ds.body()
            setTextColor(Ds.colors.muted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = person.fans?.let(::fanLabel) ?: "粉丝数加载中…"
        }
        labels.addView(follower)
        if (person.fans == null) fans.bind(person.mid) { follower.text = fanLabel(it) }
    }

    private fun fanLabel(value: Long?) = value?.let { if (it == 0L) "0 粉丝" else "${formatViews(it)} 粉丝" } ?: "粉丝数未知"
}
