package com.yuilittle.bili

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import okhttp3.Call

internal class SearchDiscoveryView(
    context: Context,
    private val search: (String) -> Unit
) : LinearLayout(context) {
    private var request: Call? = null
    private var previous = emptyList<String>()
    private var start = 0
    private val refresh = TextView(context).apply {
        text = "换一批"
        textSize = 13f
        typeface = Ds.body(true)
        gravity = Gravity.CENTER_VERTICAL or Gravity.END
        setTextColor(Ds.colors.accent)
        contentDescription = "刷新搜索发现"
        Ds.bindPressFeedback(this, 0.95f)
        setOnClickListener { load() }
    }
    private val entries = LinearLayout(context).apply { orientation = VERTICAL }
    private val status = TextView(context).apply {
        textSize = 13f
        setTextColor(Ds.colors.muted)
        gravity = Gravity.CENTER
        minimumHeight = dp(Ds.Space.huge)
        visibility = GONE
    }

    init {
        orientation = VERTICAL
        if (LayoutMode.isTablet) {
            background = Ds.card(context, Ds.colors.surface, Ds.colors.lineSoft, Ds.Radius.card)
            setPadding(dp(18), dp(Ds.Space.sm), dp(18), dp(Ds.Space.md))
        }
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(context).apply {
            text = "搜索发现"
            textSize = 15f
            typeface = Ds.display()
            setTextColor(Ds.colors.text)
        }, LayoutParams(0, -2, 1f))
        header.addView(refresh, LayoutParams(dp(72), dp(40)))
        addView(header, LayoutParams(-1, -2))
        addView(entries, LayoutParams(-1, -2))
        addView(status, LayoutParams(-1, -2))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (previous.isEmpty()) load()
    }

    override fun onDetachedFromWindow() {
        request?.cancel()
        request = null
        refresh.isEnabled = true
        refresh.text = "换一批"
        super.onDetachedFromWindow()
    }

    private fun load() {
        if (request != null) return
        refresh.isEnabled = false
        refresh.text = "刷新中…"
        status.visibility = GONE
        request = BiliApi.fetchSearchDiscovery { words ->
            request = null
            refresh.isEnabled = true
            if (words.isEmpty()) {
                refresh.text = "重试"
                status.text = if (previous.isEmpty()) "暂时无法加载搜索发现" else "刷新失败，已保留上一批"
                status.visibility = VISIBLE
                return@fetchSearchDiscovery
            }
            refresh.text = "换一批"
            start = if (previous.isEmpty() || words.take(10) != previous.take(10)) 0
                else (start + minOf(10, (words.size / 2).coerceAtLeast(1))) % words.size
            previous = words
            render(words)
        }
    }

    private fun render(words: List<String>) {
        entries.removeAllViews()
        val columns = 2
        val c = Ds.colors
        for (i in 0 until minOf(10, words.size) step columns) {
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            for (col in 0 until columns) {
                val params = LayoutParams(0, -2, 1f).apply { if (col > 0) leftMargin = dp(Ds.Space.md) }
                if (i + col >= words.size) {
                    row.addView(View(context), params)
                    continue
                }
                val index = (start + i + col) % words.size
                val word = words[index]
                val cell = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(44)
                    Ds.bindPressFeedback(this, 0.97f)
                    setOnClickListener { search(word) }
                }
                cell.addView(Ds.searchIcon(context, c.subtle, 1.6f), LayoutParams(dp(15), dp(15)).apply {
                    rightMargin = dp(Ds.Space.sm)
                })
                cell.addView(TextView(context).apply {
                    text = word
                    textSize = 14f
                    typeface = Ds.body()
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(c.text)
                }, LayoutParams(0, -2, 1f))
                row.addView(cell, params)
            }
            entries.addView(row, LayoutParams(-1, -2))
        }
    }
}
