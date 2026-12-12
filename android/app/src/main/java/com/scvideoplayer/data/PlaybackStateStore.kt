package com.scvideoplayer.data

import android.content.Context

class PlaybackStateStore(context: Context) {
    private val prefs = context.getSharedPreferences("sc_video_player_state_v2", Context.MODE_PRIVATE)

    // ---- Resumable Playback (persisted immediately across phone restarts/shutdowns) ----

    fun savePosition(
        uriKey: String,
        pathKey: String?,
        titleKey: String?,
        positionMs: Long,
        durationMs: Long,
        syncToDisk: Boolean = false
    ) {
        val effectivePos = if (durationMs > 15_000L && positionMs >= durationMs - 4_000L) 0L else positionMs.coerceAtLeast(0L)
        val editor = prefs.edit()
        if (uriKey.isNotBlank()) {
            editor.putLong("pos_u_$uriKey", effectivePos)
            if (durationMs > 0L) editor.putLong("dur_u_$uriKey", durationMs)
        }
        if (!pathKey.isNullOrBlank()) {
            editor.putLong("pos_p_$pathKey", effectivePos)
            if (durationMs > 0L) editor.putLong("dur_p_$pathKey", durationMs)
        }
        if (!titleKey.isNullOrBlank()) {
            editor.putLong("pos_t_$titleKey", effectivePos)
            if (durationMs > 0L) editor.putLong("dur_t_$titleKey", durationMs)
        }
        if (syncToDisk) editor.commit() else editor.apply()
    }

    fun getPosition(uriKey: String, pathKey: String?, titleKey: String?): Long {
        if (!isAutoResumeEnabled()) return 0L
        if (!pathKey.isNullOrBlank()) {
            val p = prefs.getLong("pos_p_$pathKey", -1L)
            if (p >= 0L) return p
        }
        if (uriKey.isNotBlank()) {
            val u = prefs.getLong("pos_u_$uriKey", -1L)
            if (u >= 0L) return u
        }
        if (!titleKey.isNullOrBlank()) {
            val t = prefs.getLong("pos_t_$titleKey", -1L)
            if (t >= 0L) return t
        }
        return 0L
    }

    fun getSavedDuration(uriKey: String, pathKey: String?, titleKey: String?): Long {
        if (!pathKey.isNullOrBlank()) {
            val p = prefs.getLong("dur_p_$pathKey", 0L)
            if (p > 0L) return p
        }
        if (uriKey.isNotBlank()) {
            val u = prefs.getLong("dur_u_$uriKey", 0L)
            if (u > 0L) return u
        }
        if (!titleKey.isNullOrBlank()) {
            val t = prefs.getLong("dur_t_$titleKey", 0L)
            if (t > 0L) return t
        }
        return 0L
    }

    fun clearResumeHistory() {
        val editor = prefs.edit()
        prefs.all.keys.forEach { k ->
            if (k.startsWith("pos_") || k.startsWith("dur_")) {
                editor.remove(k)
            }
        }
        editor.commit()
    }

    // ---- Customizable Settings ----

    fun getSeekSeconds(): Int = prefs.getInt("pref_seek_sec", 10).coerceIn(1, 300)
    fun setSeekSeconds(sec: Int) {
        prefs.edit().putInt("pref_seek_sec", sec.coerceIn(1, 300)).apply()
    }

    fun getHoldSpeed(): Float = prefs.getFloat("pref_hold_speed", 2.0f).coerceIn(1.25f, 4.0f)
    fun setHoldSpeed(speed: Float) {
        prefs.edit().putFloat("pref_hold_speed", speed.coerceIn(1.25f, 4.0f)).apply()
    }

    fun getDefaultSpeed(): Float = prefs.getFloat("pref_default_speed", 1.0f).coerceIn(0.25f, 4.0f)
    fun setDefaultSpeed(speed: Float) {
        prefs.edit().putFloat("pref_default_speed", speed.coerceIn(0.25f, 4.0f)).apply()
    }

    fun isAutoResumeEnabled(): Boolean = prefs.getBoolean("pref_auto_resume", true)
    fun setAutoResumeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("pref_auto_resume", enabled).apply()
    }

    /** 0=Auto (Smart), 1=HW (Media3), 2=HW+ (libmpv), 3=SW (libmpv) */
    fun getPreferredDecoderPref(): Int = prefs.getInt("pref_decoder_mode", 0).coerceIn(0, 3)
    fun setPreferredDecoderPref(mode: Int) {
        prefs.edit().putInt("pref_decoder_mode", mode.coerceIn(0, 3)).apply()
    }

    // ---- Subtitle Styling ----

    fun getSubScale(): Float = prefs.getFloat("sub_scale", 1.0f).coerceIn(0.5f, 2.5f)
    fun saveSubScale(scale: Float) {
        prefs.edit().putFloat("sub_scale", scale.coerceIn(0.5f, 2.5f)).apply()
    }

    fun getSubPos(): Int = prefs.getInt("sub_pos", 95).coerceIn(15, 100)
    fun saveSubPos(pos: Int) {
        prefs.edit().putInt("sub_pos", pos.coerceIn(15, 100)).apply()
    }

    fun getSubColor(): String = prefs.getString("sub_color", "#FFFFFFFF") ?: "#FFFFFFFF"
    fun saveSubColor(argbHex: String) {
        prefs.edit().putString("sub_color", argbHex).apply()
    }

    fun getSubBackColor(): String = prefs.getString("sub_back_color", "#00000000") ?: "#00000000"
    fun saveSubBackColor(argbHex: String) {
        prefs.edit().putString("sub_back_color", argbHex).apply()
    }
}
