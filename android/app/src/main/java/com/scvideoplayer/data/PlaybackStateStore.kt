package com.scvideoplayer.data

import android.content.Context

class PlaybackStateStore(context: Context) {
    private val prefs = context.getSharedPreferences("sc_video_player_state", Context.MODE_PRIVATE)

    fun savePosition(key: String, positionMs: Long, durationMs: Long) {
        if (key.isBlank()) return
        val effectivePos = if (durationMs > 15_000L && positionMs >= durationMs - 4_000L) 0L else positionMs
        prefs.edit().putLong("pos_$key", effectivePos.coerceAtLeast(0L)).apply()
    }

    fun getPosition(key: String): Long = prefs.getLong("pos_$key", 0L)

    fun saveSubScale(scale: Float) {
        prefs.edit().putFloat("sub_scale", scale).apply()
    }

    fun getSubScale(): Float = prefs.getFloat("sub_scale", 1.0f)

    fun saveSubPos(pos: Int) {
        prefs.edit().putInt("sub_pos", pos).apply()
    }

    fun getSubPos(): Int = prefs.getInt("sub_pos", 95)
}
