package com.scvideoplayer.ui

import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.scvideoplayer.R
import com.scvideoplayer.data.PlaybackStateStore
import com.scvideoplayer.databinding.ActivityMusicPlayerBinding
import java.util.Locale
import kotlin.random.Random

class MusicPlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URIS = "music_uris"
        const val EXTRA_TITLES = "music_titles"
        const val EXTRA_ARTISTS = "music_artists"
        const val EXTRA_INDEX = "music_index"
        const val EXTRA_SHUFFLE = "music_shuffle"
    }

    private lateinit var binding: ActivityMusicPlayerBinding
    private lateinit var store: PlaybackStateStore
    private var player: ExoPlayer? = null
    private var equalizer: Equalizer? = null

    private var uris = ArrayList<String>()
    private var titles = ArrayList<String>()
    private var artists = ArrayList<String>()
    private var currentIndex = 0
    private var shuffleOn = false
    private var repeatOne = false
    private var currentSpeed = 1.0f
    private var isDragging = false

    private val handler = Handler(Looper.getMainLooper())
    private var sleepRunnable: Runnable? = null

    private val tick = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && !isDragging) {
                val pos = p.currentPosition.coerceAtLeast(0L)
                val dur = p.duration.coerceAtLeast(0L)
                binding.tvMusicCur.text = formatMs(pos)
                binding.tvMusicDur.text = formatMs(dur)
                if (dur > 0L) binding.musicSeekBar.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
                binding.btnMusicPlayPause.setImageResource(if (p.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            }
            handler.postDelayed(this, 400L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMusicPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        store = PlaybackStateStore(this)

        uris = intent.getStringArrayListExtra(EXTRA_URIS) ?: arrayListOf()
        titles = intent.getStringArrayListExtra(EXTRA_TITLES) ?: arrayListOf()
        artists = intent.getStringArrayListExtra(EXTRA_ARTISTS) ?: arrayListOf()
        currentIndex = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(0, (uris.size - 1).coerceAtLeast(0))
        shuffleOn = intent.getBooleanExtra(EXTRA_SHUFFLE, false)

        if (uris.isEmpty()) { finish(); return }

        player = ExoPlayer.Builder(this).build().apply {
            addListener(object : Player.Listener {
                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    if (audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                        runCatching {
                            equalizer?.release()
                            equalizer = Equalizer(0, audioSessionId)
                        }
                    }
                }
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        if (repeatOne) { seekTo(0); play() } else playNext()
                    }
                }
            })
        }

        setupControls()
        playTrack(currentIndex)
        handler.post(tick)
    }

    private fun setupControls() {
        binding.btnMusicBack.setOnClickListener { finish() }
        binding.btnMusicPlayPause.setOnClickListener {
            player?.let { if (it.isPlaying) it.pause() else it.play() }
        }
        binding.btnMusicPrev.setOnClickListener {
            if (currentIndex > 0) playTrack(currentIndex - 1) else player?.seekTo(0)
        }
        binding.btnMusicNext.setOnClickListener { playNext() }
        binding.btnMusicBack10.setOnClickListener {
            val sec = store.getSeekSeconds()
            player?.let { it.seekTo((it.currentPosition - sec * 1000L).coerceAtLeast(0L)) }
        }
        binding.btnMusicFwd10.setOnClickListener {
            val sec = store.getSeekSeconds()
            player?.let { it.seekTo(it.currentPosition + sec * 1000L) }
        }
        binding.btnMusicShuffle.setOnClickListener {
            shuffleOn = !shuffleOn
            binding.btnMusicShuffle.alpha = if (shuffleOn) 1.0f else 0.45f
            Toast.makeText(this, if (shuffleOn) "Shuffle ON" else "Shuffle OFF", Toast.LENGTH_SHORT).show()
        }
        binding.btnMusicRepeat.setOnClickListener {
            repeatOne = !repeatOne
            binding.btnMusicRepeat.alpha = if (repeatOne) 1.0f else 0.45f
            Toast.makeText(this, if (repeatOne) "Repeat One" else "Repeat Off", Toast.LENGTH_SHORT).show()
        }
        binding.btnMusicSpeed.setOnClickListener {
            SettingsDialogHelper.showCustomSpeedDialog(this, currentSpeed, store) { spd ->
                currentSpeed = spd
                player?.playbackParameters = PlaybackParameters(spd)
                binding.tvMusicSpeedLabel.text = String.format(Locale.US, "%.2gx", spd)
            }
        }
        binding.btnMusicEq.setOnClickListener {
            val names = arrayOf("Flat", "Bass Boost", "Vocal", "Treble", "Cinema")
            AlertDialog.Builder(this)
                .setTitle("Audio Equalizer")
                .setItems(names) { _, w ->
                    runCatching {
                        val eq = equalizer ?: return@setItems
                        eq.enabled = w != 0
                        val bands = eq.numberOfBands.toInt()
                        val maxL = eq.bandLevelRange[1].toInt()
                        for (b in 0 until bands) {
                            val lv = when (w) {
                                1 -> if (b <= 1) (maxL * 0.7).toInt() else 0
                                2 -> if (b in 1..(bands - 2)) (maxL * 0.5).toInt() else 0
                                3 -> if (b >= bands - 2) (maxL * 0.65).toInt() else 0
                                4 -> (maxL * 0.35).toInt()
                                else -> 0
                            }
                            eq.setBandLevel(b.toShort(), lv.toShort())
                        }
                    }
                    Toast.makeText(this, "EQ: ${names[w]}", Toast.LENGTH_SHORT).show()
                }
                .show()
        }
        binding.btnMusicTimer.setOnClickListener {
            val labels = arrayOf("Off", "15 Minutes", "30 Minutes", "60 Minutes")
            val mins = intArrayOf(0, 15, 30, 60)
            AlertDialog.Builder(this)
                .setTitle("Sleep Timer")
                .setItems(labels) { _, w ->
                    sleepRunnable?.let { handler.removeCallbacks(it) }
                    if (mins[w] > 0) {
                        val r = Runnable { player?.pause() }
                        sleepRunnable = r
                        handler.postDelayed(r, mins[w] * 60_000L)
                        Toast.makeText(this, "Sleep in ${mins[w]}m", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Sleep Timer Off", Toast.LENGTH_SHORT).show()
                    }
                }
                .show()
        }

        binding.musicSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = player?.duration ?: 0L
                    if (dur > 0L) binding.tvMusicCur.text = formatMs((dur * p) / 1000L)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { isDragging = true }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                isDragging = false
                val dur = player?.duration ?: 0L
                if (dur > 0L && sb != null) player?.seekTo((dur * sb.progress) / 1000L)
            }
        })
    }

    private fun playTrack(idx: Int) {
        if (idx !in uris.indices) return
        currentIndex = idx
        binding.tvMusicTitle.text = titles.getOrElse(idx) { "Audio" }
        binding.tvMusicArtist.text = artists.getOrElse(idx) { "<unknown>" }
        player?.apply {
            setMediaItem(MediaItem.fromUri(Uri.parse(uris[idx])))
            prepare()
            playbackParameters = PlaybackParameters(currentSpeed)
            play()
        }
    }

    private fun playNext() {
        if (uris.size <= 1) return
        val next = if (shuffleOn) Random.nextInt(uris.size) else (currentIndex + 1) % uris.size
        playTrack(next)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        runCatching { equalizer?.release() }
        player?.release()
    }

    private fun formatMs(ms: Long): String {
        val total = (ms / 1000L).coerceAtLeast(0L)
        val m = total / 60L
        val s = total % 60L
        return String.format(Locale.US, "%02d:%02d", m, s)
    }
}
