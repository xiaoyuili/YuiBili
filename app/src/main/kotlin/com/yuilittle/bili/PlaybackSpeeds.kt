package com.yuilittle.bili

import android.content.Context

internal class PlaybackSpeeds private constructor(val values: FloatArray, val defaultIndex: Int) {
    fun update(context: Context, index: Int, value: Float, makeDefault: Boolean): PlaybackSpeeds {
        val next = values.copyOf().apply { this[index] = value }
        val selected = if (makeDefault) index else defaultIndex
        prefs(context).edit().putFloat("speed_slot_$index", value).putInt("default_speed_slot", selected).apply()
        return PlaybackSpeeds(next, selected)
    }

    companion object {
        private val defaults = floatArrayOf(0.5f, 1f, 1.25f, 1.5f, 2f)
        private val decimal = Regex("[0-9]*[.,]?[0-9]{0,2}")
        private fun prefs(context: Context) = context.getSharedPreferences("bili_player", Context.MODE_PRIVATE)

        fun load(context: Context): PlaybackSpeeds {
            val store = prefs(context)
            val speeds = FloatArray(defaults.size) { store.getFloat("speed_slot_$it", defaults[it]) }
            return PlaybackSpeeds(speeds, store.getInt("default_speed_slot", 1))
        }

        fun error(input: String): String? {
            val number = input.replace(',', '.').toDoubleOrNull()
            return when {
                number == null || !decimal.matches(input) -> "请输入倍数，最多保留两位小数"
                number == 0.0 -> "倍数不能为 0"
                number !in 0.1..8.0 -> "倍数范围为 0.1× 至 8×"
                else -> null
            }
        }
    }
}
