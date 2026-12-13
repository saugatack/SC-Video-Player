package com.scvideoplayer.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.util.Size
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.scvideoplayer.R
import com.scvideoplayer.data.AudioItem
import com.scvideoplayer.data.MediaScannerRepository
import com.scvideoplayer.data.PlaybackStateStore
import com.scvideoplayer.data.VideoFolder
import com.scvideoplayer.data.VideoItem
import com.scvideoplayer.databinding.ActivityFolderBrowserBinding
import com.scvideoplayer.databinding.ItemMediaRowBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class FolderBrowserActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFolderBrowserBinding
    private lateinit var stateStore: PlaybackStateStore

    private var folders: List<VideoFolder> = emptyList()
    private var audioTracks: List<AudioItem> = emptyList()
    private var selectedFolder: VideoFolder? = null
    private var showAllVideosFlat = false
    private var sortMode = 0 // 0=Name, 1=Date, 2=Size, 3=Duration
    private var activeTab = 0 // 0=Video, 1=Music, 2=Settings
    private var searchQuery = ""

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshLibrary() }

    private val openFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            launchPlayer(
                uris = arrayListOf(uri.toString()),
                titles = arrayListOf(uri.lastPathSegment?.substringAfterLast('/') ?: "Video"),
                paths = arrayListOf(""),
                startIndex = 0
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFolderBrowserBinding.inflate(layoutInflater)
        setContentView(binding.root)
        stateStore = PlaybackStateStore(this)

        binding.rvMediaList.layoutManager = LinearLayoutManager(this)
        binding.rvMusicList.layoutManager = LinearLayoutManager(this)

        setupHeaderAndNav()
        buildSettingsTab()
        requestStoragePermissionsIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        if (hasStoragePermission()) refreshLibrary()
        updateFloatingPlayButton()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (activeTab == 0 && selectedFolder != null) {
            selectedFolder = null
            renderVideoTab()
        } else if (activeTab != 0) {
            switchTab(0)
        } else {
            super.onBackPressed()
        }
    }

    private fun setStyledBrandTitle() {
        val text = "SC Player"
        val span = SpannableString(text)
        span.setSpan(ForegroundColorSpan(Color.parseColor("#F2F4F8")), 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        span.setSpan(ForegroundColorSpan(Color.parseColor("#5B8DEF")), 3, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        binding.tvHeaderTitle.text = span
    }

    private fun setupHeaderAndNav() {
        setStyledBrandTitle()

        binding.btnBackFolder.setOnClickListener {
            selectedFolder = null
            renderVideoTab()
        }

        binding.btnSearchToggle.setOnClickListener {
            val nextVis = if (binding.etSearch.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            binding.etSearch.visibility = nextVis
            if (nextVis == View.GONE) {
                binding.etSearch.setText("")
                searchQuery = ""
                if (activeTab == 0) renderVideoTab() else if (activeTab == 1) renderMusicTab()
            }
        }

        binding.btnTopMore.setOnClickListener {
            val opts = arrayOf("Open Any Video File (.webm / .mkv / .rmvb)", "Refresh Library")
            AlertDialog.Builder(this)
                .setItems(opts) { _, w ->
                    when (w) {
                        0 -> openFileLauncher.launch(arrayOf("video/*", "application/octet-stream", "*/*"))
                        1 -> refreshLibrary()
                    }
                }
                .show()
        }

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim().orEmpty()
                if (activeTab == 0) renderVideoTab() else if (activeTab == 1) renderMusicTab()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.tvFilterMode.setOnClickListener {
            val modes = arrayOf("All folders", "All videos")
            AlertDialog.Builder(this)
                .setItems(modes) { _, w ->
                    showAllVideosFlat = (w == 1)
                    selectedFolder = null
                    binding.tvFilterMode.text = if (showAllVideosFlat) "All videos ▾" else "All folders ▾"
                    renderVideoTab()
                }
                .show()
        }

        binding.btnSortVideos.setOnClickListener {
            val sorts = arrayOf("Name (A–Z)", "Date (Newest)", "Size (Largest)", "Duration (Longest)")
            AlertDialog.Builder(this)
                .setTitle("Sort By")
                .setSingleChoiceItems(sorts, sortMode) { d, w ->
                    sortMode = w
                    renderVideoTab()
                    d.dismiss()
                }
                .show()
        }

        binding.fabResumeLast.setOnClickListener {
            val lastUri = stateStore.getLastPlayedUri() ?: return@setOnClickListener
            val lastTitle = stateStore.getLastPlayedTitle() ?: "Video"
            val lastPath = stateStore.getLastPlayedPath() ?: ""
            launchPlayer(arrayListOf(lastUri), arrayListOf(lastTitle), arrayListOf(lastPath), 0)
        }

        binding.btnMusicPlayAll.setOnClickListener {
            if (audioTracks.isNotEmpty()) launchMusicPlayer(0, shuffle = false)
        }
        binding.btnMusicShuffleAll.setOnClickListener {
            if (audioTracks.isNotEmpty()) launchMusicPlayer(0, shuffle = true)
        }

        binding.navVideo.setOnClickListener { switchTab(0) }
        binding.navMusic.setOnClickListener { switchTab(1) }
        binding.navSettings.setOnClickListener { switchTab(2) }
    }

    private fun switchTab(tab: Int) {
        activeTab = tab
        binding.tabVideoContainer.visibility = if (tab == 0) View.VISIBLE else View.GONE
        binding.tabMusicContainer.visibility = if (tab == 1) View.VISIBLE else View.GONE
        binding.tabSettingsContainer.visibility = if (tab == 2) View.VISIBLE else View.GONE

        binding.ivNavVideo.setBackgroundResource(if (tab == 0) R.drawable.bg_nav_pill else 0)
        binding.ivNavMusic.setBackgroundResource(if (tab == 1) R.drawable.bg_nav_pill else 0)
        binding.ivNavSettings.setBackgroundResource(if (tab == 2) R.drawable.bg_nav_pill else 0)

        val white = ContextCompat.getColor(this, R.color.sc_text_primary)
        val grey = ContextCompat.getColor(this, R.color.sc_text_secondary)
        binding.tvNavVideo.setTextColor(if (tab == 0) white else grey)
        binding.tvNavMusic.setTextColor(if (tab == 1) white else grey)
        binding.tvNavSettings.setTextColor(if (tab == 2) white else grey)

        if (tab != 0 || selectedFolder == null) {
            binding.btnBackFolder.visibility = View.GONE
            setStyledBrandTitle()
        }
        updateFloatingPlayButton()
        if (tab == 1) renderMusicTab()
        if (tab == 2) buildSettingsTab()
    }

    private fun updateFloatingPlayButton() {
        val show = activeTab == 0 && stateStore.isShowFloatingPlayBtn() && !stateStore.getLastPlayedUri().isNullOrBlank()
        binding.fabResumeLast.visibility = if (show) View.VISIBLE else View.GONE
        binding.navMusic.visibility = if (stateStore.isShowMusicTab()) View.VISIBLE else View.GONE
    }

    private fun hasStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStoragePermissionsIfNeeded() {
        if (hasStoragePermission()) {
            refreshLibrary()
        } else {
            val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
            } else {
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            permissionLauncher.launch(perms)
        }
    }

    private fun refreshLibrary() {
        lifecycleScope.launch {
            folders = MediaScannerRepository.loadFolders(this@FolderBrowserActivity)
            audioTracks = MediaScannerRepository.loadAudioTracks(this@FolderBrowserActivity)
            if (selectedFolder != null) {
                selectedFolder = folders.find { it.name == selectedFolder?.name }
            }
            renderVideoTab()
            renderMusicTab()
            updateFloatingPlayButton()
        }
    }

    private fun sortVideos(list: List<VideoItem>): List<VideoItem> = when (sortMode) {
        1 -> list.sortedByDescending { it.dateModified }
        2 -> list.sortedByDescending { it.sizeBytes }
        3 -> list.sortedByDescending { it.durationMs }
        else -> list.sortedBy { it.title.lowercase() }
    }

    private fun renderVideoTab() {
        val q = searchQuery.lowercase()
        val folder = selectedFolder
        if (folder != null) {
            binding.btnBackFolder.visibility = View.VISIBLE
            binding.tvHeaderTitle.text = folder.name
            val vids = sortVideos(if (q.isEmpty()) folder.videos else folder.videos.filter { it.title.lowercase().contains(q) })
            binding.rvMediaList.adapter = VideoAdapter(vids) { idx -> openVideoList(vids, idx) }
        } else if (showAllVideosFlat || q.isNotEmpty()) {
            binding.btnBackFolder.visibility = View.GONE
            setStyledBrandTitle()
            val all = folders.flatMap { it.videos }
            val vids = sortVideos(if (q.isEmpty()) all else all.filter { it.title.lowercase().contains(q) })
            binding.rvMediaList.adapter = VideoAdapter(vids) { idx -> openVideoList(vids, idx) }
        } else {
            binding.btnBackFolder.visibility = View.GONE
            setStyledBrandTitle()
            binding.rvMediaList.adapter = FolderAdapter(folders) { clicked ->
                selectedFolder = clicked
                renderVideoTab()
            }
        }
    }

    private fun renderMusicTab() {
        val q = searchQuery.lowercase()
        val filtered = if (q.isEmpty()) audioTracks else audioTracks.filter { it.title.lowercase().contains(q) }
        binding.tvMusicCount.text = "${filtered.size} songs"
        binding.rvMusicList.adapter = AudioAdapter(filtered) { idx ->
            val realIdx = audioTracks.indexOf(filtered[idx]).coerceAtLeast(0)
            launchMusicPlayer(realIdx, shuffle = false)
        }
    }

    private fun openVideoList(vids: List<VideoItem>, idx: Int) {
        launchPlayer(
            uris = ArrayList(vids.map { it.uri.toString() }),
            titles = ArrayList(vids.map { it.title }),
            paths = ArrayList(vids.map { it.filePath ?: "" }),
            startIndex = idx,
            folderName = vids.getOrNull(idx)?.folderName
        )
    }

    private fun launchPlayer(
        uris: ArrayList<String>,
        titles: ArrayList<String>,
        paths: ArrayList<String>,
        startIndex: Int,
        folderName: String? = null
    ) {
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putStringArrayListExtra(PlayerActivity.EXTRA_URIS, uris)
            putStringArrayListExtra(PlayerActivity.EXTRA_TITLES, titles)
            putStringArrayListExtra(PlayerActivity.EXTRA_PATHS, paths)
            putExtra(PlayerActivity.EXTRA_INDEX, startIndex)
            if (folderName != null) putExtra(PlayerActivity.EXTRA_FOLDER, folderName)
        }
        startActivity(intent)
    }

    private fun launchMusicPlayer(startIndex: Int, shuffle: Boolean) {
        val intent = Intent(this, MusicPlayerActivity::class.java).apply {
            putStringArrayListExtra(MusicPlayerActivity.EXTRA_URIS, ArrayList(audioTracks.map { it.uri.toString() }))
            putStringArrayListExtra(MusicPlayerActivity.EXTRA_TITLES, ArrayList(audioTracks.map { it.title }))
            putStringArrayListExtra(MusicPlayerActivity.EXTRA_ARTISTS, ArrayList(audioTracks.map { it.artist }))
            putExtra(MusicPlayerActivity.EXTRA_INDEX, startIndex)
            putExtra(MusicPlayerActivity.EXTRA_SHUFFLE, shuffle)
        }
        startActivity(intent)
    }

    // ---- Built-in Settings Tab (Matches Arc Player Settings Screenshots) ----
    private fun buildSettingsTab() {
        val root = binding.settingsListRoot
        root.removeAllViews()

        addSectionHeader(root, "Playback")

        val resumeLabels = arrayOf("Always resume", "Ask every time", "Never")
        addClickableSetting(root, "Resume playback", resumeLabels[stateStore.getResumeMode()]) {
            AlertDialog.Builder(this)
                .setTitle("Resume playback")
                .setSingleChoiceItems(resumeLabels, stateStore.getResumeMode()) { d, w ->
                    stateStore.setResumeMode(w)
                    buildSettingsTab()
                    d.dismiss()
                }
                .show()
        }

        val orientLabels = arrayOf("Auto rotate (Sensor)", "Landscape", "Portrait")
        addClickableSetting(root, "Default screen orientation", orientLabels[stateStore.getDefaultOrientation()]) {
            AlertDialog.Builder(this)
                .setTitle("Default screen orientation")
                .setSingleChoiceItems(orientLabels, stateStore.getDefaultOrientation()) { d, w ->
                    stateStore.setDefaultOrientation(w)
                    buildSettingsTab()
                    d.dismiss()
                }
                .show()
        }

        addClickableSetting(root, "Fast forward and rewind time", "${stateStore.getSeekSeconds()}s") {
            SettingsDialogHelper.showSeekTimePicker(this, stateStore) { buildSettingsTab() }
        }

        addClickableSetting(root, "Hold screen (1-finger) speed", String.format(Locale.US, "%.2gx", stateStore.getHoldSpeed())) {
            SettingsDialogHelper.showHoldSpeedPicker(this, stateStore) { buildSettingsTab() }
        }

        val decLabels = arrayOf("Auto Smart (Best for .webm & all formats)", "HW (Media3)", "HW+ (libmpv)", "SW (libmpv)")
        addClickableSetting(root, "Default decoder", decLabels[stateStore.getPreferredDecoderPref()]) {
            AlertDialog.Builder(this)
                .setTitle("Default decoder")
                .setSingleChoiceItems(decLabels, stateStore.getPreferredDecoderPref()) { d, w ->
                    stateStore.setPreferredDecoderPref(w)
                    buildSettingsTab()
                    d.dismiss()
                }
                .show()
        }

        addToggleSetting(root, "Remember brightness", "When off, video follows system brightness", stateStore.isRememberBrightness()) {
            stateStore.setRememberBrightness(it)
        }
        addToggleSetting(root, "Remember background play", "Keep background play enabled for all videos", stateStore.isRememberBgPlay()) {
            stateStore.setRememberBgPlay(it)
        }
        addToggleSetting(root, "Remember aspect ratio", "Remember aspect ratio for all videos", stateStore.isRememberAspect()) {
            stateStore.setRememberAspect(it)
        }
        addToggleSetting(root, "Remember speed", "Remember playback speed for all videos", stateStore.isRememberSpeed()) {
            stateStore.setRememberSpeed(it)
        }
        addToggleSetting(root, "Autoplay next", "Play next video in folder automatically", stateStore.isAutoplayNext()) {
            stateStore.setAutoplayNext(it)
        }
        addToggleSetting(root, "Auto PiP", "Enter Picture-in-Picture when switching apps", stateStore.isAutoPip()) {
            stateStore.setAutoPip(it)
        }
        addToggleSetting(root, "Display during playback", "Show Clock & Battery percentage in player", stateStore.isShowClockBattery()) {
            stateStore.setShowClockBattery(it)
        }
        addToggleSetting(root, "Gesture control", "Swipe controls for brightness, volume, and seek", stateStore.isGesturesEnabled()) {
            stateStore.setGesturesEnabled(it)
        }
        addToggleSetting(root, "Show subtitles", "Show subtitles by default", stateStore.isShowSubtitlesByDefault()) {
            stateStore.setShowSubtitlesByDefault(it)
        }

        addSectionHeader(root, "Display & Music")
        addToggleSetting(root, "Music", "Show Music tab in bottom bar", stateStore.isShowMusicTab()) {
            stateStore.setShowMusicTab(it)
            updateFloatingPlayButton()
        }
        addToggleSetting(root, "Show floating play button", "Tap floating play button to resume last video", stateStore.isShowFloatingPlayBtn()) {
            stateStore.setShowFloatingPlayBtn(it)
            updateFloatingPlayButton()
        }

        addSectionHeader(root, "Storage")
        addClickableSetting(root, "Clear resume history", "Reset all saved video timestamps") {
            stateStore.clearResumeHistory()
            Toast.makeText(this, "Resume history cleared", Toast.LENGTH_SHORT).show()
            updateFloatingPlayButton()
        }
    }

    private fun addSectionHeader(parent: LinearLayout, title: String) {
        parent.addView(TextView(this).apply {
            text = title
            setTextColor(ContextCompat.getColor(context, R.color.sc_text_secondary))
            textSize = 13f
            setPadding(0, 26, 0, 8)
        })
    }

    private fun addClickableSetting(parent: LinearLayout, title: String, subtitle: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 18, 0, 18)
            setOnClickListener { onClick() }
        }
        row.addView(TextView(this).apply {
            text = title
            setTextColor(ContextCompat.getColor(context, R.color.sc_text_primary))
            textSize = 15.5f
        })
        row.addView(TextView(this).apply {
            text = subtitle
            setTextColor(ContextCompat.getColor(context, R.color.sc_text_secondary))
            textSize = 13f
            setPadding(0, 3, 0, 0)
        })
        parent.addView(row)
    }

    private fun addToggleSetting(parent: LinearLayout, title: String, subtitle: String, initial: Boolean, onChanged: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 16, 0, 16)
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(TextView(this).apply {
            text = title
            setTextColor(ContextCompat.getColor(context, R.color.sc_text_primary))
            textSize = 15.5f
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            setTextColor(ContextCompat.getColor(context, R.color.sc_text_secondary))
            textSize = 12.5f
            setPadding(0, 3, 12, 0)
        })
        val sw = Switch(this).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, checked -> onChanged(checked) }
        }
        row.addView(textCol)
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        parent.addView(row)
    }

    // ---- Adapters ----
    private inner class FolderAdapter(
        private val items: List<VideoFolder>,
        private val onClick: (VideoFolder) -> Unit
    ) : RecyclerView.Adapter<FolderAdapter.VH>() {
        inner class VH(val b: ItemMediaRowBinding) : RecyclerView.ViewHolder(b.root)
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemMediaRowBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        override fun getItemCount() = items.size
        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            val isLastFolder = item.name == stateStore.getLastPlayedFolder()
            holder.b.ivThumb.layoutParams.width = (54 * resources.displayMetrics.density).toInt()
            holder.b.ivThumb.layoutParams.height = (46 * resources.displayMetrics.density).toInt()
            holder.b.ivThumb.setBackgroundColor(Color.TRANSPARENT)
            holder.b.ivThumb.setImageResource(R.drawable.ic_folder)
            holder.b.tvTitle.text = item.name
            holder.b.tvTitle.setTextColor(ContextCompat.getColor(this@FolderBrowserActivity, if (isLastFolder) R.color.sc_accent else R.color.sc_text_primary))
            holder.b.tvSubtitle.text = "${item.videos.size} video${if (item.videos.size == 1) "" else "s"}"
            holder.b.btnRowMore.visibility = View.GONE
            holder.b.root.setOnClickListener { onClick(item) }
        }
    }

    private inner class VideoAdapter(
        private val items: List<VideoItem>,
        private val onClick: (Int) -> Unit
    ) : RecyclerView.Adapter<VideoAdapter.VH>() {
        inner class VH(val b: ItemMediaRowBinding) : RecyclerView.ViewHolder(b.root)
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemMediaRowBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        override fun getItemCount() = items.size
        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            val uriStr = item.uri.toString()
            val resumeMs = stateStore.getPosition(uriStr, item.filePath, item.title)
            val savedDur = stateStore.getSavedDuration(uriStr, item.filePath, item.title)
            val dur = if (item.durationMs > 0L) item.durationMs else savedDur
            val isLast = uriStr == stateStore.getLastPlayedUri()

            holder.b.tvTitle.text = item.title
            holder.b.tvTitle.setTextColor(ContextCompat.getColor(this@FolderBrowserActivity, if (isLast || resumeMs > 2_000L) R.color.sc_accent else R.color.sc_text_primary))
            holder.b.tvSubtitle.text = when {
                resumeMs > 2_000L && dur > 0L -> "${formatMs(resumeMs)} / ${formatMs(dur)}"
                resumeMs > 2_000L -> "Resume ${formatMs(resumeMs)}"
                dur > 0L -> formatMs(dur)
                else -> item.extension
            }
            holder.b.tvSubtitle.setTextColor(ContextCompat.getColor(this@FolderBrowserActivity, if (resumeMs > 2_000L) R.color.sc_accent else R.color.sc_text_secondary))
            holder.b.ivThumb.setImageResource(R.mipmap.ic_launcher)

            lifecycleScope.launch {
                val bmp = loadVideoThumb(item)
                if (bmp != null) holder.b.ivThumb.setImageBitmap(bmp)
            }
            holder.b.root.setOnClickListener { onClick(position) }
            holder.b.btnRowMore.setOnClickListener { showVideoItemMenu(item) }
        }
    }

    private inner class AudioAdapter(
        private val items: List<AudioItem>,
        private val onClick: (Int) -> Unit
    ) : RecyclerView.Adapter<AudioAdapter.VH>() {
        inner class VH(val b: ItemMediaRowBinding) : RecyclerView.ViewHolder(b.root)
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemMediaRowBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        override fun getItemCount() = items.size
        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.b.ivThumb.layoutParams.width = (48 * resources.displayMetrics.density).toInt()
            holder.b.ivThumb.layoutParams.height = (48 * resources.displayMetrics.density).toInt()
            holder.b.ivThumb.setPadding(24, 24, 24, 24)
            holder.b.ivThumb.setImageResource(R.drawable.ic_music_note)
            holder.b.tvTitle.text = item.title
            holder.b.tvSubtitle.text = "${item.artist} • ${formatMs(item.durationMs)}"
            holder.b.btnRowMore.visibility = View.GONE
            holder.b.root.setOnClickListener { onClick(position) }
        }
    }

    private fun showVideoItemMenu(item: VideoItem) {
        val opts = arrayOf("Properties", "Share")
        AlertDialog.Builder(this)
            .setTitle(item.title)
            .setItems(opts) { _, w ->
                when (w) {
                    0 -> {
                        val sizeMb = String.format(Locale.US, "%.2f MB", item.sizeBytes / (1024.0 * 1024.0))
                        AlertDialog.Builder(this)
                            .setTitle("Properties")
                            .setMessage("File: ${item.title}\nFormat: ${item.extension}\nSize: $sizeMb\nPath: ${item.filePath ?: item.uri}")
                            .setPositiveButton("OK", null)
                            .show()
                    }
                    1 -> {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "video/*"
                            putExtra(Intent.EXTRA_STREAM, item.uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(share, "Share video"))
                    }
                }
            }
            .show()
    }

    private suspend fun loadVideoThumb(item: VideoItem): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                contentResolver.loadThumbnail(item.uri, Size(232, 132), null)
            } else {
                @Suppress("DEPRECATION")
                ThumbnailUtils.createVideoThumbnail(item.filePath ?: return@runCatching null, MediaStore.Images.Thumbnails.MINI_KIND)
            }
        }.getOrNull()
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
