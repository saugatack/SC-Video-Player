package com.scvideoplayer.engine

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

data class WebmProbeResult(
    val isMatroskaOrWebm: Boolean,
    val hasCues: Boolean,
    val headerDurationMs: Long,
    val scannedDurationMs: Long,
    val clusterOffsets: List<Pair<Long, Long>>
) {
    val needsMpvFallback: Boolean
        get() = isMatroskaOrWebm && (!hasCues || headerDurationMs <= 0L)
}

object WebmClusterScanner {
    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_INFO = 0x1549A966L
    private const val ID_TIMECODE_SCALE = 0x2AD7B1L
    private const val ID_DURATION = 0x4489L
    private const val ID_CUES = 0x1C53BB6BL
    private const val ID_CLUSTER = 0x1F43B675L
    private const val ID_CLUSTER_TIME = 0xE7L

    suspend fun probeUri(context: Context, uri: Uri, filePath: String?): WebmProbeResult =
        withContext(Dispatchers.IO) {
            if (!filePath.isNullOrBlank()) {
                runCatching {
                    RandomAccessFile(filePath, "r").use { raf ->
                        return@withContext scanChannel(raf.channel)
                    }
                }
            }
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    FileInputStream(pfd.fileDescriptor).use { fis ->
                        return@withContext scanChannel(fis.channel)
                    }
                }
            }
            WebmProbeResult(false, true, -1L, -1L, emptyList())
        }

    private fun scanChannel(ch: FileChannel): WebmProbeResult {
        val clusters = mutableListOf<Pair<Long, Long>>()
        var hasCues = false
        var timecodeScaleNs = 1_000_000L
        var headerDurationMs = -1L
        var maxClusterMs = -1L

        val fileLen = ch.size()
        if (fileLen < 16L) return WebmProbeResult(false, true, -1L, -1L, emptyList())

        ch.position(0L)
        val firstId = readElementId(ch)
        if (firstId != ID_EBML) {
            return WebmProbeResult(false, true, -1L, -1L, emptyList())
        }
        val ebmlSize = readVintSize(ch)
        if (ebmlSize < 0 || ch.position() + ebmlSize >= fileLen) {
            return WebmProbeResult(true, false, -1L, -1L, emptyList())
        }
        ch.position(ch.position() + ebmlSize)

        val segId = readElementId(ch)
        if (segId != ID_SEGMENT) {
            return WebmProbeResult(true, false, -1L, -1L, emptyList())
        }
        readVintSize(ch)

        var clusterSteps = 0
        while (ch.position() < fileLen - 4 && clusterSteps < 60_000) {
            val elemPos = ch.position()
            val id = readElementId(ch)
            val size = readVintSize(ch)
            if (id <= 0L) break

            when (id) {
                ID_CUES -> {
                    hasCues = true
                    if (size > 0 && ch.position() + size <= fileLen) {
                        ch.position(ch.position() + size)
                    } else break
                }
                ID_INFO -> {
                    if (size <= 0) break
                    val end = (ch.position() + size).coerceAtMost(fileLen)
                    while (ch.position() < end - 2) {
                        val subId = readElementId(ch)
                        val subSize = readVintSize(ch)
                        if (subId <= 0L || subSize < 0L || ch.position() + subSize > end) break
                        when (subId) {
                            ID_TIMECODE_SCALE -> timecodeScaleNs = readUInt(ch, subSize.toInt())
                            ID_DURATION -> {
                                val raw = readFloat(ch, subSize.toInt())
                                if (raw > 0.0) {
                                    headerDurationMs = ((raw * timecodeScaleNs) / 1_000_000.0).toLong()
                                }
                            }
                            else -> ch.position(ch.position() + subSize)
                        }
                    }
                    ch.position(end)
                }
                ID_CLUSTER -> {
                    clusterSteps++
                    val clusterStart = ch.position()
                    val clusterEnd = if (size > 0 && clusterStart + size <= fileLen) clusterStart + size else -1L
                    val scanLimit = (clusterStart + 64L).coerceAtMost(fileLen)
                    while (ch.position() < scanLimit) {
                        val subId = readElementId(ch)
                        val subSize = readVintSize(ch)
                        if (subId == ID_CLUSTER_TIME && subSize in 1..8) {
                            val tc = readUInt(ch, subSize.toInt())
                            val ms = (tc * timecodeScaleNs) / 1_000_000L
                            clusters.add(ms to elemPos)
                            if (ms > maxClusterMs) maxClusterMs = ms
                            break
                        } else if (subId > 0L && subSize >= 0L) {
                            ch.position((ch.position() + subSize).coerceAtMost(fileLen))
                        } else break
                    }
                    if (clusterEnd > 0L) ch.position(clusterEnd) else break
                }
                else -> {
                    if (size <= 0L || ch.position() + size > fileLen) break
                    ch.position(ch.position() + size)
                }
            }
        }

        return WebmProbeResult(
            isMatroskaOrWebm = true,
            hasCues = hasCues,
            headerDurationMs = headerDurationMs,
            scannedDurationMs = maxClusterMs,
            clusterOffsets = clusters
        )
    }

    private fun readByte(ch: FileChannel): Int {
        val buf = ByteBuffer.allocate(1)
        val n = ch.read(buf)
        return if (n <= 0) -1 else (buf.get(0).toInt() and 0xFF)
    }

    private fun readElementId(ch: FileChannel): Long {
        val first = readByte(ch)
        if (first <= 0) return -1L
        var mask = 0x80
        var len = 1
        while (len <= 4 && (first and mask) == 0) {
            mask = mask shr 1
            len++
        }
        var value = first.toLong()
        for (i in 1 until len) {
            val b = readByte(ch)
            if (b < 0) return -1L
            value = (value shl 8) or b.toLong()
        }
        return value
    }

    private fun readVintSize(ch: FileChannel): Long {
        val first = readByte(ch)
        if (first <= 0) return -1L
        var mask = 0x80
        var len = 1
        while (len <= 8 && (first and mask) == 0) {
            mask = mask shr 1
            len++
        }
        var value = (first and (mask - 1)).toLong()
        var allOnes = (value == (mask - 1).toLong())
        for (i in 1 until len) {
            val b = readByte(ch)
            if (b < 0) return -1L
            if (b != 0xFF) allOnes = false
            value = (value shl 8) or b.toLong()
        }
        return if (allOnes) -1L else value
    }

    private fun readUInt(ch: FileChannel, bytes: Int): Long {
        var v = 0L
        repeat(bytes) {
            val b = readByte(ch)
            if (b < 0) return v
            v = (v shl 8) or b.toLong()
        }
        return v
    }

    private fun readFloat(ch: FileChannel, bytes: Int): Double = when (bytes) {
        4 -> java.lang.Float.intBitsToFloat(readUInt(ch, 4).toInt()).toDouble()
        8 -> java.lang.Double.longBitsToDouble(readUInt(ch, 8))
        else -> -1.0
    }
}
