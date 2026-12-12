package com.scvideoplayer.engine

import android.content.Context
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dev.jdtech.mpv.MPVLib

enum class DecoderMode(val label: String) {
    HW_MEDIA3("HW"),
    HW_PLUS_MPV("HW+"),
    SW_MPV("SW")
}

enum class RepeatMode(val label: String) {
    OFF("OFF"),
    LOOP_ONE("1x"),
    REPEAT_ALL("ALL"),
    SHUFFLE("SHF")
}

enum class AspectMode(val label: String) {
    FIT("FIT"),
    CROP("CROP"),
    STRETCH("FILL"),
    ORIGINAL("100%")
}

data class TrackInfoItem(
    val id: Int,
    val label: String,
    val isSelected: Boolean,
    val media3GroupIndex: Int = -1,
    val media3TrackIndex: Int = -1
)

class UnifiedPlayerEngine(
    private val context: Context,
    private val media3View: PlayerView,
    private val mpvSurface: SurfaceView,
    private val onPlaybackEnded: () -> Unit
) : SurfaceHolder.Callback {

    var activeMode: DecoderMode = DecoderMode.HW_PLUS_MPV
        private set

    private var exoPlayer: ExoPlayer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var mpvInitialized = false
    private var mpvOpenPfd: ParcelFileDescriptor? = null

    private var currentUri: Uri? = null
    private var currentPath: String? = null
    private var mpvEndTriggered = false

    var loopPointA: Long = -1L
    var loopPointB: Long = -1L
    var scannedWebmDurationMs: Long = -1L
    var currentSpeed: Float = 1.0f
        private set
    var currentVolumePercent: Int = 100
        private set
    var currentSubDelayMs: Long = 0L
        private set
    var currentSubScale: Float = 1.0f
        private set
    var currentSubPos: Int = 95
        private set

    init {
        mpvSurface.holder.addCallback(this)
    }

    fun load(
        uri: Uri,
        resolvedPath: String?,
        preferredMode: DecoderMode,
        resumeMs: Long = 0L
    ) {
        currentUri = uri
        currentPath = resolvedPath
        activeMode = preferredMode
        mpvEndTriggered = false

        releaseEngines()

        if (activeMode == DecoderMode.HW_MEDIA3) {
            mpvSurface.visibility = View.GONE
            media3View.visibility = View.VISIBLE
            startMedia3(uri, resumeMs)
        } else {
            media3View.visibility = View.GONE
            mpvSurface.visibility = View.VISIBLE
            startMpv(
                uri = uri,
                resolvedPath = resolvedPath,
                hwdec = (activeMode == DecoderMode.HW_PLUS_MPV),
                resumeMs = resumeMs
            )
        }
    }

    fun switchDecoderLive(newMode: DecoderMode) {
        val pos = getCurrentPositionMs()
        val uri = currentUri ?: return
        load(uri, currentPath, newMode, pos)
        setPlaybackSpeed(currentSpeed)
        setVolumeBoost(currentVolumePercent)
    }

    private fun startMedia3(uri: Uri, resumeMs: Long) {
        val player = ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
            if (resumeMs > 0L) seekTo(resumeMs)
            playWhenReady = true
            addListener(object : Player.Listener {
                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    if (audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                        runCatching {
                            loudnessEnhancer?.release()
                            loudnessEnhancer = LoudnessEnhancer(audioSessionId)
                            applyMedia3Boost(currentVolumePercent)
                        }
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        onPlaybackEnded()
                    }
                }
            })
        }
        exoPlayer = player
        media3View.player = player
    }

    private fun startMpv(uri: Uri, resolvedPath: String?, hwdec: Boolean, resumeMs: Long) {
        MPVLib.create(context.applicationContext)
        MPVLib.setOptionString("vo", "gpu")
        MPVLib.setOptionString("gpu-context", "android")
        MPVLib.setOptionString("ao", "audiotrack,opensles")
        MPVLib.setOptionString("hwdec", if (hwdec) "mediacodec-copy" else "no")
        MPVLib.setOptionString("hwdec-codecs", "h264,hevc,vp8,vp9,av1,mpeg4")
        MPVLib.setOptionString("hr-seek", "yes")
        MPVLib.setOptionString("hr-seek-framedrop", "no")
        MPVLib.setOptionString("index", "default")
        MPVLib.setOptionString("demuxer-mkv-probe-start-time", "no")
        MPVLib.setOptionString("volume-max", "200")
        MPVLib.setOptionString("keep-open", "yes")
        MPVLib.setOptionString("sub-auto", "fuzzy")
        MPVLib.setOptionString("sub-scale", currentSubScale.toString())
        MPVLib.setOptionString("sub-pos", currentSubPos.toString())
        MPVLib.init()
        mpvInitialized = true

        if (mpvSurface.holder.surface?.isValid == true) {
            MPVLib.attachSurface(mpvSurface.holder.surface)
        }

        val targetSource = resolveMpvPlayableTarget(uri, resolvedPath)
        MPVLib.command(arrayOf("loadfile", targetSource))
        if (resumeMs > 1000L) {
            MPVLib.setPropertyDouble("time-pos", resumeMs / 1000.0)
        }
    }

    private fun resolveMpvPlayableTarget(uri: Uri, resolvedPath: String?): String {
        if (!resolvedPath.isNullOrBlank() && java.io.File(resolvedPath).canRead()) {
            return resolvedPath
        }
        if (uri.scheme == "content") {
            val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            if (pfd != null) {
                mpvOpenPfd = pfd
                return "fd://${pfd.fd}"
            }
        }
        return uri.toString()
    }

    fun seekBySeconds(deltaSec: Int) {
        if (activeMode == DecoderMode.HW_MEDIA3) {
            exoPlayer?.let { p ->
                val dur = getDurationMs().takeIf { it > 0L } ?: Long.MAX_VALUE
                val target = (p.currentPosition + deltaSec * 1000L).coerceIn(0L, dur)
                p.seekTo(target)
            }
        } else if (mpvInitialized) {
            MPVLib.command(arrayOf("seek", deltaSec.toString(), "relative+exact"))
        }
    }

    fun seekToMs(ms: Long) {
        val safeMs = ms.coerceAtLeast(0L)
        if (activeMode == DecoderMode.HW_MEDIA3) {
            exoPlayer?.seekTo(safeMs)
        } else if (mpvInitialized) {
            MPVLib.command(arrayOf("seek", (safeMs / 1000.0).toString(), "absolute+exact"))
        }
    }

    fun isPlaying(): Boolean = when {
        activeMode == DecoderMode.HW_MEDIA3 -> exoPlayer?.isPlaying == true
        mpvInitialized -> !(MPVLib.getPropertyBoolean("pause") ?: true)
        else -> false
    }

    fun setPlaying(play: Boolean) {
        if (activeMode == DecoderMode.HW_MEDIA3) {
            if (play) exoPlayer?.play() else exoPlayer?.pause()
        } else if (mpvInitialized) {
            MPVLib.setPropertyBoolean("pause", !play)
        }
    }

    fun togglePlayPause(): Boolean {
        val next = !isPlaying()
        setPlaying(next)
        return next
    }

    fun setPlaybackSpeed(speed: Float) {
        currentSpeed = speed.coerceIn(0.25f, 4.0f)
        if (activeMode == DecoderMode.HW_MEDIA3) {
            exoPlayer?.playbackParameters = PlaybackParameters(currentSpeed)
        } else if (mpvInitialized) {
            MPVLib.setPropertyDouble("speed", currentSpeed.toDouble())
        }
    }

    fun setVolumeBoost(volumePercent: Int) {
        currentVolumePercent = volumePercent.coerceIn(0, 200)
        if (activeMode == DecoderMode.HW_MEDIA3) {
            exoPlayer?.volume = (currentVolumePercent.coerceAtMost(100)) / 100f
            applyMedia3Boost(currentVolumePercent)
        } else if (mpvInitialized) {
            MPVLib.setPropertyDouble("volume", currentVolumePercent.toDouble())
        }
    }

    private fun applyMedia3Boost(volumePercent: Int) {
        val boostMb = if (volumePercent > 100) (volumePercent - 100) * 15 else 0
        runCatching {
            loudnessEnhancer?.setTargetGain(boostMb)
            loudnessEnhancer?.enabled = boostMb > 0
        }
    }

    fun setAspectMode(mode: AspectMode) {
        if (activeMode == DecoderMode.HW_MEDIA3) {
            media3View.resizeMode = when (mode) {
                AspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                AspectMode.CROP -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                AspectMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                AspectMode.ORIGINAL -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT
            }
            media3View.scaleX = 1f
            media3View.scaleY = 1f
        } else if (mpvInitialized) {
            when (mode) {
                AspectMode.FIT -> {
                    MPVLib.setPropertyDouble("panscan", 0.0)
                    MPVLib.setPropertyDouble("video-zoom", 0.0)
                    MPVLib.setPropertyString("keepaspect", "yes")
                }
                AspectMode.CROP -> {
                    MPVLib.setPropertyString("keepaspect", "yes")
                    MPVLib.setPropertyDouble("panscan", 1.0)
                    MPVLib.setPropertyDouble("video-zoom", 0.0)
                }
                AspectMode.STRETCH -> {
                    MPVLib.setPropertyDouble("panscan", 0.0)
                    MPVLib.setPropertyDouble("video-zoom", 0.0)
                    MPVLib.setPropertyString("keepaspect", "no")
                }
                AspectMode.ORIGINAL -> {
                    MPVLib.setPropertyString("keepaspect", "yes")
                    MPVLib.setPropertyDouble("panscan", 0.0)
                    MPVLib.setPropertyDouble("video-zoom", 0.0)
                }
            }
            mpvSurface.scaleX = 1f
            mpvSurface.scaleY = 1f
        }
    }

    fun applyPinchZoom(scaleFactor: Float) {
        val targetView: View = if (activeMode == DecoderMode.HW_MEDIA3) media3View else mpvSurface
        val nextScale = (targetView.scaleX * scaleFactor).coerceIn(0.6f, 3.0f)
        targetView.scaleX = nextScale
        targetView.scaleY = nextScale
    }

    fun listTracks(type: String): List<TrackInfoItem> {
        val result = mutableListOf<TrackInfoItem>()
        if (activeMode == DecoderMode.HW_MEDIA3) {
            val player = exoPlayer ?: return result
            val targetType = if (type == "audio") C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
            player.currentTracks.groups.forEachIndexed { gIdx, group ->
                if (group.type == targetType) {
                    for (tIdx in 0 until group.length) {
                        val fmt = group.getTrackFormat(tIdx)
                        val lang = fmt.language ?: "und"
                        val lbl = fmt.label ?: "$type #${result.size + 1} ($lang)"
                        result.add(
                            TrackInfoItem(
                                id = result.size + 1,
                                label = lbl,
                                isSelected = group.isTrackSelected(tIdx),
                                media3GroupIndex = gIdx,
                                media3TrackIndex = tIdx
                            )
                        )
                    }
                }
            }
        } else if (mpvInitialized) {
            val count = MPVLib.getPropertyInt("track-list/count") ?: 0
            for (i in 0 until count) {
                val t = MPVLib.getPropertyString("track-list/$i/type") ?: continue
                if (t == type) {
                    val id = MPVLib.getPropertyInt("track-list/$i/id") ?: continue
                    val title = MPVLib.getPropertyString("track-list/$i/title")
                    val lang = MPVLib.getPropertyString("track-list/$i/lang") ?: "und"
                    val sel = MPVLib.getPropertyBoolean("track-list/$i/selected") ?: false
                    val label = if (!title.isNullOrBlank()) "$title ($lang)" else "Track #$id ($lang)"
                    result.add(TrackInfoItem(id, label, sel))
                }
            }
        }
        return result
    }

    fun selectTrack(type: String, item: TrackInfoItem?) {
        if (activeMode == DecoderMode.HW_MEDIA3) {
            val player = exoPlayer ?: return
            val targetType = if (type == "audio") C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
            val builder = player.trackSelectionParameters.buildUpon()
            if (item == null) {
                builder.setTrackTypeDisabled(targetType, true)
            } else {
                builder.setTrackTypeDisabled(targetType, false)
                val group = player.currentTracks.groups.getOrNull(item.media3GroupIndex)
                if (group != null) {
                    builder.setOverrideForType(
                        TrackSelectionOverride(group.mediaTrackGroup, item.media3TrackIndex)
                    )
                }
            }
            player.trackSelectionParameters = builder.build()
        } else if (mpvInitialized) {
            val prop = if (type == "audio") "aid" else "sid"
            if (item == null) {
                MPVLib.setPropertyString(prop, "no")
            } else {
                MPVLib.setPropertyInt(prop, item.id)
            }
        }
    }

    fun addExternalSubtitle(subUri: Uri) {
        if (activeMode != DecoderMode.HW_MEDIA3 && mpvInitialized) {
            // Copy external subtitle to app cache so libmpv can read it cleanly on Android 11+
            val cachedFile = java.io.File(context.cacheDir, "ext_sub_${System.currentTimeMillis()}.srt")
            runCatching {
                context.contentResolver.openInputStream(subUri)?.use { input ->
                    cachedFile.outputStream().use { output -> input.copyTo(output) }
                }
                MPVLib.command(arrayOf("sub-add", cachedFile.absolutePath, "select"))
            }
        } else {
            val uri = currentUri ?: return
            val pos = getCurrentPositionMs()
            val subConfig = MediaItem.SubtitleConfiguration.Builder(subUri)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            exoPlayer?.apply {
                setMediaItem(
                    MediaItem.Builder()
                        .setUri(uri)
                        .setSubtitleConfigurations(listOf(subConfig))
                        .build()
                )
                prepare()
                seekTo(pos)
                play()
            }
        }
    }

    fun adjustSubtitleDelayMs(deltaMs: Long): Long {
        currentSubDelayMs += deltaMs
        if (activeMode != DecoderMode.HW_MEDIA3 && mpvInitialized) {
            MPVLib.setPropertyDouble("sub-delay", currentSubDelayMs / 1000.0)
        }
        return currentSubDelayMs
    }

    fun setSubtitleStyle(scale: Float, verticalPosPercent: Int) {
        currentSubScale = scale.coerceIn(0.5f, 2.5f)
        currentSubPos = verticalPosPercent.coerceIn(15, 100)
        if (activeMode != DecoderMode.HW_MEDIA3 && mpvInitialized) {
            MPVLib.setPropertyDouble("sub-scale", currentSubScale.toDouble())
            MPVLib.setPropertyInt("sub-pos", currentSubPos)
        }
    }

    fun tickChecks() {
        if (loopPointA >= 0L && loopPointB > loopPointA) {
            if (getCurrentPositionMs() >= loopPointB) {
                seekToMs(loopPointA)
            }
        }
        if (activeMode != DecoderMode.HW_MEDIA3 && mpvInitialized) {
            val eofReached = MPVLib.getPropertyBoolean("eof-reached") ?: false
            if (eofReached && !mpvEndTriggered) {
                mpvEndTriggered = true
                onPlaybackEnded()
            } else if (!eofReached) {
                mpvEndTriggered = false
            }
        }
    }

    fun captureScreenshot(outputFilePath: String): Boolean {
        if (activeMode != DecoderMode.HW_MEDIA3 && mpvInitialized) {
            MPVLib.command(arrayOf("screenshot-to-file", outputFilePath, "subtitles"))
            return true
        }
        return false
    }

    fun getCurrentPositionMs(): Long = when {
        activeMode == DecoderMode.HW_MEDIA3 -> exoPlayer?.currentPosition ?: 0L
        mpvInitialized -> ((MPVLib.getPropertyDouble("time-pos") ?: 0.0) * 1000.0).toLong().coerceAtLeast(0L)
        else -> 0L
    }

    fun getDurationMs(): Long {
        val raw = when {
            activeMode == DecoderMode.HW_MEDIA3 -> exoPlayer?.duration ?: C.TIME_UNSET
            mpvInitialized -> ((MPVLib.getPropertyDouble("duration") ?: -1.0) * 1000.0).toLong()
            else -> -1L
        }
        return if (raw > 0L) raw else scannedWebmDurationMs.coerceAtLeast(0L)
    }

    fun releaseEngines() {
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        exoPlayer?.release()
        exoPlayer = null
        if (mpvInitialized) {
            runCatching { MPVLib.detachSurface() }
            runCatching { MPVLib.destroy() }
            mpvInitialized = false
        }
        runCatching { mpvOpenPfd?.close() }
        mpvOpenPfd = null
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (mpvInitialized) MPVLib.attachSurface(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (mpvInitialized) MPVLib.setPropertyString("android-surface-size", "${width}x${height}")
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (mpvInitialized) MPVLib.detachSurface()
    }
}
