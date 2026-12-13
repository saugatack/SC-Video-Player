package com.scvideoplayer.ui

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URIS = "extra_uris"
        const val EXTRA_TITLES = "extra_titles"
        const val EXTRA_PATHS = "extra_paths"
        const val EXTRA_INDEX = "extra_index"
        const val EXTRA_FOLDER = "extra_folder"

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
    private var currentFolderName: String? = null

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
    private var currentVolumeVirtual = 100f
    private var sleepTimerRunnable: Runnable? = null
    private var sleepAtEndOfVideo = false
    private var autoSaveTicks = 0

    private val subtitlePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            engine.addExternalSubtitle(uri)
            binding.tvToolDecoderLabel.text = engine.activeMode.label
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
            binding.btnPlayPause.setImageResource(if (engine.isPlaying()) R.drawable.ic_pause else R.drawable.ic_play)
            updateClockAndBattery()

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
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        stateStore = PlaybackStateStore(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        applyDefaultOrientationSetting()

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
        if (stateStore.isRememberBgPlay() && stateStore.getSavedBgPlay()) {
            toggleBackgroundAudio(forceOn = true)
        }
        if (stateStore.isRememberAspect()) {
            aspectIndex = stateStore.getSavedAspect()
        }
        binding.gestureOverlay.gesturesEnabled = stateStore.isGesturesEnabled()

        setupImmersiveSystemBars()
        setupGestureOverlay()
        setupButtons()
        parseIntentAndPlay(intent)
        handler.post(uiTickRunnable)
    }

    private fun applyDefaultOrientationSetting() {
        when (stateStore.getDefaultOrientation()) {
            1 -> {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                isOrientationLocked = true
            }
            2 -> {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                isOrientationLocked = true
            }
            else -> {
                // Auto-rotate with phone sensor (Portrait <-> Landscape automatically)
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
                isOrientationLocked = false
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        saveCurrentResume(syncToDisk = true)
        parseIntentAndPlay(intent)
    }

    private fun initVolumeAndBrightness() {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        currentVolumeVirtual = (curVol.toFloat() / maxVol.toFloat()) * 100f

        val savedB = if (stateStore.isRememberBrightness()) stateStore.getSavedBrightness() else -1f
        if (savedB in 0.02f..1.0f) {
            currentBrightness = savedB
            val lp = window.attributes
            lp.screenBrightness = savedB
            window.attributes = lp
        } else {
            currentBrightness = window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }
        }
    }

    private fun updateClockAndBattery() {
        if (!stateStore.isShowClockBattery()) {
            binding.tvClockBattery.visibility = View.GONE
            return
        }
        binding.tvClockBattery.visibility = View.VISIBLE
        val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        binding.tvClockBattery.text = if (pct in 0..100) "$timeStr  •  $pct%" else timeStr
    }

    private fun setupImmersiveSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, binding.root)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun parseIntentAndPlay(intent: Intent) {
        currentFolderName = intent.getStringExtra(EXTRA_FOLDER)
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
        stateStore.saveLastPlayed(uriStr, title, path, currentFolderName)

        val savedResumeMs = stateStore.getPosition(uriStr, path, title)
        val resumeMode = stateStore.getResumeMode()

        if (resumeMode == 1 && savedResumeMs > 2_000L) {
            AlertDialog.Builder(this)
                .setTitle("Resume playback?")
                .setMessage("Continue from ${formatMs(savedResumeMs)}?")
                .setNegativeButton("Start Over") { _, _ -> startPlaybackResolved(uri, path, title, 0L) }
                .setPositiveButton("Resume") { _, _ -> startPlaybackResolved(uri, path, title, savedResumeMs) }
                .setCancelable(false)
                .show()
        } else {
            val effectiveResume = if (resumeMode == 0) savedResumeMs else 0L
            startPlaybackResolved(uri, path, title, effectiveResume)
        }
    }

    private fun startPlaybackResolved(uri: Uri, path: String?, title: String, resumeMs: Long) {
        val initialSpeed = if (stateStore.isRememberSpeed()) stateStore.getDefaultSpeed() else 1.0f
        val showSub = stateStore.isShowSubtitlesByDefault()

        lifecycleScope.launch {
            val probe = WebmClusterScanner.probeUri(this@PlayerActivity, uri, path)
            engine.scannedWebmDurationMs = probe.scannedDurationMs
            val ext = title.substringAfterLast('.', "").lowercase()

            val chosenMode = when (stateStore.getPreferredDecoderPref()) {
                1 -> DecoderMode.HW_MEDIA3
                2 -> DecoderMode.HW_PLUS_MPV
                3 -> DecoderMode.SW_MPV
                else -> if (probe.needsMpvFallback || ext in MPV_PREFERRED_EXTENSIONS) DecoderMode.HW_PLUS_MPV else DecoderMode.HW_MEDIA3
            }

            engine.load(uri, path, chosenMode, resumeMs, initialSpeed, showSub)
            engine.setAspectMode(AspectMode.values()[aspectIndex])
            binding.tvToolDecoderLabel.text = chosenMode.label
            if (resumeMs > 2_000L) showHud("Resumed at ${formatMs(resumeMs)}")
        }
        scheduleControlsAutoHide()
    }

    private fun setupGestureOverlay() {
        binding.gestureOverlay.listener = object : MxGestureOverlayView.Listener {
            override fun onSingleTap() {
                if (binding.toolsGridBackdrop.visibility == View.VISIBLE) {
                    binding.toolsGridBackdrop.visibility = View.GONE
                } else {
                    setControlsVisible(!controlsVisible)
                }
            }

            override fun onDoubleTapLeft() {
                val step = stateStore.getSeekSeconds()
                handler.removeCallbacks(resetDoubleTapRunnable)
                doubleTapAccumulatedSec = if (doubleTapAccumulatedSec < 0) doubleTapAccumulatedSec - step else -step
                engine.seekBySeconds(-step)
                binding.tvLeftSeekHud.text = "${doubleTapAccumulatedSec}s"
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
                binding.tvRightSeekHud.text = "+${doubleTapAccumulatedSec}s"
                binding.tvRightSeekHud.visibility = View.VISIBLE
                handler.removeCallbacks(hideRightSeekRunnable)
                handler.postDelayed(hideRightSeekRunnable, 900L)
                handler.postDelayed(resetDoubleTapRunnable, 950L)
            }

            override fun onDoubleTapCenter() {
                val playing = engine.togglePlayPause()
                binding.btnPlayPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
                showHud(if (playing) "Playing" else "Paused")
            }

            override fun onLongPressSpeedStart() {
                speedBeforeLongPress = engine.currentSpeed
                val holdSpd = stateStore.getHoldSpeed()
                engine.setPlaybackSpeed(holdSpd)
                binding.tvHoldSpeedPill.text = String.format(Locale.US, "⏩ %.2gx", holdSpd)
                binding.tvHoldSpeedPill.visibility = View.VISIBLE
            }

            override fun onLongPressSpeedEnd() {
                engine.setPlaybackSpeed(speedBeforeLongPress)
                binding.tvHoldSpeedPill.visibility = View.GONE
            }

            override fun onVerticalBrightnessDelta(deltaFraction: Float) {
                currentBrightness = (currentBrightness + deltaFraction).coerceIn(0.02f, 1.0f)
                val lp = window.attributes
                lp.screenBrightness = currentBrightness
                window.attributes = lp
                if (stateStore.isRememberBrightness()) stateStore.saveBrightness(currentBrightness)
                val pct = (currentBrightness * 100).toInt()
                showGestureGauge("☀", pct, 100, "$pct%")
            }

            override fun onVerticalVolumeDelta(deltaFraction: Float) {
                currentVolumeVirtual = (currentVolumeVirtual + deltaFraction * 200f).coerceIn(0f, 200f)
                val maxSys = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val sysTarget = ((currentVolumeVirtual.coerceAtMost(100f) / 100f) * maxSys).toInt()
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, sysTarget, 0)
                val volInt = currentVolumeVirtual.toInt()
                engine.setVolumeBoost(volInt)
                binding.btnMute.setImageResource(if (volInt == 0) R.drawable.ic_volume_off else R.drawable.ic_volume_on)
                val lbl = if (volInt > 100) "$volInt% (Boost)" else "$volInt%"
                showGestureGauge(if (volInt == 0) "🔇" else "🔊", volInt, 200, lbl)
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
                val s = kotlin.math.abs(if (engine.activeMode == DecoderMode.HW_MEDIA3) binding.media3PlayerView.scaleX else binding.mpvSurfaceView.scaleX)
                showHud("Zoom ${(s * 100).toInt()}%")
            }

            override fun onLockedTouchAttempt() {
                binding.btnUnlockFloating.visibility = View.VISIBLE
                handler.removeCallbacks(hideUnlockButtonRunnable)
                handler.postDelayed(hideUnlockButtonRunnable, 2500L)
            }
        }
    }

    private fun setupButtons() {
        // Top Bar
        binding.btnBack.setOnClickListener { finish() }
        binding.btnPlaylistQueue.setOnClickListener { showQueuePicker() }
        binding.btnCast.setOnClickListener {
            runCatching { startActivity(Intent(Settings.ACTION_CAST_SETTINGS)) }
                .onFailure { Toast.makeText(this, "Wireless Display not available on this device", Toast.LENGTH_SHORT).show() }
        }
        binding.btnScreenshotTop.setOnClickListener { takeScreenshot() }
        binding.btnMute.setOnClickListener {
            val muted = engine.toggleMute()
            binding.btnMute.setImageResource(if (muted) R.drawable.ic_volume_off else R.drawable.ic_volume_on)
            showHud(if (muted) "Muted" else "Unmuted")
        }
        binding.btnOrientation.setOnClickListener { toggleOrientationLock() }

        // Middle-Right Quick Icons
        binding.btnAudioTrack.setOnClickListener { showTrackPicker("audio", "Audio Tracks") }
        binding.btnSubtitles.setOnClickListener { showSubtitleMenu() }
        binding.btnBgPlayQuick.setOnClickListener { toggleBackgroundAudio() }
        binding.btnPipQuick.setOnClickListener { enterPipIfSupported() }
        binding.btnSpeedQuick.setOnClickListener {
            SettingsDialogHelper.showCustomSpeedDialog(this, engine.currentSpeed, stateStore) { spd ->
                engine.setPlaybackSpeed(spd)
                if (stateStore.isRememberSpeed()) stateStore.setDefaultSpeed(spd)
            }
        }
        binding.btnToolsGrid.setOnClickListener {
            binding.toolsGridBackdrop.visibility = View.VISIBLE
            handler.removeCallbacks(hideControlsRunnable)
        }

        // Bottom Dock
        binding.btnLock.setOnClickListener { setScreenLocked(true) }
        binding.btnUnlockFloating.setOnClickListener { setScreenLocked(false) }
        binding.btnQuickBack.setOnClickListener {
            val step = stateStore.getSeekSeconds()
            engine.seekBySeconds(-step)
            showHud("-${step}s")
            scheduleControlsAutoHide()
        }
        binding.btnQuickFwd.setOnClickListener {
            val step = stateStore.getSeekSeconds()
            engine.seekBySeconds(step)
            showHud("+${step}s")
            scheduleControlsAutoHide()
        }
        binding.btnPrev.setOnClickListener {
            if (currentIndex > 0) {
                saveCurrentResume(syncToDisk = true)
                playIndex(currentIndex - 1)
            } else {
                engine.seekToMs(0L)
            }
        }
        binding.btnNext.setOnClickListener { playNextTrack() }
        binding.btnPlayPause.setOnClickListener {
            val playing = engine.togglePlayPause()
            binding.btnPlayPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
            scheduleControlsAutoHide()
        }
        binding.btnAspect.setOnClickListener {
            val modes = AspectMode.values()
            aspectIndex = (aspectIndex + 1) % modes.size
            val mode = modes[aspectIndex]
            engine.setAspectMode(mode)
            if (stateStore.isRememberAspect()) stateStore.saveAspect(aspectIndex)
            showHud("Aspect: ${mode.label}")
        }

        // Tools Grid Popup
        binding.toolsGridBackdrop.setOnClickListener {
            binding.toolsGridBackdrop.visibility = View.GONE
            scheduleControlsAutoHide()
        }
        binding.toolBgPlay.setOnClickListener { binding.toolsGridBackdrop.visibility = View.GONE; toggleBackgroundAudio() }
        binding.toolEqualizer.setOnClickListener { binding.toolsGridBackdrop.visibility = View.GONE; showEqualizerDialog() }
        binding.toolNightMode.setOnClickListener {
            binding.toolsGridBackdrop.visibility = View.GONE
            isNightModeEnabled = !isNightModeEnabled
            binding.nightModeOverlay.visibility = if (isNightModeEnabled) View.VISIBLE else View.GONE
            showHud(if (isNightModeEnabled) "Night Mode ON" else "Night Mode OFF")
        }
        binding.toolTimer.setOnClickListener { binding.toolsGridBackdrop.visibility = View.GONE; showSleepTimerDialog() }
        binding.toolAbRepeat.setOnClickListener { binding.toolsGridBackdrop.visibility = View.GONE; toggleAbLoop() }
        binding.toolMirror.setOnClickListener {
            binding.toolsGridBackdrop.visibility = View.GONE
            showHud(if (engine.toggleMirror()) "Mirror ON" else "Mirror OFF")
        }
        binding.toolDecoder.setOnClickListener { binding.toolsGridBackdrop.visibility = View.GONE; showDecoderPicker() }
        binding.toolLoop.setOnClickListener {
            binding.toolsGridBackdrop.visibility = View.GONE
            repeatMode = if (repeatMode == RepeatMode.LOOP_ONE) RepeatMode.REPEAT_ALL
            else if (repeatMode == RepeatMode.REPEAT_ALL) RepeatMode.OFF
            else RepeatMode.LOOP_ONE
            binding.tvToolLoopLabel.text = "Loop: ${repeatMode.label}"
            showHud("Loop: ${repeatMode.name.replace('_', ' ')}")
        }
        binding.toolShuffle.setOnClickListener {
            binding.toolsGridBackdrop.visibility = View.GONE
            repeatMode = if (repeatMode == RepeatMode.SHUFFLE) RepeatMode.OFF else RepeatMode.SHUFFLE
            showHud(if (repeatMode == RepeatMode.SHUFFLE) "Shuffle ON" else "Shuffle OFF")
        }
        binding.toolProperties.setOnClickListener { binding.toolsGridBackdrop.visibility = View.GONE; showPropertiesDialog() }
        binding.toolShare.setOnClickListener { binding.toolsGridBackdrop.visibility = View.GONE; shareCurrentVideo() }
        binding.toolDelete.setOnClickListener { binding.toolsGridBackdrop.visibility = View.GONE; confirmDeleteCurrentVideo() }
        binding.toolSettings.setOnClickListener {
            binding.toolsGridBackdrop.visibility = View.GONE
            val items = arrayOf(
                "Skip Time (${stateStore.getSeekSeconds()}s)",
                "Hold 1-Finger Speed (${stateStore.getHoldSpeed()}x)",
                "Toggle Gestures (${if (stateStore.isGesturesEnabled()) "ON" else "OFF"})"
            )
            AlertDialog.Builder(this)
                .setTitle("Quick Settings")
                .setItems(items) { _, w ->
                    when (w) {
                        0 -> SettingsDialogHelper.showSeekTimePicker(this, stateStore) { showHud("Skip: ${stateStore.getSeekSeconds()}s") }
                        1 -> SettingsDialogHelper.showHoldSpeedPicker(this, stateStore) { showHud("Hold: ${stateStore.getHoldSpeed()}x") }
                        2 -> {
                            val next = !stateStore.isGesturesEnabled()
                            stateStore.setGesturesEnabled(next)
                            binding.gestureOverlay.gesturesEnabled = next
                            showHud(if (next) "Gestures ON" else "Gestures OFF")
                        }
                    }
                }
                .show()
        }

        // SeekBar
        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = engine.getDurationMs()
                    if (dur > 0L) binding.tvCurrentTime.text = formatMs((dur * progress) / 1000L)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {
                isSeekingFromBar = true
                handler.removeCallbacks(hideControlsRunnable)
            }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                isSeekingFromBar = false
                val dur = engine.getDurationMs()
                if (dur > 0L && sb != null) engine.seekToMs((dur * sb.progress) / 1000L)
                scheduleControlsAutoHide()
            }
        })
    }

    private fun toggleOrientationLock() {
        if (!isOrientationLocked) {
            // Lock to the current orientation (landscape or portrait)
            val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            requestedOrientation = if (isLand) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            isOrientationLocked = true
            showHud(if (isLand) "Locked Landscape" else "Locked Portrait")
        } else {
            // Unlock back to full sensor auto-rotate
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            isOrientationLocked = false
            showHud("Auto-Rotate Unlocked")
        }
    }

    private fun showQueuePicker() {
        if (playlistTitles.isEmpty()) return
        val labels = playlistTitles.mapIndexed { idx, t -> if (idx == currentIndex) "▶ $t" else t }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Playlist (${playlistTitles.size})")
            .setItems(labels) { _, which ->
                if (which != currentIndex) {
                    saveCurrentResume(syncToDisk = true)
                    playIndex(which)
                }
            }
            .show()
    }

    private fun showDecoderPicker() {
        val modes = DecoderMode.values()
        val labels = arrayOf("HW (Media3 ExoPlayer)", "HW+ (libmpv Hardware — Best for .webm)", "SW (libmpv Software)")
        AlertDialog.Builder(this)
            .setTitle("Select Decoder")
            .setSingleChoiceItems(labels, engine.activeMode.ordinal) { d, w ->
                val next = modes[w]
                engine.switchDecoderLive(next)
                binding.tvToolDecoderLabel.text = next.label
                showHud("Decoder: ${next.label}")
                d.dismiss()
            }
            .show()
    }

    private fun showEqualizerDialog() {
        val presets = arrayOf("Flat (Off)", "Bass Boost", "Vocal Clarity", "Treble Boost", "Cinema")
        AlertDialog.Builder(this)
            .setTitle("Equalizer")
            .setSingleChoiceItems(presets, engine.currentEqPreset) { d, w ->
                engine.applyEqPreset(w)
                showHud("EQ: ${presets[w]}")
                d.dismiss()
            }
            .show()
    }

    private fun showPropertiesDialog() {
        val title = playlistTitles.getOrElse(currentIndex) { "Video" }
        val path = playlistPaths.getOrNull(currentIndex)?.takeIf { it.isNotBlank() } ?: playlistUris.getOrNull(currentIndex) ?: ""
        val dur = formatMs(engine.getDurationMs())
        AlertDialog.Builder(this)
            .setTitle("Properties")
            .setMessage("File: $title\nDuration: $dur\nDecoder: ${engine.activeMode.label}\nLocation: $path")
            .setPositiveButton("OK", null)
            .show()
    }

    private fun shareCurrentVideo() {
        val uriStr = playlistUris.getOrNull(currentIndex) ?: return
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "video/*"
            putExtra(Intent.EXTRA_STREAM, Uri.parse(uriStr))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(share, "Share video"))
    }

    private fun confirmDeleteCurrentVideo() {
        val uriStr = playlistUris.getOrNull(currentIndex) ?: return
        val title = playlistTitles.getOrElse(currentIndex) { "this video" }
        AlertDialog.Builder(this)
            .setTitle("Delete Video")
            .setMessage("Delete \"$title\" from device?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                val deleted = runCatching { contentResolver.delete(Uri.parse(uriStr), null, null) > 0 }.getOrDefault(false)
                if (deleted) {
                    Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    Toast.makeText(this, "Could not delete (Android scoped storage restriction)", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun setScreenLocked(locked: Boolean) {
        binding.gestureOverlay.isScreenLocked = locked
        if (locked) {
            setControlsVisible(false)
            binding.toolsGridBackdrop.visibility = View.GONE
            binding.btnUnlockFloating.visibility = View.VISIBLE
            handler.removeCallbacks(hideUnlockButtonRunnable)
            handler.postDelayed(hideUnlockButtonRunnable, 2000L)
            showHud("Screen Locked")
        } else {
            binding.btnUnlockFloating.visibility = View.GONE
            setControlsVisible(true)
            showHud("Unlocked")
        }
    }

    private fun showTrackPicker(type: String, title: String) {
        val tracks = engine.listTracks(type)
        val labels = mutableListOf("Disable / Off")
        labels.addAll(tracks.map { if (it.isSelected) "✓ ${it.label}" else it.label })
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) { engine.selectTrack(type, null); showHud("$title: Off") }
                else { val sel = tracks[which - 1]; engine.selectTrack(type, sel); showHud(sel.label) }
            }
            .show()
    }

    private fun showSubtitleMenu() {
        val options = arrayOf(
            "Select Embedded Subtitle / Off",
            "Load External Subtitle (.srt / .ass / .vtt)",
            "Subtitle Delay +100 ms (${engine.currentSubDelayMs} ms)",
            "Subtitle Delay -100 ms",
            "Size Larger (${String.format(Locale.US, "%.1fx", engine.currentSubScale)})",
            "Size Smaller",
            "Move Up (${engine.currentSubPos}%)",
            "Move Down",
            "Text Color",
            "Background Box"
        )
        AlertDialog.Builder(this)
            .setTitle("Subtitles")
            .setItems(options) { _, w ->
                when (w) {
                    0 -> showTrackPicker("sub", "Subtitle Tracks")
                    1 -> subtitlePickerLauncher.launch(arrayOf("*/*"))
                    2 -> { engine.ensureMpvForAdvancedSubtitles(); showHud("Delay: ${engine.adjustSubtitleDelayMs(100)} ms") }
                    3 -> { engine.ensureMpvForAdvancedSubtitles(); showHud("Delay: ${engine.adjustSubtitleDelayMs(-100)} ms") }
                    4 -> applySubStyle(scale = (engine.currentSubScale + 0.15f).coerceAtMost(2.5f))
                    5 -> applySubStyle(scale = (engine.currentSubScale - 0.15f).coerceAtLeast(0.5f))
                    6 -> applySubStyle(pos = (engine.currentSubPos - 5).coerceAtLeast(15))
                    7 -> applySubStyle(pos = (engine.currentSubPos + 5).coerceAtMost(100))
                    8 -> {
                        val names = arrayOf("White", "Yellow", "Cyan", "Green")
                        val hexes = arrayOf("#FFFFFFFF", "#FFFFEB3B", "#FF5B8DEF", "#FF69F0AE")
                        AlertDialog.Builder(this).setTitle("Subtitle Color").setItems(names) { _, i -> applySubStyle(color = hexes[i]) }.show()
                    }
                    9 -> {
                        val names = arrayOf("Transparent", "Semi-Transparent Box", "Dark Box")
                        val hexes = arrayOf("#00000000", "#77000000", "#CC000000")
                        AlertDialog.Builder(this).setTitle("Subtitle Background").setItems(names) { _, i -> applySubStyle(back = hexes[i]) }.show()
                    }
                }
            }
            .show()
    }

    private fun applySubStyle(
        scale: Float = engine.currentSubScale,
        pos: Int = engine.currentSubPos,
        color: String = engine.currentSubColor,
        back: String = engine.currentSubBackColor
    ) {
        engine.ensureMpvForAdvancedSubtitles()
        engine.setSubtitleStyle(scale, pos, color, back)
        stateStore.saveSubScale(scale)
        stateStore.saveSubPos(pos)
        stateStore.saveSubColor(color)
        stateStore.saveSubBackColor(back)
        showHud("Subtitle style updated")
    }

    private fun toggleAbLoop() {
        when {
            engine.loopPointA < 0L -> {
                engine.loopPointA = engine.getCurrentPositionMs()
                binding.tvToolAbLabel.text = "A-?"
                showHud("Loop A: ${formatMs(engine.loopPointA)}")
            }
            engine.loopPointB <= engine.loopPointA -> {
                val b = engine.getCurrentPositionMs()
                if (b > engine.loopPointA + 500L) {
                    engine.loopPointB = b
                    binding.tvToolAbLabel.text = "AB ON"
                    showHud("A-B Repeat ON")
                } else showHud("Point B must be after A")
            }
            else -> {
                engine.loopPointA = -1L
                engine.loopPointB = -1L
                binding.tvToolAbLabel.text = "AB Repeat"
                showHud("A-B Repeat OFF")
            }
        }
    }

    private fun showSleepTimerDialog() {
        val labels = arrayOf("Off", "15 Minutes", "30 Minutes", "60 Minutes", "End of Video")
        val mins = intArrayOf(0, 15, 30, 60, -1)
        AlertDialog.Builder(this)
            .setTitle("Sleep Timer")
            .setItems(labels) { _, w ->
                sleepTimerRunnable?.let { handler.removeCallbacks(it) }
                sleepAtEndOfVideo = false
                when (val m = mins[w]) {
                    0 -> showHud("Sleep Timer Off")
                    -1 -> { sleepAtEndOfVideo = true; showHud("Sleep after video") }
                    else -> {
                        val r = Runnable { engine.setPlaying(false); showHud("Sleep Timer Paused") }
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
            binding.toolsGridBackdrop.visibility = View.GONE
            val params = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()
            enterPictureInPictureMode(params)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (stateStore.isAutoPip() && engine.isPlaying() && !isBackgroundAudioEnabled) {
            enterPipIfSupported()
        }
    }

    private fun toggleBackgroundAudio(forceOn: Boolean = false) {
        isBackgroundAudioEnabled = if (forceOn) true else !isBackgroundAudioEnabled
        if (stateStore.isRememberBgPlay()) stateStore.saveBgPlay(isBackgroundAudioEnabled)
        if (isBackgroundAudioEnabled) {
            val svc = Intent(this, BackgroundAudioService::class.java).apply {
                putExtra(BackgroundAudioService.EXTRA_TITLE, binding.tvVideoTitle.text.toString())
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc) else startService(svc)
            if (!forceOn) showHud("Background Play ON")
        } else {
            stopService(Intent(this, BackgroundAudioService::class.java))
            showHud("Background Play OFF")
        }
    }

    private fun takeScreenshot() {
        val dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: filesDir
        val outFile = File(dir, "SC_Shot_${System.currentTimeMillis()}.png")
        if (engine.captureScreenshot(outFile.absolutePath)) {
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
            showHud("Sleep Timer Reached")
            return
        }
        when (repeatMode) {
            RepeatMode.LOOP_ONE -> { engine.seekToMs(0L); engine.setPlaying(true) }
            RepeatMode.REPEAT_ALL -> playIndex((currentIndex + 1) % playlistUris.size)
            RepeatMode.SHUFFLE -> playIndex(if (playlistUris.size > 1) Random.nextInt(playlistUris.size) else 0)
            RepeatMode.OFF -> {
                if (stateStore.isAutoplayNext() && currentIndex + 1 < playlistUris.size) {
                    playIndex(currentIndex + 1)
                } else if (!stateStore.isAutoplayNext()) {
                    finish()
                }
            }
        }
    }

    private fun playNextTrack() {
        if (playlistUris.size <= 1) return
        saveCurrentResume(syncToDisk = true)
        val next = if (repeatMode == RepeatMode.SHUFFLE) Random.nextInt(playlistUris.size) else (currentIndex + 1) % playlistUris.size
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
        if (!isInPictureInPictureMode && !isBackgroundAudioEnabled) engine.setPlaying(false)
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
