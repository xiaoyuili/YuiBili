package com.yuilittle.bili

import android.app.Dialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

internal class SmsLoginView(context: Context, private val signedIn: () -> Unit) : LinearLayout(context) {
    private val main = Handler(Looper.getMainLooper())
    private val phone = input("请输入手机号", 11)
    private val code = input("短信验证码", 8)
    private val send = label("获取验证码", 14f)
    private val submit = label("登录", 16f)
    private val status = label("", 13f)
    private var dialog: Dialog? = null
    private var generation = 0
    private var busy = false
    private var sentTo = ""
    private var key = ""
    private var until = 0L
    private val tick = Runnable { update() }

    private fun label(value: String, size: Float) = TextView(context).apply {
        text = value
        textSize = size
        gravity = Gravity.CENTER
        typeface = Ds.body(true)
        setTextColor(Ds.colors.text)
    }

    private fun input(title: String, limit: Int) = EditText(context).apply {
        hint = title
        contentDescription = title
        background = null
        setSingleLine()
        inputType = InputType.TYPE_CLASS_NUMBER
        filters = arrayOf(InputFilter.LengthFilter(limit))
        isSaveEnabled = false
        textSize = 16f
        setTextColor(Ds.colors.text)
        setHintTextColor(Ds.colors.subtle)
        setPadding(0, 0, 0, 0)
    }

    init {
        orientation = VERTICAL
        background = Ds.card(context)
        setPadding(dp(16), dp(20), dp(16), dp(20))
        fun line() = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ds.card(context, Ds.colors.surfaceRaised, null, Ds.Radius.control)
            setPadding(dp(14), 0, dp(12), 0)
        }
        val number = line()
        number.addView(label("+86", 15f))
        number.addView(android.view.View(context).apply { setBackgroundColor(Ds.colors.line) }, LayoutParams(Ds.hairline(context), dp(18)).apply { marginStart = dp(12); marginEnd = dp(12) })
        number.addView(phone, LayoutParams(0, -1, 1f))
        addView(number, LayoutParams(-1, dp(54)))
        val verification = line()
        verification.addView(code, LayoutParams(0, -1, 1f))
        send.setTextColor(Ds.colors.accent)
        send.isFocusable = true
        Ds.bindPressFeedback(send)
        send.setOnClickListener { request() }
        verification.addView(send, LayoutParams(-2, -1))
        addView(verification, LayoutParams(-1, dp(54)).apply { topMargin = dp(12) })
        status.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        status.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        status.minimumHeight = dp(40)
        addView(status, LayoutParams(-1, -2))
        submit.background = Ds.pill(context, Ds.colors.accent)
        submit.setTextColor(Ds.colors.onAccent)
        submit.isFocusable = true
        Ds.bindPressFeedback(submit)
        submit.setOnClickListener { login() }
        code.imeOptions = EditorInfo.IME_ACTION_DONE
        code.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { login(); true } else false
        }
        addView(submit, LayoutParams(-1, dp(48)))
        addView(label("未注册的手机号登录时将自动注册哔哩哔哩账号", 12f).apply {
            setTextColor(Ds.colors.muted)
        }, LayoutParams(-1, -2).apply { topMargin = dp(16) })
    }

    private fun update() {
        main.removeCallbacks(tick)
        val seconds = (until - SystemClock.elapsedRealtime() + 999) / 1000
        send.isEnabled = !busy && seconds <= 0
        send.alpha = if (send.isEnabled) 1f else 0.6f
        send.text = if (seconds > 0) "${seconds}s 后重发" else "获取验证码"
        submit.isEnabled = !busy
        submit.alpha = if (busy) 0.65f else 1f
        phone.isEnabled = !busy
        code.isEnabled = !busy
        if (seconds > 0 && isShown) main.postDelayed(tick, 1000)
    }

    private fun message(text: String, pending: Boolean = false, error: Boolean = false) {
        busy = pending
        status.text = text
        status.setTextColor(if (error) Ds.colors.danger else Ds.colors.muted)
        update()
    }

    private fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
        clearFocus()
    }

    private fun request() {
        if (busy || until > SystemClock.elapsedRealtime()) return
        val number = phone.text.toString()
        if (!number.matches(Regex("1[3-9][0-9]{9}"))) return message("请输入正确的 11 位手机号", error = true)
        hideKeyboard()
        val id = ++generation
        message("正在加载安全验证…", pending = true)
        BiliLoginApi.requestChallenge { task -> main.post challenge@{
            if (id != generation) return@challenge
            if (task == null) return@challenge message("验证加载失败，请重试或扫码登录", error = true)
            dialog = runCatching { showLoginCaptcha(context, task.gt, task.challenge,
                onRefresh = { if (id == generation) { busy = false; request() } },
                onCancel = { if (id == generation) message("") },
                onVerified = verified@{ challenge, validate, seccode ->
                    if (id != generation) return@verified
                    message("正在发送短信…", pending = true)
                    BiliLoginApi.sendSms(number, task.token, challenge, validate, seccode) { result, error -> main.post sent@{
                        if (id != generation) return@sent
                        if (result == null) return@sent message(error, error = true)
                        key = result
                        sentTo = number
                        code.text.clear()
                        until = SystemClock.elapsedRealtime() + 60_000
                        message("验证码已发送，请查看短信")
                        code.requestFocus()
                    } }
                }) }.getOrElse { message("无法打开安全验证，请使用扫码登录", error = true); null }
        } }
    }

    private fun login() {
        if (busy) return
        if (key.isBlank() || sentTo != phone.text.toString()) return message("请先为当前手机号获取验证码", error = true)
        if (code.text.isBlank()) return message("请输入短信验证码", error = true)
        hideKeyboard()
        val id = ++generation
        message("正在登录…", pending = true)
        BiliLoginApi.loginSms(sentTo, key, code.text.toString()) { session, error -> main.post {
            if (id != generation) return@post
            if (session != null && BiliSessionStore.saveCookie(context, session)) signedIn()
            else message(error, error = true)
        } }
    }

    fun resumeForm() = update()

    fun pauseForm(clear: Boolean) {
        generation++
        dialog?.dismiss()
        dialog = null
        if (isShown) hideKeyboard()
        if (clear) {
            phone.text.clear()
            code.text.clear()
            key = ""
            sentTo = ""
        }
        if (busy || clear) message("")
        main.removeCallbacks(tick)
    }
}
