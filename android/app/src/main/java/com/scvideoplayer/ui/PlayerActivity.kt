package com.scvideoplayer.ui

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.Surface
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.scvideoplayer.R
import com.scvideoplayer.data.PlaybackStateStore
import com.scvideoplayer.databinding.ActivityPlayerBinding
import com.scvideoplayer.engine.AspectMode
import com.scvideoplayer.engine.DecoderMode
import com.scvideoplayer.engine.RepeatMode
import com.scvideoplayer.engine.UnifiedPlayerEngine
import com.scvideoplayer.engine.WebmClusterScanner
import com.scvideoplayer.service.BackgroundAudioService
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.random.Random

class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URIS = "extra_uris"
        const val EXTRA_TITLES = "extra_titles"
        const val EXTRA_PATHS = "extra_paths"
        const val EXTRA_INDEX = "extra_index"

        private val MPV_PREFERRED_EXTENSIONS = setOf(
            "webm", "mkv", "avi", "flv", "wmv", "rmvb", "rm",
            "ts", "m2ts", "mts", "mpeg", "mpg", "vob", "ogv", "divx", "f4v", "asf"
        )
    }

    private lateinit var binding: ActivityPlayerBinding
    private lateinit var engine: UnifiedPlayerEngine
    private lateinit var stateStore: PlaybackStateStore
    private lateinit var audioManager: AudioManager

    private val handler = Handler(Looper.getMainLooper())
    private var playlistUris = ArrayList<String>()
    private var playlistTitles = ArrayList<String>()
    private var playlistPaths = ArrayList<String>()
    private var currentIndex = 0

    private var controlsVisible = true
    private var isSeekingFromBar = false
    private var isBackgroundAudioEnabled = false
    private var isNightModeEnabled = false
    private var isOrientationLocked = false
    private var repeatMode = RepeatMode.OFF
    private var aspectIndex = 0

    private var doubleTapAccumulatedSec = 0
    private var speedBeforeLongPress = 1.0f
    private var currentBrightness = 0.5f
    private var currentVolumeVirtual = 100f // 0..200
    private var sleepTimerRunnable: Runnable? = null
    private var sleepAtEndOfVideo = false
    private var autoSaveTicks = 0

    private val subtitlePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            engine.addExternalSubtitle(uri)
            binding.btnDecoderMode.text = engine.activeMode.label
            showHud("Subtitle loaded")
        }
    }

    private val hideControlsRunnable = Runnable { setControlsVisible(false) }
    private val hideHudRunnable = Runnable { binding.tvCenterHud.visibility = View.GONE }
    private val hideGaugeRunnable = Runnable { binding.gestureGaugeCard.visibility = View.GONE }
    private val hideLeftSeekRunnable = Runnable { binding.tvLeftSeekHud.visibility = View.GONE }
    private val hideRightSeekRunnable = Runnable { binding.tvRightSeekHud.visibility = View.GONE }
    private val resetDoubleTapRunnable = Runnable { doubleTapAccumulatedSec = 0 }
    private val hideUnlockButtonRunnable = Runnable { binding.btnUnlockFloating.visibility = View.GONE }

    private val uiTickRunnable = object : Runnable {
        override fun run() {
            engine.tickChecks()
            if (!isSeekingFromBar) {
                val pos = engine.getCurrentPositionMs()
                val dur = engine.getDurationMs()
                binding.tvCurrentTime.text = formatMs(pos)
                binding.tvTotalTime.text = formatMs(dur)
                if (dur > 0L) {
                    binding.seekBar.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
                }
            }
            binding.btnPlayPause.text = if (engine.isPlaying()) "⏸" else "▶"

            // Persist resume position every ~5 seconds so sudden shutdowns/restarts keep progress
            autoSaveTicks++
            if (autoSaveTicks >= 12) {
                autoSaveTicks = 0
                saveCurrentResume(syncToDisk = false)
            }
            handler.postDelayed(this, 400L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Auto-rotate freely in both landscape and portrait (including reverse landscape) by default
        isOrientationLocked = false
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR

        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        stateStore = PlaybackStateStore(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        engine = UnifiedPlayerEngine(
            context = this,
            media3View = binding.media3PlayerView,
            mpvSurface = binding.mpvSurfaceView,
            onPlaybackEnded = { runOnUiThread { handlePlaybackEnded() } }
        )
        engine.setSubtitleStyle(
            scale = stateStore.getSubScale(),
            verticalPosPercent = stateStore.getSubPos(),
            colorHex = stateStore.getSubColor(),
            backColorHex = stateStore.getSubBackColor()
        )

        initVolumeAndBrightness()
        setupImmersiveSystemBars()
        setupGestureOverlay()
        setupButtons()
        refreshDynamicLabels()
        parseIntentAndPlay(intent)
        handler.post(uiTickRunnable)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        saveCurrentResume(syncToDisk = true)
        parseIntentAndPlay(intent)
    }

    private fun refreshDynamicLabels() {
        val sec = stateStore.getSeekSeconds()
        binding.btnQuickBack.text = "↺$sec"
        binding.btnQuickFwd.text = "↻$sec"
        binding.pillSpeed.text = String.format(Locale.US, "%.2gx", engine.currentSpeed)
        updateOrientationButtonUi()
    }

    private fun updateOrientationButtonUi() {
        if (isOrientationLocked) {
            binding.btnOrientation.text = "🔒⟳"
            binding.btnOrientation.setTextColor(getColor(R.color.sc_accent))
        } else {
            binding.btnOrientation.text = "🔄"
            binding.btnOrientation.setTextColor(getColor(R.color.sc_text_primary))
        }
    }

    private fun toggleOrientationLock() {
        if (!isOrientationLocked) {
            val rotation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display?.rotation ?: Surface.ROTATION_0
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay.rotation
            }
            val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            requestedOrientation = if (isLandscape) {
                if (rotation == Surface.ROTATION_270) ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            } else {
                if (rotation == Surface.ROTATION_180) ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
                else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            isOrientationLocked = true
            updateOrientationButtonUi()
            showHud(if (isLandscape) "🔒 Locked Landscape" else "🔒 Locked Portrait")
        } else {
            isOrientationLocked = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            updateOrientationButtonUi()
            showHud("🔄 Auto-Rotate Enabled")
        }
    }

    private fun initVolumeAndBrightness() {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        currentVolumeVirtual = (curVol.toFloat() / maxVol.toFloat()) * 100f
        currentBrightness = window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }
    }

    private fun setupImmersiveSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, binding.root)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun parseIntentAndPlay(intent: Intent) {
        val uris = intent.getStringArrayListExtra(EXTRA_URIS)
        if (!uris.isNullOrEmpty()) {
            playlistUris = uris
            playlistTitles = intent.getStringArrayListExtra(EXTRA_TITLES) ?: ArrayList(uris.map { "Video" })
            playlistPaths = intent.getStringArrayListExtra(EXTRA_PATHS) ?: ArrayList(uris.map { "" })
            currentIndex = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(0, playlistUris.lastIndex)
        } else if (intent.data != null) {
            val u = intent.data!!
            playlistUris = arrayListOf(u.toString())
            playlistTitles = arrayListOf(u.lastPathSegment?.substringAfterLast('/') ?: "Video")
            playlistPaths = arrayListOf(if (u.scheme == "file") u.path ?: "" else "")
            currentIndex = 0
        } else {
            finish()
            return
        }
        playIndex(currentIndex)
    }

    private fun playIndex(index: Int) {
        if (index !in playlistUris.indices) return
        currentIndex = index
        val uriStr = playlistUris[index]
        val uri = Uri.parse(uriStr)
        val title = playlistTitles.getOrElse(index) { "Video" }
        val path = playlistPaths.getOrNull(index)?.takeIf { it.isNotBlank() }

        binding.tvVideoTitle.text = title
        engine.loopPointA = -1L
        engine.loopPointB = -1L

        val resumeMs = stateStore.getPosition(uriStr, path, title)
        val defaultSpeed = stateStore.getDefaultSpeed()

        lifecycleScope.launch {
            val probe = WebmClusterScanner.probeUri(this@PlayerActivity, uri, path)
            engine.scannedWebmDurationMs = probe.scannedDurationMs
            val ext = title.substringAfterLast('.', "").lowercase()

            val chosenMode = when (stateStore.getPreferredDecoderPref()) {
                1 -> DecoderMode.HW_MEDIA3
                2 -> DecoderMode.HW_PLUS_MPV
                3 -> DecoderMode.SW_MPV
                else -> {
                    if (probe.needsMpvFallback || ext in MPV_PREFERRED_EXTENSIONS) {
                        DecoderMode.HW_PLUS_MPV
                    } else {
                        DecoderMode.HW_MEDIA3
                    }
                }
            }

            engine.load(uri, path, chosenMode, resumeMs, defaultSpeed)
            binding.btnDecoderMode.text = chosenMode.label
            refreshDynamicLabels()
            if (resumeMs > 2_000L) {
                showHud("▶ Resumed at ${formatMs(resumeMs)}")
            }
        }
        scheduleControlsAutoHide()
    }

    private fun setupGestureOverlay() {
        binding.gestureOverlay.listener = object : MxGestureOverlayView.Listener {
            override fun onSingleTap() {
                binding.moreToolsGrid.visibility = View.GONE
                setControlsVisible(!controlsVisible)
            }

            override fun onDoubleTapLeft() {
                val step = stateStore.getSeekSeconds()
                handler.removeCallbacks(resetDoubleTapRunnable)
                doubleTapAccumulatedSec = if (doubleTapAccumulatedSec < 0) doubleTapAccumulatedSec - step else -step
                engine.seekBySeconds(-step)
                binding.tvLeftSeekHud.text = "⏪ ${doubleTapAccumulatedSec}s"
                binding.tvLeftSeekHud.visibility = View.VISIBLE
                handler.removeCallbacks(hideLeftSeekRunnable)
                handler.postDelayed(hideLeftSeekRunnable, 900L)
                handler.postDelayed(resetDoubleTapRunnable, 950L)
            }

            override fun onDoubleTapRight() {
                val step = stateStore.getSeekSeconds()
                handler.removeCallbacks(resetDoubleTapRunnable)
                doubleTapAccumulatedSec = if (doubleTapAccumulatedSec > 0) doubleTapAccumulatedSec + step else step
                engine.seekBySeconds(step)
                binding.tvRightSeekHud.text = "⏩ +${doubleTapAccumulatedSec}s"
                binding.tvRightSeekHud.visibility = View.VISIBLE
                handler.removeCallbacks(hideRightSeekRunnable)
                handler.postDelayed(hideRightSeekRunnable, 900L)
                handler.postDelayed(resetDoubleTapRunnable, 950L)
            }

            override fun onDoubleTapCenter() {
                val nowPlaying = engine.togglePlayPause()
                binding.btnPlayPause.text = if (nowPlaying) "⏸" else "▶"
                showHud(if (nowPlaying) "▶ Playing" else "⏸ Paused")
            }

            override fun onLongPressSpeedStart() {
                speedBeforeLongPress = engine.currentSpeed
                val holdSpd = stateStore.getHoldSpeed()
                engine.setPlaybackSpeed(holdSpd)
                binding.tvHoldSpeedPill.text = String.format(Locale.US, "⏩ %.2gx Speed", holdSpd)
                binding.tvHoldSpeedPill.visibility = View.VISIBLE
            }

            override fun onLongPressSpeedEnd() {
                engine.setPlaybackSpeed(speedBeforeLongPress)
                binding.tvHoldSpeedPill.visibility = View.GONE
                refreshDynamicLabels()
            }

            override fun onVerticalBrightnessDelta(deltaFraction: Float) {
                currentBrightness = (currentBrightness + deltaFraction).coerceIn(0.02f, 1.0f)
                val lp = window.attributes
                lp.screenBrightness = currentBrightness
                window.attributes = lp
                val pct = (currentBrightness * 100).toInt()
                showGestureGauge("☀", pct, 100, "Brightness $pct%")
            }

            override fun onVerticalVolumeDelta(deltaFraction: Float) {
                currentVolumeVirtual = (currentVolumeVirtual + deltaFraction * 200f).coerceIn(0f, 200f)
                val maxSys = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val sysTarget = ((currentVolumeVirtual.coerceAtMost(100f) / 100f) * maxSys).toInt()
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, sysTarget, 0)
                val volInt = currentVolumeVirtual.toInt()
                engine.setVolumeBoost(volInt)
                val label = if (volInt > 100) "Volume $volInt% (BOOST)" else "Volume $volInt%"
                showGestureGauge(if (volInt == 0) "🔇" else "🔊", volInt, 200, label)
            }

            override fun onHorizontalSeekDelta(deltaMs: Long, isFinal: Boolean) {
                val cur = engine.getCurrentPositionMs()
                val dur = engine.getDurationMs().takeIf { it > 0L } ?: Long.MAX_VALUE
                val target = (cur + deltaMs).coerceIn(0L, dur)
                val sign = if (deltaMs >= 0) "+" else "-"
                showHud("${formatMs(target)}  ($sign${kotlin.math.abs(deltaMs / 1000L)}s)")
                if (isFinal) engine.seekToMs(target)
            }

            override fun onPinchZoom(scaleFactor: Float) {
                engine.applyPinchZoom(scaleFactor)
                val scaleVal = kotlin.math.abs(
                    if (engine.activeMode == DecoderMode.HW_MEDIA3) binding.media3PlayerView.scaleX
                    else binding.mpvSurfaceView.scaleX
                )
                showHud("Zoom ${(scaleVal * 100).toInt()}%")
            }

            override fun onLockedTouchAttempt() {
                binding.btnUnlockFloating.visibility = View.VISIBLE
                handler.removeCallbacks(hideUnlockButtonRunnable)
                handler.postDelayed(hideUnlockButtonRunnable, 2500L)
            }
        }
    }

    private fun setupButtons() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnDecoderMode.setOnClickListener {
            val modes = DecoderMode.values()
            val labels = arrayOf(
                "HW (Media3 ExoPlayer + WebM Scanner)",
                "HW+ (libmpv Hardware — Best for .webm & all formats)",
                "SW (libmpv Software — Plays Any Codec)"
            )
            AlertDialog.Builder(this)
                .setTitle("Select Decoder Engine")
                .setSingleChoiceItems(labels, engine.activeMode.ordinal) { dlg, which ->
                    val next = modes[which]
                    engine.switchDecoderLive(next)
                    binding.btnDecoderMode.text = next.label
                    showHud("Decoder: ${next.label}")
                    dlg.dismiss()
                }
                .show()
        }

        binding.btnAudioTrack.setOnClickListener { showTrackPicker("audio", "Audio Tracks") }
        binding.btnSubtitles.setOnClickListener { showSubtitleMenu() }
        binding.pillBgPlay.setOnClickListener { toggleBackgroundAudio() }
        binding.pillBgPlayGrid.setOnClickListener { toggleBackgroundAudio() }
        binding.pillPip.setOnClickListener { enterPipIfSupported() }

        binding.pillSpeed.setOnClickListener {
            SettingsDialogHelper.showCustomSpeedDialog(this, engine.currentSpeed, stateStore) { newSpeed ->
                engine.setPlaybackSpeed(newSpeed)
                refreshDynamicLabels()
            }
        }

        binding.btnMoreTools.setOnClickListener {
            val show = binding.moreToolsGrid.visibility != View.VISIBLE
            binding.moreToolsGrid.visibility = if (show) View.VISIBLE else View.GONE
            if (show) handler.removeCallbacks(hideControlsRunnable) else scheduleControlsAutoHide()
        }

        binding.btnPlayerSettings.setOnClickListener {
            binding.moreToolsGrid.visibility = View.GONE
            SettingsDialogHelper.showPlayerSettings(this, stateStore) {
                refreshDynamicLabels()
                showHud("Settings Updated")
            }
        }

        binding.pillRepeat.setOnClickListener {
            val all = RepeatMode.values()
            repeatMode = all[(repeatMode.ordinal + 1) % all.size]
            binding.pillRepeat.text = "🔂\n${repeatMode.label}"
            showHud("Mode: ${repeatMode.name.replace('_', ' ')}")
        }

        binding.pillNightMode.setOnClickListener {
            isNightModeEnabled = !isNightModeEnabled
            binding.nightModeOverlay.visibility = if (isNightModeEnabled) View.VISIBLE else View.GONE
            showHud(if (isNightModeEnabled) "🌙 Night Mode ON" else "🌙 Night Mode OFF")
        }

        binding.pillMirror.setOnClickListener {
            val mirrored = engine.toggleMirror()
            showHud(if (mirrored) "🪞 Mirror ON" else "🪞 Mirror OFF")
        }

        binding.pillAbLoop.setOnClickListener { toggleAbLoop() }
        binding.pillSleep.setOnClickListener { showSleepTimerDialog() }
        binding.pillScreenshot.setOnClickListener { takeScreenshot() }

        binding.btnPlayPause.setOnClickListener {
            val playing = engine.togglePlayPause()
            binding.btnPlayPause.text = if (playing) "⏸" else "▶"
            scheduleControlsAutoHide()
        }

        binding.btnPrev.setOnClickListener {
            if (currentIndex > 0) {
                saveCurrentResume(syncToDisk = true)
                playIndex(currentIndex - 1)
            } else {
                engine.seekToMs(0L)
                showHud("Restarted Video")
            }
        }

        binding.btnNext.setOnClickListener { playNextTrack() }

        binding.btnLock.setOnClickListener { setScreenLocked(true) }
        binding.btnUnlockFloating.setOnClickListener { setScreenLocked(false) }

        binding.btnQuickBack.setOnClickListener {
            val step = stateStore.getSeekSeconds()
            engine.seekBySeconds(-step)
            showHud("⏪ -${step}s")
            scheduleControlsAutoHide()
        }

        binding.btnQuickFwd.setOnClickListener {
            val step = stateStore.getSeekSeconds()
            engine.seekBySeconds(step)
            showHud("⏩ +${step}s")
            scheduleControlsAutoHide()
        }

        binding.btnOrientation.setOnClickListener {
            toggleOrientationLock()
            scheduleControlsAutoHide()
        }

        binding.btnAspect.setOnClickListener {
            val modes = AspectMode.values()
            aspectIndex = (aspectIndex + 1) % modes.size
            val mode = modes[aspectIndex]
            engine.setAspectMode(mode)
            showHud("Aspect: ${mode.label}")
        }

        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = engine.getDurationMs()
                    if (dur > 0L) {
                        binding.tvCurrentTime.text = formatMs((dur * progress) / 1000L)
                    }
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                isSeekingFromBar = true
                handler.removeCallbacks(hideControlsRunnable)
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                isSeekingFromBar = false
                val dur = engine.getDurationMs()
                if (dur > 0L && sb != null) {
                    engine.seekToMs((dur * sb.progress) / 1000L)
                }
                scheduleControlsAutoHide()
            }
        })
    }

    private fun setScreenLocked(locked: Boolean) {
        binding.gestureOverlay.isScreenLocked = locked
        binding.moreToolsGrid.visibility = View.GONE
        if (locked) {
            setControlsVisible(false)
            binding.btnUnlockFloating.visibility = View.VISIBLE
            handler.removeCallbacks(hideUnlockButtonRunnable)
            handler.postDelayed(hideUnlockButtonRunnable, 2000L)
            showHud("🔒 Screen Locked")
        } else {
            binding.btnUnlockFloating.visibility = View.GONE
            setControlsVisible(true)
            showHud("🔓 Unlocked")
        }
    }

    private fun showTrackPicker(type: String, title: String) {
        val tracks = engine.listTracks(type)
        val labels = mutableListOf("Disable / Off")
        labels.addAll(tracks.map { if (it.isSelected) "✓ ${it.label}" else it.label })

        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) {
                    engine.selectTrack(type, null)
                    showHud("$title: Off")
                } else {
                    val selected = tracks[which - 1]
                    engine.selectTrack(type, selected)
                    showHud(selected.label)
                }
            }
            .show()
    }

    private fun showSubtitleMenu() {
        val options = arrayOf(
            "Select Embedded Subtitle Track / Off",
            "Load External Subtitle (.srt / .ass / .ssa / .vtt)",
            "Subtitle Delay +100 ms (Current: ${engine.currentSubDelayMs} ms)",
            "Subtitle Delay -100 ms",
            "Subtitle Size Larger (Current: ${String.format(Locale.US, "%.1fx", engine.currentSubScale)})",
            "Subtitle Size Smaller",
            "Move Subtitles Up (Pos: ${engine.currentSubPos}%)",
            "Move Subtitles Down",
            "Subtitle Color (White / Yellow / Cyan / Green)",
            "Subtitle Background Box (None / Dim / Dark)"
        )
        AlertDialog.Builder(this)
            .setTitle("Customizable Subtitles")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showTrackPicker("sub", "Subtitle Tracks")
                    1 -> subtitlePickerLauncher.launch(arrayOf("*/*"))
                    2 -> {
                        if (engine.ensureMpvForAdvancedSubtitles()) binding.btnDecoderMode.text = engine.activeMode.label
                        showHud("Sub delay: ${engine.adjustSubtitleDelayMs(100)} ms")
                    }
                    3 -> {
                        if (engine.ensureMpvForAdvancedSubtitles()) binding.btnDecoderMode.text = engine.activeMode.label
                        showHud("Sub delay: ${engine.adjustSubtitleDelayMs(-100)} ms")
                    }
                    4 -> applySubStyle(scale = (engine.currentSubScale + 0.15f).coerceAtMost(2.5f))
                    5 -> applySubStyle(scale = (engine.currentSubScale - 0.15f).coerceAtLeast(0.5f))
                    6 -> applySubStyle(pos = (engine.currentSubPos - 5).coerceAtLeast(15))
                    7 -> applySubStyle(pos = (engine.currentSubPos + 5).coerceAtMost(100))
                    8 -> showSubColorPicker()
                    9 -> showSubBackColorPicker()
                }
            }
            .show()
    }

    private fun applySubStyle(
        scale: Float = engine.currentSubScale,
        pos: Int = engine.currentSubPos,
        color: String = engine.currentSubColor,
        backColor: String = engine.currentSubBackColor
    ) {
        if (engine.ensureMpvForAdvancedSubtitles()) binding.btnDecoderMode.text = engine.activeMode.label
        engine.setSubtitleStyle(scale, pos, color, backColor)
        stateStore.saveSubScale(scale)
        stateStore.saveSubPos(pos)
        stateStore.saveSubColor(color)
        stateStore.saveSubBackColor(backColor)
        showHud("Subtitle style updated")
    }

    private fun showSubColorPicker() {
        val names = arrayOf("White", "Yellow", "Cyan", "Mint Green")
        val hexes = arrayOf("#FFFFFFFF", "#FFFFEB3B", "#FF00D2FF", "#FF69F0AE")
        AlertDialog.Builder(this)
            .setTitle("Subtitle Text Color")
            .setItems(names) { _, w -> applySubStyle(color = hexes[w]) }
            .show()
    }

    private fun showSubBackColorPicker() {
        val names = arrayOf("Transparent (Outline Only)", "Semi-Transparent Box", "Dark Solid Box")
        val hexes = arrayOf("#00000000", "#77000000", "#CC000000")
        AlertDialog.Builder(this)
            .setTitle("Subtitle Background")
            .setItems(names) { _, w -> applySubStyle(backColor = hexes[w]) }
            .show()
    }

    private fun toggleAbLoop() {
        when {
            engine.loopPointA < 0L -> {
                engine.loopPointA = engine.getCurrentPositionMs()
                binding.pillAbLoop.text = "🔁\nA-?"
                showHud("Loop Point A: ${formatMs(engine.loopPointA)}")
            }
            engine.loopPointB <= engine.loopPointA -> {
                val b = engine.getCurrentPositionMs()
                if (b > engine.loopPointA + 500L) {
                    engine.loopPointB = b
                    binding.pillAbLoop.text = "🔁\nA-B ON"
                    showHud("A-B Loop Active")
                } else {
                    showHud("Point B must be after A")
                }
            }
            else -> {
                engine.loopPointA = -1L
                engine.loopPointB = -1L
                binding.pillAbLoop.text = "🔁\nA-B"
                showHud("A-B Loop Cleared")
            }
        }
    }

    private fun showSleepTimerDialog() {
        val labels = arrayOf("Off", "15 Minutes", "30 Minutes", "60 Minutes", "End of Current Video")
        val mins = intArrayOf(0, 15, 30, 60, -1)
        AlertDialog.Builder(this)
            .setTitle("Sleep Timer")
            .setItems(labels) { _, which ->
                sleepTimerRunnable?.let { handler.removeCallbacks(it) }
                sleepAtEndOfVideo = false
                when (val m = mins[which]) {
                    0 -> {
                        binding.pillSleep.text = "⏱\nTimer"
                        showHud("Sleep Timer Off")
                    }
                    -1 -> {
                        sleepAtEndOfVideo = true
                        binding.pillSleep.text = "⏱\nEnd"
                        showHud("Sleep after this video")
                    }
                    else -> {
                        val r = Runnable {
                            engine.setPlaying(false)
                            binding.pillSleep.text = "⏱\nTimer"
                            showHud("Sleep Timer Paused")
                        }
                        sleepTimerRunnable = r
                        handler.postDelayed(r, m * 60_000L)
                        binding.pillSleep.text = "⏱\n${m}m"
                        showHud("Sleep in ${m}m")
                    }
                }
            }
            .show()
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            setControlsVisible(false)
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        } else {
            Toast.makeText(this, "PiP requires Android 8.0+", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleBackgroundAudio() {
        isBackgroundAudioEnabled = !isBackgroundAudioEnabled
        if (isBackgroundAudioEnabled) {
            val svc = Intent(this, BackgroundAudioService::class.java).apply {
                putExtra(BackgroundAudioService.EXTRA_TITLE, binding.tvVideoTitle.text.toString())
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc)
            else startService(svc)
            binding.pillBgPlayGrid.text = "🎧\nBg ON"
            showHud("🎧 Background Play ON")
        } else {
            stopService(Intent(this, BackgroundAudioService::class.java))
            binding.pillBgPlayGrid.text = "🎧\nBg Play"
            showHud("🎧 Background Play OFF")
        }
    }

    private fun takeScreenshot() {
        val dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: filesDir
        val outFile = File(dir, "SC_Shot_${System.currentTimeMillis()}.png")
        val ok = engine.captureScreenshot(outFile.absolutePath)
        if (ok) {
            Toast.makeText(this, "Saved: ${outFile.name}", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Switch decoder to HW+ or SW for screenshots", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handlePlaybackEnded() {
        saveCurrentResume(syncToDisk = true)
        if (sleepAtEndOfVideo) {
            sleepAtEndOfVideo = false
            engine.setPlaying(false)
            binding.pillSleep.text = "⏱\nTimer"
            showHud("Sleep Timer Reached")
            return
        }
        when (repeatMode) {
            RepeatMode.LOOP_ONE -> {
                engine.seekToMs(0L)
                engine.setPlaying(true)
            }
            RepeatMode.REPEAT_ALL -> {
                playIndex((currentIndex + 1) % playlistUris.size)
            }
            RepeatMode.SHUFFLE -> {
                val next = if (playlistUris.size > 1) Random.nextInt(playlistUris.size) else 0
                playIndex(next)
            }
            RepeatMode.OFF -> {
                if (currentIndex + 1 < playlistUris.size) {
                    playIndex(currentIndex + 1)
                }
            }
        }
    }

    private fun playNextTrack() {
        if (playlistUris.size <= 1) return
        saveCurrentResume(syncToDisk = true)
        val next = if (repeatMode == RepeatMode.SHUFFLE) {
            Random.nextInt(playlistUris.size)
        } else {
            (currentIndex + 1) % playlistUris.size
        }
        playIndex(next)
    }

    private fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        val vis = if (visible && !binding.gestureOverlay.isScreenLocked) View.VISIBLE else View.GONE
        binding.topControlBar.visibility = vis
        binding.bottomControlBar.visibility = vis
        if (!visible) binding.moreToolsGrid.visibility = View.GONE
        if (visible) scheduleControlsAutoHide() else handler.removeCallbacks(hideControlsRunnable)
    }

    private fun scheduleControlsAutoHide() {
        handler.removeCallbacks(hideControlsRunnable)
        handler.postDelayed(hideControlsRunnable, 4000L)
    }

    private fun showHud(text: String) {
        binding.tvCenterHud.text = text
        binding.tvCenterHud.visibility = View.VISIBLE
        handler.removeCallbacks(hideHudRunnable)
        handler.postDelayed(hideHudRunnable, 1200L)
    }

    private fun showGestureGauge(icon: String, value: Int, maxVal: Int, label: String) {
        binding.tvGaugeIcon.text = icon
        binding.pbGestureGauge.max = maxVal
        binding.pbGestureGauge.progress = value.coerceIn(0, maxVal)
        binding.tvGaugeLabel.text = label
        binding.gestureGaugeCard.visibility = View.VISIBLE
        handler.removeCallbacks(hideGaugeRunnable)
        handler.postDelayed(hideGaugeRunnable, 950L)
    }

    private fun saveCurrentResume(syncToDisk: Boolean) {
        val uriStr = playlistUris.getOrNull(currentIndex) ?: return
        val path = playlistPaths.getOrNull(currentIndex)
        val title = playlistTitles.getOrNull(currentIndex)
        val pos = engine.getCurrentPositionMs()
        val dur = engine.getDurationMs()
        if (pos >= 2_000L || (dur > 15_000L && pos >= dur - 4_000L)) {
            stateStore.savePosition(uriStr, path, title, pos, dur, syncToDisk)
        }
    }

    override fun onPause() {
        super.onPause()
        saveCurrentResume(syncToDisk = true)
        val inPip = isInPictureInPictureMode
        if (!inPip && !isBackgroundAudioEnabled) {
            engine.setPlaying(false)
        }
    }

    override fun onStop() {
        super.onStop()
        saveCurrentResume(syncToDisk = true)
    }

    override fun onDestroy() {
        super.onDestroy()
        saveCurrentResume(syncToDisk = true)
        handler.removeCallbacksAndMessages(null)
        stopService(Intent(this, BackgroundAudioService::class.java))
        engine.releaseEngines()
    }

    private fun formatMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }
}
