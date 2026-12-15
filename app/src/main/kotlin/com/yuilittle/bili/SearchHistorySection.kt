package com.yuilittle.bili

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

internal class SearchHistorySection(
    private val activity: Activity,
    private val onSearch: (String) -> Unit
) : LinearLayout(activity) {
    private var managing = false
    private var confirmation: Dialog? = null
    private val flow = ChipFlowLayout(activity)
    private val empty = TextView(activity).apply {
        text = "暂无搜索历史"
        textSize = 13f
        setTextColor(Ds.colors.muted)
        gravity = Gravity.CENTER
        minimumHeight = dp(Ds.Space.huge)
    }
    private val manage = action("管理") {
        managing = !managing
        refresh()
    }
    private val clear = action("清空") { confirmClear() }

    init {
        orientation = VERTICAL
        if (LayoutMode.isTablet) {
            background = Ds.card(activity, Ds.colors.surface, Ds.colors.lineSoft, Ds.Radius.card)
            setPadding(dp(18), dp(Ds.Space.sm), dp(18), dp(Ds.Space.md))
        }
        val header = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(activity).apply {
            text = "搜索历史"
            textSize = 15f
            typeface = Ds.display()
            setTextColor(Ds.colors.text)
        }, LayoutParams(0, -2, 1f))
        header.addView(manage, LayoutParams(dp(Ds.Space.huge), -1))
        header.addView(clear, LayoutParams(dp(Ds.Space.huge), -1))
        addView(header, LayoutParams(-1, dp(40)))
        addView(flow, LayoutParams(-1, -2))
        addView(empty, LayoutParams(-1, -2))
        refresh()
    }

    private fun action(title: String, click: () -> Unit) = TextView(activity).apply {
        text = title
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        textSize = 13f
        typeface = Ds.body(true)
        setTextColor(Ds.colors.muted)
        Ds.bindPressFeedback(this, 0.95f)
        setOnClickListener { click() }
    }

    fun finishManaging() {
        if (managing) {
            managing = false
            refresh()
        }
    }

    fun refresh() {
        val terms = SearchHistoryStore.load(activity)
        if (terms.isEmpty()) managing = false
        visibility = if (terms.isEmpty() && !LayoutMode.isTablet) GONE else VISIBLE
        empty.visibility = if (terms.isEmpty()) VISIBLE else GONE
        manage.visibility = if (terms.isEmpty()) GONE else VISIBLE
        clear.visibility = manage.visibility
        manage.text = if (managing) "完成" else "管理"
        manage.setTextColor(Ds.colors.accent)
        flow.removeAllViews()
        for (term in terms) flow.addView(chip(term))
    }

    private fun chip(term: String) = FrameLayout(activity).apply {
        val c = Ds.colors
        val label = TextView(activity).apply {
            text = term
            textSize = 13f
            typeface = Ds.body()
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            minimumHeight = dp(32)
            setPadding(dp(14), dp(5), dp(14), dp(5))
            background = Ds.pill(activity, if (LayoutMode.isTablet) c.surfaceRaised else c.surface, c.lineSoft)
            setTextColor(c.text)
            if (!managing) {
                Ds.bindPressFeedback(this, 0.96f)
                setOnClickListener { onSearch(term) }
            }
        }
        addView(label, FrameLayout.LayoutParams(-2, -2).apply {
            topMargin = dp(Ds.Space.sm)
            marginEnd = dp(Ds.Space.xs)
        })
        if (managing) {
            val remove = FrameLayout(activity).apply {
                contentDescription = "删除历史：$term"
                isFocusable = true
                Ds.bindPressFeedback(this, 0.9f)
                val cross = Ds.closeIcon(activity, c.onAccent, 1.6f)
                val badge = FrameLayout(activity).apply {
                    background = Ds.circle(c.accent)
                    addView(cross, FrameLayout.LayoutParams(dp(11), dp(11), Gravity.CENTER))
                }
                addView(badge, FrameLayout.LayoutParams(dp(17), dp(17), Gravity.TOP or Gravity.END))
                setOnClickListener {
                    SearchHistoryStore.remove(activity, term)
                    refresh()
                }
            }
            addView(remove, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.TOP or Gravity.END))
        }
    }

    private fun confirmClear() {
        if (confirmation != null) return
        val c = Ds.colors
        val dialog = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setCanceledOnTouchOutside(true)
            setOnDismissListener { confirmation = null }
        }
        val panel = LinearLayout(activity).apply {
            orientation = VERTICAL
            background = Ds.card(activity, c.surface, c.lineSoft, Ds.Radius.dialog)
            setPadding(dp(20), dp(20), dp(20), dp(18))
        }
        panel.addView(TextView(activity).apply {
            text = "清空搜索历史？"
            typeface = Ds.display()
            textSize = 17f
            setTextColor(c.text)
        })
        panel.addView(TextView(activity).apply {
            text = "本机的全部搜索记录将被删除，清空后无法恢复。"
            textSize = 14f
            typeface = Ds.body()
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(c.muted)
        }, LayoutParams(-1, -2).apply { topMargin = dp(Ds.Space.sm) })
        val buttons = LinearLayout(activity)
        val cancel = action("取消") { dialog.dismiss() }.apply {
            gravity = Gravity.CENTER
            setTextColor(c.text)
            background = Ds.pill(activity, c.surfaceRaised)
        }
        val confirm = action("确认清空") {
            SearchHistoryStore.clear(activity)
            refresh()
            dialog.dismiss()
        }.apply {
            gravity = Gravity.CENTER
            setTextColor(c.onAccent)
            background = Ds.pill(activity, c.accent)
        }
        buttons.addView(cancel, LayoutParams(0, dp(44), 1f))
        buttons.addView(confirm, LayoutParams(0, dp(44), 1f).apply { marginStart = dp(Ds.Space.md) })
        panel.addView(buttons, LayoutParams(-1, -2).apply { topMargin = dp(20) })
        confirmation = dialog
        dialog.setContentView(panel)
        dialog.show()
        LayoutMode.applyDialogWidth(dialog, activity, maxTabletDp = 400)
    }

    override fun onDetachedFromWindow() {
        confirmation?.dismiss()
        super.onDetachedFromWindow()
    }
}
