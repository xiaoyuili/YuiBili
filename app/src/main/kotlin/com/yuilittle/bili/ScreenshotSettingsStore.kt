package com.yuilittle.bili

import android.content.Context

/**
 * 视频截图偏好：记住用户是否在截图中保留弹幕，跨会话生效。
 * 播放页与平板工作台共用同一份设置。
 */
internal object ScreenshotSettingsStore {

    private const val PREFS = "bili_screenshot"
    private const val KEY_KEEP_DANMAKU = "keep_danmaku"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var keepDanmaku: Boolean = false

    fun init(context: Context) {
        if (appContext != null) return
        synchronized(this) {
            if (appContext != null) return
            val ctx = context.applicationContext
            appContext = ctx
            keepDanmaku = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_KEEP_DANMAKU, false)
        }
    }

    fun keepDanmaku(): Boolean {
        appContext ?: return keepDanmaku
        return keepDanmaku
    }

    fun setKeepDanmaku(context: Context, value: Boolean) {
        init(context)
        if (keepDanmaku == value) return
        keepDanmaku = value
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()
            ?.putBoolean(KEY_KEEP_DANMAKU, value)
            ?.apply()
    }
}
