package com.scvideoplayer.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class VideoItem(
    val id: Long,
    val title: String,
    val folderName: String,
    val uri: Uri,
    val filePath: String?,
    val durationMs: Long,
    val sizeBytes: Long,
    val extension: String
)

data class VideoFolder(
    val name: String,
    val videos: List<VideoItem>
)

object MediaScannerRepository {
    val ALL_VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "3gp", "flv", "m4v", "wmv",
        "rmvb", "rm", "ts", "m2ts", "mts", "mpeg", "mpg", "vob", "ogv",
        "divx", "f4v", "asf", "wtv", "3g2", "mpe"
    )

    suspend fun loadFolders(context: Context): List<VideoFolder> = withContext(Dispatchers.IO) {
        val grouped = LinkedHashMap<String, MutableList<VideoItem>>()
        val seenKeys = HashSet<String>()

        // 1. Standard Android Video MediaStore
        queryMediaStoreVideos(context, grouped, seenKeys)

        // 2. Also scan MediaStore.Files for exotic formats Android ignores (rmvb, flv, ts, wmv, unindexed webm)
        queryAllVideoExtensionsFromFiles(context, grouped, seenKeys)

        grouped.entries
            .map { VideoFolder(it.key, it.value) }
            .sortedBy { it.name.lowercase() }
    }

    private fun queryMediaStoreVideos(
        context: Context,
        grouped: LinkedHashMap<String, MutableList<VideoItem>>,
        seenKeys: HashSet<String>
    ) {
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATA
        )
        val sortOrder = "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
        runCatching {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val bucketCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val dataCol = cursor.getColumnIndex(MediaStore.Video.Media.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(nameCol) ?: "Video_$id"
                    val folder = cursor.getString(bucketCol) ?: "Internal Storage"
                    val duration = cursor.getLong(durCol)
                    val size = cursor.getLong(sizeCol)
                    val path = if (dataCol >= 0) cursor.getString(dataCol) else null
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    val ext = title.substringAfterLast('.', "VID").uppercase()

                    val dedupKey = path?.lowercase() ?: uri.toString()
                    if (seenKeys.add(dedupKey)) {
                        grouped.getOrPut(folder) { mutableListOf() }
                            .add(VideoItem(id, title, folder, uri, path, duration, size, ext))
                    }
                }
            }
        }
    }

    private fun queryAllVideoExtensionsFromFiles(
        context: Context,
        grouped: LinkedHashMap<String, MutableList<VideoItem>>,
        seenKeys: HashSet<String>
    ) {
        val filesUri = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATA
        )
        runCatching {
            context.contentResolver.query(
                filesUri,
                projection,
                "${MediaStore.Files.FileColumns.SIZE} > 0",
                null,
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
                val dataCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)

                while (cursor.moveToNext()) {
                    val path = if (dataCol >= 0) cursor.getString(dataCol) else null
                    val rawName = if (nameCol >= 0) cursor.getString(nameCol) else null
                    val title = rawName ?: path?.substringAfterLast('/') ?: continue
                    val extLower = title.substringAfterLast('.', "").lowercase()
                    if (extLower !in ALL_VIDEO_EXTENSIONS) continue

                    val id = cursor.getLong(idCol)
                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                    val uri = ContentUris.withAppendedId(filesUri, id)
                    val dedupKey = path?.lowercase() ?: uri.toString()
                    if (!seenKeys.add(dedupKey)) continue

                    val folder = path?.let { File(it).parentFile?.name } ?: "Other Videos"
                    grouped.getOrPut(folder) { mutableListOf() }
                        .add(VideoItem(id, title, folder, uri, path, 0L, size, extLower.uppercase()))
                }
            }
        }
    }
}
