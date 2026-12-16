package com.yuilittle.bili

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

internal class PlaybackSpeedCard(context: Context) : LinearLayout(context) {
    private var speeds = PlaybackSpeeds.load(context)
    private var editor: Dialog? = null
    private val row = LinearLayout(context)

    init {
        orientation = VERTICAL
        background = Ds.card(context)
        setPadding(dp(12), dp(14), dp(12), dp(14))
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            addView(TextView(context).apply {
                text = "自定义倍数"
                textSize = 15f
                typeface = Ds.body(true)
                setTextColor(Ds.colors.text)
            })
            addView(TextView(context).apply {
                text = "高倍数可能导致性能卡顿"
                textSize = 11.5f
                gravity = Gravity.END
                setPadding(dp(6), 0, 0, 0)
                setTextColor(Ds.colors.muted)
            }, LayoutParams(0, -2, 1f))
        }
        addView(header, LayoutParams(-1, -2))
        addView(row, LayoutParams(-1, -2).apply { topMargin = dp(12) })
        render()
    }

    private fun render() {
        row.removeAllViews()
        val c = Ds.colors
        speeds.values.forEachIndexed { i, speed ->
            val selected = speeds.defaultIndex == i
            val slot = FrameLayout(context).apply {
                minimumHeight = dp(56)
                isSelected = selected
                isFocusable = true
                contentDescription = "第${i + 1}档，${speed}倍" + if (selected) "，默认" else ""
                background = if (selected) Ds.card(context, c.accentSoft, c.accent, Ds.Radius.chip, dp(1))
                    else Ds.card(context, c.surfaceRaised, null, Ds.Radius.chip)
                addView(TextView(context).apply {
                    text = "$speed×"
                    gravity = Gravity.CENTER
                    textSize = 16f
                    typeface = Ds.body(true)
                    includeFontPadding = false
                    setTextColor(if (selected) c.accent else c.text)
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        setAutoSizeTextTypeUniformWithConfiguration(11, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                    }
                    maxLines = 1
                }, FrameLayout.LayoutParams(-1, dp(28), Gravity.CENTER))
                if (selected) addView(TextView(context).apply {
                    text = "默认"
                    textSize = 9f
                    typeface = Ds.body(true)
                    includeFontPadding = false
                    setTextColor(c.onAccent)
                    setPadding(dp(5), dp(2), dp(5), dp(2))
                    background = Ds.card(context, c.accent, null, Ds.Radius.hairline).apply {
                        val r = dp(9).toFloat()
                        cornerRadii = floatArrayOf(r, r, 0f, 0f, r, r, 0f, 0f)
                    }
                }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
                Ds.bindPressFeedback(this)
                setOnClickListener { edit(i) }
            }
            row.addView(slot, LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dp(6) })
        }
    }

    private fun edit(index: Int) {
        val c = Ds.colors
        val dialog = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setOnDismissListener { editor = null }
        }
        editor = dialog
        val body = LinearLayout(context).apply {
            orientation = VERTICAL
            background = Ds.card(context, c.surface, c.lineSoft, Ds.Radius.dialog)
            setPadding(dp(20), dp(18), dp(20), dp(16))
        }
        body.addView(TextView(context).apply {
            text = "第 ${index + 1} 档倍速"
            textSize = 17f
            typeface = Ds.display(true)
            setTextColor(c.text)
        })
        val field = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine()
            gravity = Gravity.CENTER
            textSize = 22f
            setTextColor(c.text)
            background = Ds.card(context, c.surfaceRaised, c.line, Ds.Radius.control)
            setText(speeds.values[index].toString())
            setSelectAllOnFocus(true)
            contentDescription = "播放倍数"
        }
        body.addView(field, LayoutParams(-1, dp(52)).apply { topMargin = dp(14) })
        body.addView(TextView(context).apply {
            text = "0.1× 至 8×，最多两位小数"
            textSize = 12f
            setTextColor(c.muted)
        }, LayoutParams(-1, -2).apply { topMargin = dp(6) })
        fun save(makeDefault: Boolean) {
            val input = field.text.toString().trim().replace(',', '.')
            val message = PlaybackSpeeds.error(input)
            if (message != null) {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                field.selectAll()
                return
            }
            speeds = speeds.update(context, index, input.toFloat(), makeDefault)
            render()
            dialog.dismiss()
        }
        field.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { save(false); true } else false
        }
        val actions = LinearLayout(context)
        val current = index == speeds.defaultIndex
        fun button(title: String, primary: Boolean, action: () -> Unit) {
            actions.addView(TextView(context).apply {
                text = title
                textSize = 14f
                typeface = Ds.body(true)
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                isFocusable = true
                setTextColor(if (primary) c.onAccent else c.text)
                background = Ds.pill(context, if (primary) c.accent else c.surfaceRaised)
                Ds.bindPressFeedback(this)
                setOnClickListener { action() }
            }, LayoutParams(0, -2, 1f).apply { if (primary) marginStart = dp(10) })
        }
        if (current) button("取消", false) { dialog.dismiss() } else button("仅保存", false) { save(false) }
        button(if (current) "保存" else "设为默认", true) { save(true) }
        body.addView(actions, LayoutParams(-1, -2).apply { topMargin = dp(16) })
        dialog.setContentView(body)
        field.requestFocus()
        dialog.show()
        LayoutMode.applyDialogWidth(dialog, context, maxTabletDp = 360)
    }

    override fun onDetachedFromWindow() {
        editor?.dismiss()
        super.onDetachedFromWindow()
    }
}
