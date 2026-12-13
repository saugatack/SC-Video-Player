package com.scvideoplayer.data

import android.content.Context

class PlaybackStateStore(context: Context) {
    private val prefs = context.getSharedPreferences("sc_player_prefs_v3", Context.MODE_PRIVATE)

    // ---- Resumable Playback (persisted across phone restarts/shutdowns) ----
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

    fun saveLastPlayed(uri: String, title: String, path: String?, folder: String?) {
        prefs.edit()
            .putString("last_uri", uri)
            .putString("last_title", title)
            .putString("last_path", path ?: "")
            .putString("last_folder", folder ?: "")
            .apply()
    }

    fun getLastPlayedUri(): String? = prefs.getString("last_uri", null)
    fun getLastPlayedTitle(): String? = prefs.getString("last_title", null)
    fun getLastPlayedPath(): String? = prefs.getString("last_path", null)
    fun getLastPlayedFolder(): String? = prefs.getString("last_folder", null)

    fun clearResumeHistory() {
        val editor = prefs.edit()
        prefs.all.keys.forEach { k ->
            if (k.startsWith("pos_") || k.startsWith("dur_") || k.startsWith("last_")) {
                editor.remove(k)
            }
        }
        editor.commit()
    }

    // ---- Settings (matching Arc Player screenshots + custom controls) ----
    /** 0=Always resume, 1=Ask every time, 2=Never */
    fun getResumeMode(): Int = prefs.getInt("pref_resume_mode", 0).coerceIn(0, 2)
    fun setResumeMode(mode: Int) { prefs.edit().putInt("pref_resume_mode", mode.coerceIn(0, 2)).apply() }

    fun getSeekSeconds(): Int = prefs.getInt("pref_seek_sec", 10).coerceIn(1, 300)
    fun setSeekSeconds(sec: Int) { prefs.edit().putInt("pref_seek_sec", sec.coerceIn(1, 300)).apply() }

    fun getHoldSpeed(): Float = prefs.getFloat("pref_hold_speed", 2.0f).coerceIn(1.25f, 4.0f)
    fun setHoldSpeed(speed: Float) { prefs.edit().putFloat("pref_hold_speed", speed.coerceIn(1.25f, 4.0f)).apply() }

    fun getDefaultSpeed(): Float = prefs.getFloat("pref_default_speed", 1.0f).coerceIn(0.25f, 4.0f)
    fun setDefaultSpeed(speed: Float) { prefs.edit().putFloat("pref_default_speed", speed.coerceIn(0.25f, 4.0f)).apply() }

    fun isRememberSpeed(): Boolean = prefs.getBoolean("pref_rem_speed", false)
    fun setRememberSpeed(v: Boolean) { prefs.edit().putBoolean("pref_rem_speed", v).apply() }

    fun isRememberBrightness(): Boolean = prefs.getBoolean("pref_rem_bright", true)
    fun setRememberBrightness(v: Boolean) { prefs.edit().putBoolean("pref_rem_bright", v).apply() }
    fun getSavedBrightness(): Float = prefs.getFloat("saved_bright", -1f)
    fun saveBrightness(v: Float) { prefs.edit().putFloat("saved_bright", v).apply() }

    fun isRememberBgPlay(): Boolean = prefs.getBoolean("pref_rem_bg", false)
    fun setRememberBgPlay(v: Boolean) { prefs.edit().putBoolean("pref_rem_bg", v).apply() }
    fun getSavedBgPlay(): Boolean = prefs.getBoolean("saved_bg", false)
    fun saveBgPlay(v: Boolean) { prefs.edit().putBoolean("saved_bg", v).apply() }

    fun isRememberAspect(): Boolean = prefs.getBoolean("pref_rem_aspect", true)
    fun setRememberAspect(v: Boolean) { prefs.edit().putBoolean("pref_rem_aspect", v).apply() }
    fun getSavedAspect(): Int = prefs.getInt("saved_aspect", 0).coerceIn(0, 3)
    fun saveAspect(v: Int) { prefs.edit().putInt("saved_aspect", v.coerceIn(0, 3)).apply() }

    /** 0=Auto rotate (Sensor), 1=Landscape, 2=Portrait */
    fun getDefaultOrientation(): Int = prefs.getInt("pref_orientation", 0).coerceIn(0, 2)
    fun setDefaultOrientation(v: Int) { prefs.edit().putInt("pref_orientation", v.coerceIn(0, 2)).apply() }

    fun isAutoplayNext(): Boolean = prefs.getBoolean("pref_autoplay_next", true)
    fun setAutoplayNext(v: Boolean) { prefs.edit().putBoolean("pref_autoplay_next", v).apply() }

    fun isAutoPip(): Boolean = prefs.getBoolean("pref_auto_pip", false)
    fun setAutoPip(v: Boolean) { prefs.edit().putBoolean("pref_auto_pip", v).apply() }

    fun isShowClockBattery(): Boolean = prefs.getBoolean("pref_clock_batt", false)
    fun setShowClockBattery(v: Boolean) { prefs.edit().putBoolean("pref_clock_batt", v).apply() }

    fun isGesturesEnabled(): Boolean = prefs.getBoolean("pref_gestures", true)
    fun setGesturesEnabled(v: Boolean) { prefs.edit().putBoolean("pref_gestures", v).apply() }

    fun isShowSubtitlesByDefault(): Boolean = prefs.getBoolean("pref_sub_default", true)
    fun setShowSubtitlesByDefault(v: Boolean) { prefs.edit().putBoolean("pref_sub_default", v).apply() }

    fun isShowMusicTab(): Boolean = prefs.getBoolean("pref_show_music", true)
    fun setShowMusicTab(v: Boolean) { prefs.edit().putBoolean("pref_show_music", v).apply() }

    fun isShowFloatingPlayBtn(): Boolean = prefs.getBoolean("pref_show_fab", true)
    fun setShowFloatingPlayBtn(v: Boolean) { prefs.edit().putBoolean("pref_show_fab", v).apply() }

    /** 0=Auto Smart, 1=HW, 2=HW+, 3=SW */
    fun getPreferredDecoderPref(): Int = prefs.getInt("pref_decoder_mode", 0).coerceIn(0, 3)
    fun setPreferredDecoderPref(mode: Int) { prefs.edit().putInt("pref_decoder_mode", mode.coerceIn(0, 3)).apply() }

    // ---- Subtitle Styling ----
    fun getSubScale(): Float = prefs.getFloat("sub_scale", 1.0f).coerceIn(0.5f, 2.5f)
    fun saveSubScale(scale: Float) { prefs.edit().putFloat("sub_scale", scale.coerceIn(0.5f, 2.5f)).apply() }

    fun getSubPos(): Int = prefs.getInt("sub_pos", 95).coerceIn(15, 100)
    fun saveSubPos(pos: Int) { prefs.edit().putInt("sub_pos", pos.coerceIn(15, 100)).apply() }

    fun getSubColor(): String = prefs.getString("sub_color", "#FFFFFFFF") ?: "#FFFFFFFF"
    fun saveSubColor(argbHex: String) { prefs.edit().putString("sub_color", argbHex).apply() }

    fun getSubBackColor(): String = prefs.getString("sub_back_color", "#00000000") ?: "#00000000"
    fun saveSubBackColor(argbHex: String) { prefs.edit().putString("sub_back_color", argbHex).apply() }
}
