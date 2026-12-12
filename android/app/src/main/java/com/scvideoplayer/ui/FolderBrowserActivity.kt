package com.scvideoplayer.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.scvideoplayer.R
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
    private var selectedFolder: VideoFolder? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshLibrary()
    }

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
        binding.btnRefresh.setOnClickListener { refreshLibrary() }
        binding.btnOpenAnyFile.setOnClickListener {
            openFileLauncher.launch(arrayOf("video/*", "application/octet-stream", "*/*"))
        }
        binding.btnBackFolder.setOnClickListener {
            selectedFolder = null
            renderCurrentView()
        }

        requestStoragePermissionsIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        if (hasStoragePermission()) refreshLibrary()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (selectedFolder != null) {
            selectedFolder = null
            renderCurrentView()
        } else {
            super.onBackPressed()
        }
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
            if (selectedFolder != null) {
                selectedFolder = folders.find { it.name == selectedFolder?.name }
            }
            renderCurrentView()
        }
    }

    private fun renderCurrentView() {
        val folder = selectedFolder
        if (folder == null) {
            binding.btnBackFolder.visibility = View.GONE
            binding.tvHeaderTitle.text = "SC Video Player"
            binding.tvStatusBanner.text = "${folders.size} folders found • Use Open File for any .webm"
            binding.rvMediaList.adapter = FolderAdapter(folders) { clicked ->
                selectedFolder = clicked
                renderCurrentView()
            }
        } else {
            binding.btnBackFolder.visibility = View.VISIBLE
            binding.tvHeaderTitle.text = folder.name
            binding.tvStatusBanner.text = "${folder.videos.size} videos in ${folder.name}"
            binding.rvMediaList.adapter = VideoAdapter(folder.videos) { idx ->
                launchPlayer(
                    uris = ArrayList(folder.videos.map { it.uri.toString() }),
                    titles = ArrayList(folder.videos.map { it.title }),
                    paths = ArrayList(folder.videos.map { it.filePath ?: "" }),
                    startIndex = idx
                )
            }
        }
    }

    private fun launchPlayer(
        uris: ArrayList<String>,
        titles: ArrayList<String>,
        paths: ArrayList<String>,
        startIndex: Int
    ) {
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putStringArrayListExtra(PlayerActivity.EXTRA_URIS, uris)
            putStringArrayListExtra(PlayerActivity.EXTRA_TITLES, titles)
            putStringArrayListExtra(PlayerActivity.EXTRA_PATHS, paths)
            putExtra(PlayerActivity.EXTRA_INDEX, startIndex)
        }
        startActivity(intent)
    }

    private inner class FolderAdapter(
        private val items: List<VideoFolder>,
        private val onClick: (VideoFolder) -> Unit
    ) : RecyclerView.Adapter<FolderAdapter.VH>() {

        inner class VH(val b: ItemMediaRowBinding) : RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemMediaRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.b.ivThumb.setImageResource(R.mipmap.ic_launcher)
            holder.b.tvTitle.text = item.name
            holder.b.tvSubtitle.text = "${item.videos.size} video(s)"
            holder.b.tvBadge.text = "FOLDER"
            holder.b.root.setOnClickListener { onClick(item) }
        }
    }

    private inner class VideoAdapter(
        private val items: List<VideoItem>,
        private val onClick: (Int) -> Unit
    ) : RecyclerView.Adapter<VideoAdapter.VH>() {

        inner class VH(val b: ItemMediaRowBinding) : RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemMediaRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.b.tvTitle.text = item.title
            val resumeMs = stateStore.getPosition(item.uri.toString())
            val sizeMb = item.sizeBytes / (1024.0 * 1024.0)
            val resumeText = if (resumeMs > 2_000L) " • Resume ${formatMs(resumeMs)}" else ""
            holder.b.tvSubtitle.text = String.format(Locale.US, "%.1f MB%s", sizeMb, resumeText)
            holder.b.tvBadge.text = if (item.durationMs > 0) formatMs(item.durationMs) else "WEBM"
            holder.b.ivThumb.setImageResource(R.mipmap.ic_launcher)

            lifecycleScope.launch {
                val bmp = loadVideoThumb(item)
                if (bmp != null) holder.b.ivThumb.setImageBitmap(bmp)
            }
            holder.b.root.setOnClickListener { onClick(position) }
        }
    }

    private suspend fun loadVideoThumb(item: VideoItem): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                contentResolver.loadThumbnail(item.uri, Size(160, 100), null)
            } else {
                @Suppress("DEPRECATION")
                ThumbnailUtils.createVideoThumbnail(
                    item.filePath ?: return@runCatching null,
                    MediaStore.Images.Thumbnails.MINI_KIND
                )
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
