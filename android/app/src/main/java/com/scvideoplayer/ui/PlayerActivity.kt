package com.scvideoplayer.ui

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Rational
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
    private var repeatMode = RepeatMode.OFF
    private var aspectIndex = 0
    private var orientationState = 0 // 0=Auto, 1=Landscape, 2=Portrait

    private var doubleTapAccumulatedSec = 0
    private var speedBeforeLongPress = 1.0f
    private var currentBrightness = 0.5f
    private var currentVolumeVirtual = 100f // 0..200
    private var sleepTimerRunnable: Runnable? = null
    private var sleepAtEndOfVideo = false

    private val subtitlePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            engine.addExternalSubtitle(uri)
            showHud("Subtitle loaded")
        }
    }

    private val hideControlsRunnable = Runnable { setControlsVisible(false) }
    private val hideHudRunnable = Runnable { binding.tvCenterHud.visibility = View.GONE }
    private val resetDoubleTapRunnable = Runnable { doubleTapAccumulatedSec = 0 }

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
            handler.postDelayed(this, 400L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        engine.setSubtitleStyle(stateStore.getSubScale(), stateStore.getSubPos())

        initVolumeAndBrightness()
        setupImmersiveSystemBars()
        setupGestureOverlay()
        setupButtons()
        parseIntentAndPlay(intent)
        handler.post(uiTickRunnable)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        saveCurrentResume()
        parseIntentAndPlay(intent)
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

        val resumeMs = stateStore.getPosition(uriStr)

        lifecycleScope.launch {
            val probe = WebmClusterScanner.probeUri(this@PlayerActivity, uri, path)
            engine.scannedWebmDurationMs = probe.scannedDurationMs
            val chosenMode = if (probe.needsMpvFallback || title.endsWith(".webm", true) || title.endsWith(".mkv", true) || title.endsWith(".avi", true) || title.endsWith(".flv", true) || title.endsWith(".wmv", true)) {
                DecoderMode.HW_PLUS_MPV
            } else {
                DecoderMode.HW_MEDIA3
            }
            engine.load(uri, path, chosenMode, resumeMs)
            binding.btnDecoderMode.text = chosenMode.label
            if (resumeMs > 2_000L) {
                showHud("Resumed at ${formatMs(resumeMs)}")
            }
        }
        scheduleControlsAutoHide()
    }

    private fun setupGestureOverlay() {
        binding.gestureOverlay.listener = object : MxGestureOverlayView.Listener {
            override fun onSingleTap() {
                setControlsVisible(!controlsVisible)
            }

            override fun onDoubleTapLeft() {
                handler.removeCallbacks(resetDoubleTapRunnable)
                doubleTapAccumulatedSec = if (doubleTapAccumulatedSec < 0) doubleTapAccumulatedSec - 10 else -10
                engine.seekBySeconds(-10)
                showHud("${doubleTapAccumulatedSec}s")
                handler.postDelayed(resetDoubleTapRunnable, 900L)
            }

            override fun onDoubleTapRight() {
                handler.removeCallbacks(resetDoubleTapRunnable)
                doubleTapAccumulatedSec = if (doubleTapAccumulatedSec > 0) doubleTapAccumulatedSec + 10 else 10
                engine.seekBySeconds(10)
                showHud("+${doubleTapAccumulatedSec}s")
                handler.postDelayed(resetDoubleTapRunnable, 900L)
            }

            override fun onDoubleTapCenter() {
                val nowPlaying = engine.togglePlayPause()
                showHud(if (nowPlaying) "▶ Play" else "⏸ Pause")
            }

            override fun onLongPressSpeedStart() {
                speedBeforeLongPress = engine.currentSpeed
                engine.setPlaybackSpeed(2.0f)
                showHud("⏩ 2.0x Speed", persistent = true)
            }

            override fun onLongPressSpeedEnd() {
                engine.setPlaybackSpeed(speedBeforeLongPress)
                binding.tvCenterHud.visibility = View.GONE
            }

            override fun onVerticalBrightnessDelta(deltaFraction: Float) {
                currentBrightness = (currentBrightness + deltaFraction).coerceIn(0.02f, 1.0f)
                val lp = window.attributes
                lp.screenBrightness = currentBrightness
                window.attributes = lp
                showHud("☀ Brightness ${(currentBrightness * 100).toInt()}%")
            }

            override fun onVerticalVolumeDelta(deltaFraction: Float) {
                currentVolumeVirtual = (currentVolumeVirtual + deltaFraction * 200f).coerceIn(0f, 200f)
                val maxSys = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val sysTarget = ((currentVolumeVirtual.coerceAtMost(100f) / 100f) * maxSys).toInt()
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, sysTarget, 0)
                engine.setVolumeBoost(currentVolumeVirtual.toInt())
                val boostTag = if (currentVolumeVirtual > 100f) " (BOOST)" else ""
                showHud("🔊 Volume ${currentVolumeVirtual.toInt()}%$boostTag")
            }

            override fun onHorizontalSeekDelta(deltaMs: Long, isFinal: Boolean) {
                val cur = engine.getCurrentPositionMs()
                val dur = engine.getDurationMs().takeIf { it > 0L } ?: Long.MAX_VALUE
                val target = (cur + deltaMs).coerceIn(0L, dur)
                val sign = if (deltaMs >= 0) "+" else "-"
                showHud("${formatMs(target)} ($sign${kotlin.math.abs(deltaMs / 1000L)}s)")
                if (isFinal) engine.seekToMs(target)
            }

            override fun onPinchZoom(scaleFactor: Float) {
                engine.applyPinchZoom(scaleFactor)
                showHud("Zoom ${(binding.mpvSurfaceView.scaleX.coerceAtLeast(binding.media3PlayerView.scaleX) * 100).toInt()}%")
            }

            override fun onLockedTouchAttempt() {
                binding.btnUnlockFloating.visibility = View.VISIBLE
                handler.removeCallbacks(hideUnlockButtonRunnable)
                handler.postDelayed(hideUnlockButtonRunnable, 2500L)
            }
        }
    }

    private val hideUnlockButtonRunnable = Runnable {
        binding.btnUnlockFloating.visibility = View.GONE
    }

    private fun setupButtons() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnDecoderMode.setOnClickListener {
            val modes = DecoderMode.values()
            val labels = arrayOf(
                "HW (Media3 ExoPlayer + WebM Scanner)",
                "HW+ (libmpv Hardware — Best for .webm)",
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
        binding.btnMoreMenu.setOnClickListener { showMoreToolsMenu() }

        binding.btnLock.setOnClickListener { setScreenLocked(true) }
        binding.btnUnlockFloating.setOnClickListener { setScreenLocked(false) }

        binding.btnPlayPause.setOnClickListener {
            val playing = engine.togglePlayPause()
            binding.btnPlayPause.text = if (playing) "⏸" else "▶"
            scheduleControlsAutoHide()
        }

        binding.btnPrev.setOnClickListener {
            if (currentIndex > 0) {
                saveCurrentResume()
                playIndex(currentIndex - 1)
            } else {
                engine.seekToMs(0L)
            }
        }

        binding.btnNext.setOnClickListener { playNextTrack() }

        binding.btnRepeatMode.setOnClickListener {
            val all = RepeatMode.values()
            repeatMode = all[(repeatMode.ordinal + 1) % all.size]
            binding.btnRepeatMode.text = repeatMode.label
            showHud("Mode: ${repeatMode.name.replace('_', ' ')}")
        }

        binding.btnSpeed.setOnClickListener { showSpeedPicker() }

        binding.btnOrientation.setOnClickListener {
            orientationState = (orientationState + 1) % 3
            requestedOrientation = when (orientationState) {
                1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            val msg = when (orientationState) {
                1 -> "Locked Landscape"
                2 -> "Locked Portrait"
                else -> "Auto Rotation"
            }
            showHud(msg)
        }

        binding.btnAspect.setOnClickListener {
            val modes = AspectMode.values()
            aspectIndex = (aspectIndex + 1) % modes.size
            val mode = modes[aspectIndex]
            engine.setAspectMode(mode)
            binding.btnAspect.text = mode.label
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
            "Select Embedded Subtitle Track",
            "Load External Subtitle (.srt / .ass / .vtt)",
            "Subtitle Delay +100 ms (Current: ${engine.currentSubDelayMs} ms)",
            "Subtitle Delay -100 ms",
            "Subtitle Size Larger (Current: ${String.format(Locale.US, "%.1fx", engine.currentSubScale)})",
            "Subtitle Size Smaller",
            "Move Subtitles Up (Pos: ${engine.currentSubPos}%)",
            "Move Subtitles Down"
        )
        AlertDialog.Builder(this)
            .setTitle("Subtitles")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showTrackPicker("sub", "Subtitle Tracks")
                    1 -> subtitlePickerLauncher.launch(arrayOf("*/*"))
                    2 -> showHud("Sub delay: ${engine.adjustSubtitleDelayMs(100)} ms")
                    3 -> showHud("Sub delay: ${engine.adjustSubtitleDelayMs(-100)} ms")
                    4 -> {
                        val next = (engine.currentSubScale + 0.15f).coerceAtMost(2.5f)
                        engine.setSubtitleStyle(next, engine.currentSubPos)
                        stateStore.saveSubScale(next)
                        showHud("Sub size: ${String.format(Locale.US, "%.1fx", next)}")
                    }
                    5 -> {
                        val next = (engine.currentSubScale - 0.15f).coerceAtLeast(0.5f)
                        engine.setSubtitleStyle(next, engine.currentSubPos)
                        stateStore.saveSubScale(next)
                        showHud("Sub size: ${String.format(Locale.US, "%.1fx", next)}")
                    }
                    6 -> {
                        val next = (engine.currentSubPos - 5).coerceAtLeast(15)
                        engine.setSubtitleStyle(engine.currentSubScale, next)
                        stateStore.saveSubPos(next)
                        showHud("Sub position: $next%")
                    }
                    7 -> {
                        val next = (engine.currentSubPos + 5).coerceAtMost(100)
                        engine.setSubtitleStyle(engine.currentSubScale, next)
                        stateStore.saveSubPos(next)
                        showHud("Sub position: $next%")
                    }
                }
            }
            .show()
    }

    private fun showSpeedPicker() {
        val speeds = floatArrayOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 4.0f)
        val labels = speeds.map { "${it}x" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Playback Speed")
            .setItems(labels) { _, which ->
                engine.setPlaybackSpeed(speeds[which])
                binding.btnSpeed.text = "${speeds[which]}x"
                showHud("Speed ${speeds[which]}x")
            }
            .show()
    }

    private fun showMoreToolsMenu() {
        val abStatus = when {
            engine.loopPointA >= 0 && engine.loopPointB > engine.loopPointA -> "Clear A-B Loop"
            engine.loopPointA >= 0 -> "Set Loop Point B"
            else -> "Set Loop Point A"
        }
        val bgStatus = if (isBackgroundAudioEnabled) "Disable Background Audio" else "Enable Background Audio"
        val items = arrayOf(
            abStatus,
            "Sleep Timer",
            "Picture-in-Picture (PiP)",
            bgStatus,
            "Capture Frame Screenshot"
        )
        AlertDialog.Builder(this)
            .setTitle("Player Tools")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> toggleAbLoop()
                    1 -> showSleepTimerDialog()
                    2 -> enterPipIfSupported()
                    3 -> toggleBackgroundAudio()
                    4 -> takeScreenshot()
                }
            }
            .show()
    }

    private fun toggleAbLoop() {
        when {
            engine.loopPointA < 0L -> {
                engine.loopPointA = engine.getCurrentPositionMs()
                showHud("Loop Point A: ${formatMs(engine.loopPointA)}")
            }
            engine.loopPointB <= engine.loopPointA -> {
                val b = engine.getCurrentPositionMs()
                if (b > engine.loopPointA + 500L) {
                    engine.loopPointB = b
                    showHud("A-B Loop Active")
                } else {
                    showHud("Point B must be after A")
                }
            }
            else -> {
                engine.loopPointA = -1L
                engine.loopPointB = -1L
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
                    0 -> showHud("Sleep Timer Off")
                    -1 -> {
                        sleepAtEndOfVideo = true
                        showHud("Sleep after this video")
                    }
                    else -> {
                        val r = Runnable {
                            engine.setPlaying(false)
                            showHud("Sleep Timer Paused")
                        }
                        sleepTimerRunnable = r
                        handler.postDelayed(r, m * 60_000L)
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
            showHud("Background Audio ON")
        } else {
            stopService(Intent(this, BackgroundAudioService::class.java))
            showHud("Background Audio OFF")
        }
    }

    private fun takeScreenshot() {
        val dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: filesDir
        val outFile = File(dir, "SC_Shot_${System.currentTimeMillis()}.png")
        val ok = engine.captureScreenshot(outFile.absolutePath)
        if (ok) {
            Toast.makeText(this, "Saved: ${outFile.name}", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Switch decoder to HW+ or SW for frame screenshots", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handlePlaybackEnded() {
        if (sleepAtEndOfVideo) {
            sleepAtEndOfVideo = false
            engine.setPlaying(false)
            showHud("Sleep Timer Reached")
            return
        }
        when (repeatMode) {
            RepeatMode.LOOP_ONE -> {
                engine.seekToMs(0L)
                engine.setPlaying(true)
            }
            RepeatMode.REPEAT_ALL -> {
                val next = (currentIndex + 1) % playlistUris.size
                playIndex(next)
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
        saveCurrentResume()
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
        if (visible) scheduleControlsAutoHide() else handler.removeCallbacks(hideControlsRunnable)
    }

    private fun scheduleControlsAutoHide() {
        handler.removeCallbacks(hideControlsRunnable)
        handler.postDelayed(hideControlsRunnable, 4000L)
    }

    private fun showHud(text: String, persistent: Boolean = false) {
        binding.tvCenterHud.text = text
        binding.tvCenterHud.visibility = View.VISIBLE
        handler.removeCallbacks(hideHudRunnable)
        if (!persistent) {
            handler.postDelayed(hideHudRunnable, 1200L)
        }
    }

    private fun saveCurrentResume() {
        val uriStr = playlistUris.getOrNull(currentIndex) ?: return
        stateStore.savePosition(uriStr, engine.getCurrentPositionMs(), engine.getDurationMs())
    }

    override fun onPause() {
        super.onPause()
        saveCurrentResume()
        val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode
        if (!inPip && !isBackgroundAudioEnabled) {
            engine.setPlaying(false)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        saveCurrentResume()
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
