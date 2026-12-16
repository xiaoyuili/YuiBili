package com.yuilittle.bili

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.LinearLayout.LayoutParams as Row

internal object DanmakuWordDialog {
    fun show(context: Context) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val colors = Ds.palette(darkMode = true)
        val gap = context.dp(Ds.Space.sm)
        val touch = context.dp(48)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(gap * 2, gap, gap * 2, gap)
            background = Ds.card(context, colors.surface, colors.lineSoft, Ds.Radius.dialog)
        }
        fun label(value: String, color: Int, size: Float = 14f) = TextView(context).apply {
            text = value
            setTextColor(color)
            textSize = size
            typeface = Ds.body(true)
            gravity = Gravity.CENTER_VERTICAL
        }
        fun action(value: String) = label(value, colors.accent).apply {
            gravity = Gravity.CENTER
            isFocusable = true
            setPadding(gap, 0, gap, 0)
            Ds.bindPressFeedback(this)
        }
        val title = label("弹幕屏蔽词", colors.text, 17f)
        val sync = action("从 B 站同步")
        val close = Ds.closeIcon(context, colors.muted).apply {
            contentDescription = "关闭屏蔽词管理"
            isFocusable = true
            Ds.bindPressFeedback(this)
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title, Row(0, -2, 1f))
            addView(sync, Row(-2, touch))
            addView(close, Row(touch, touch))
        })
        val input = EditText(context).apply {
            hint = "输入要屏蔽的关键词"
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE
            setTextColor(colors.text)
            setHintTextColor(colors.muted)
            textSize = 14f
            typeface = Ds.body()
            setPadding(gap, 0, gap, 0)
            filters = arrayOf(InputFilter.LengthFilter(64))
            background = Ds.card(context, colors.surfaceRaised, colors.lineSoft, Ds.Radius.control)
        }
        val add = action("添加").apply {
            background = Ds.card(context, colors.accentSoft, null, Ds.Radius.control)
        }
        root.addView(LinearLayout(context).apply {
            addView(input, Row(0, touch, 1f))
            addView(add, Row(context.dp(64), touch).apply { marginStart = gap })
        })
        val status = label("增删仅在本机生效。已删除的词不会随同步恢复。", colors.muted, 12f)
        root.addView(status, Row(-1, -2).apply { topMargin = gap; bottomMargin = gap })
        val list = ListView(context).apply { divider = null }
        val empty = label("还没有屏蔽词", colors.muted).apply { gravity = Gravity.CENTER }
        root.addView(list, Row(-1, 0, 1f))
        root.addView(empty, Row(-1, 0, 1f))
        list.emptyView = empty
        var words = DanmakuWords.read(context)
        var entries = words.local.sorted() + (words.activeCloud - words.local).sorted()
        val adapter = object : BaseAdapter() {
            fun reload() {
                words = DanmakuWords.read(context)
                entries = words.local.sorted() + (words.activeCloud - words.local).sorted()
                notifyDataSetChanged()
            }
            override fun getCount() = entries.size
            override fun getItem(position: Int) = entries[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView as? LinearLayout ?: LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = touch
                    addView(label("", colors.text), Row(0, -2, 1f))
                    addView(label("", colors.muted, 12f), Row(-2, -2))
                    addView(action("删除"), Row(-2, touch))
                }
                val word = getItem(position)
                val local = position < words.local.size
                (row.getChildAt(0) as TextView).text = word
                (row.getChildAt(1) as TextView).text = if (local) "本机" else "B 站云端"
                row.getChildAt(2).apply {
                    contentDescription = "从本机删除屏蔽词 $word"
                    setOnClickListener {
                        DanmakuWords.save(context, words.without(word))
                        reload()
                        status.text = "已从本机删除，B 站云端未修改"
                    }
                }
                return row
            }
        }
        list.adapter = adapter
        add.setOnClickListener {
            val word = input.text.toString().trim()
            when {
                word.isEmpty() -> status.text = "请先输入关键词"
                words.all.any { it.equals(word, true) } -> status.text = "已屏蔽这个关键词"
                else -> {
                    DanmakuWords.save(context, words.copy(local = words.local + word))
                    adapter.reload()
                    input.text.clear()
                    status.text = "已添加到本机，立即生效"
                    list.setSelection(entries.indexOf(word))
                }
            }
        }
        input.setOnEditorActionListener { _, id, _ -> id == EditorInfo.IME_ACTION_DONE && add.performClick() }
        var request: okhttp3.Call? = null
        sync.setOnClickListener {
            sync.isEnabled = false
            status.text = "正在读取云端关键词…"
            request = DanmakuWords.sync(context) { message ->
                sync.isEnabled = true
                status.text = message
                adapter.reload()
            }
        }
        dialog.setOnDismissListener { request?.cancel() }
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show()
        val height = minOf(context.dp(480), (context.resources.displayMetrics.heightPixels * 0.86f).toInt())
        LayoutMode.applyDialogWidth(dialog, context, maxTabletDp = 480, phoneMarginDp = 32, height = height)
    }
}
