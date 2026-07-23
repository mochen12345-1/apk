package com.viaimgdloader55

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import android.webkit.CookieManager
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ConcurrentHashMap

enum class DownloadStatus(val value: Int) {
    DOWNLOADING(0),
    COMPLETED(1),
    FAILED(2);

    companion object {
        fun fromValue(v: Int) = entries.find { it.value == v } ?: FAILED
    }
}

data class DownloadRecord(
    val id: String,
    val url: String,
    val fileName: String,
    val filePath: String,
    val mimeType: String,
    val status: DownloadStatus,
    val progress: Int,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val timestamp: Long
)

class VideoDownloadManager(private val context: Context) {
    companion object {
        private const val TAG = "VideoDLManager"
        private const val PREFS_NAME = "video_downloads"
        private const val KEY_RECORDS = "records"
        private const val VIDEO_DIR = "Download/K40Browser/Videos"
        private var instance: VideoDownloadManager? = null

        fun getInstance(context: Context): VideoDownloadManager {
            if (instance == null) {
                instance = VideoDownloadManager(context.applicationContext)
            }
            return instance!!
        }
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val records = CopyOnWriteArrayList<DownloadRecord>()
    private val recordsLock = Any()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val listeners = CopyOnWriteArrayList<DownloadListener>()
    var currentReferer: String = ""

    init {
        loadRecords()
    }

    interface DownloadListener {
        fun onProgressChanged(record: DownloadRecord)
        fun onStatusChanged(record: DownloadRecord)
    }

    fun addListener(listener: DownloadListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: DownloadListener) {
        listeners.remove(listener)
    }

    fun getAllRecords(): List<DownloadRecord> = records.toList()

    fun getRecord(id: String): DownloadRecord? = records.find { it.id == id }

    fun deleteRecord(id: String) {
        records.removeAll { it.id == id }
        activeJobs[id]?.cancel()
        activeJobs.remove(id)
        saveRecords()
    }

    fun deleteCompletedFile(record: DownloadRecord) {
        try {
            val path = record.filePath
            if (path.isNotEmpty()) {
                val file = File(path)
                if (file.exists()) {
                    // 如果是 M3U8 文件夹，删除整个目录
                    if (file.name.equals("playlist.m3u8", ignoreCase = true)) {
                        file.parentFile?.deleteRecursively()
                    } else {
                        file.delete()
                    }
                }
            }
        } catch (_: Exception) {}
        // 也尝试通过 MediaStore 删除（兼容旧版本合并文件）
        deleteFileFromMediaStore(record.fileName)
    }

    private fun deleteFileFromMediaStore(fileName: String) {
        try {
            val resolver = context.contentResolver
            val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ?"
            val args = arrayOf(fileName)
            resolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI, selection, args)
        } catch (_: Exception) {}
    }

    fun startDownload(url: String, fileName: String, referer: String = "") {
        Log.d(TAG, "startDownload: url=$url fileName=$fileName referer=$referer")
        currentReferer = referer
        val id = UUID.randomUUID().toString()
        val record = DownloadRecord(
            id = id,
            url = url,
            fileName = fileName,
            filePath = "",
            mimeType = getMimeType(fileName),
            status = DownloadStatus.DOWNLOADING,
            progress = 0,
            totalBytes = 0,
            downloadedBytes = 0,
            timestamp = System.currentTimeMillis()
        )
        records.add(0, record)
        saveRecords()
        notifyProgress(record)

        val job = CoroutineScope(Dispatchers.IO).launch {
            try {
                downloadAndSave(record)
            } catch (e: Exception) {
                Log.e(TAG, "Download failed", e)
                synchronized(recordsLock) {
                    val idx = records.indexOfFirst { it.id == id }
                    if (idx >= 0) {
                        records[idx] = records[idx].copy(status = DownloadStatus.FAILED)
                        saveRecords()
                        notifyStatusChanged(records[idx])
                    }
                }
            } finally {
                activeJobs.remove(id)
            }
        }
        activeJobs[id] = job
    }

    private suspend fun downloadAndSave(record: DownloadRecord) {
        val id = record.id
        val urlStr = record.url
        Log.d(TAG, "downloadAndSave start: id=$id url=$urlStr")

        if (urlStr.contains(".m3u8", ignoreCase = true)) {
            Log.d(TAG, "URL has .m3u8 extension, delegate to downloadM3u8")
            downloadM3u8(record)
            return
        }

        val url = URL(urlStr)
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 15000
        conn.readTimeout = 120000
        conn.setRequestProperty("User-Agent",
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.6099.144 Mobile Safari/537.36")
        conn.setRequestProperty("Accept", "*/*")
        val referer = currentReferer.ifEmpty { urlStr.substringBeforeLast("/") }
        conn.setRequestProperty("Referer", referer)
        val cookies = CookieManager.getInstance().getCookie(urlStr)
        if (!cookies.isNullOrEmpty()) conn.setRequestProperty("Cookie", cookies)
        conn.connect()

        val responseCode = conn.responseCode
        val totalBytes = conn.contentLength.toLong()
        val contentType = conn.contentType ?: "unknown"
        Log.d(TAG, "HTTP response: code=$responseCode contentType=$contentType totalBytes=$totalBytes")

        if (responseCode != 200) {
            Log.w(TAG, "Non-200 response: $responseCode for $urlStr")
            markFailed(id, "HTTP $responseCode")
            return
        }

        val inputStream = conn.inputStream
        val buffer = ByteArray(8192)
        val outputStream = ByteArrayOutputStream()
        var downloaded: Long = 0
        var bytesRead: Int

        // 先读取前 8KB 检查是否为 M3U8 内容（CDN 代理的 m3u8 URL 可能不含 .m3u8 后缀）
        val peekBuffer = ByteArray(8192)
        val peeked = inputStream.read(peekBuffer)
        Log.d(TAG, "Peek read $peeked bytes")
        if (peeked > 0) {
            outputStream.write(peekBuffer, 0, peeked)
            downloaded += peeked
        }

        val peekStr = String(peekBuffer, 0, minOf(maxOf(peeked, 0), 200), Charsets.UTF_8)
        val isActuallyM3u8 = peeked > 0 && peekStr.contains("#EXTM3U")
        Log.d(TAG, "M3U8 sniff: isActuallyM3u8=$isActuallyM3u8 peekPrefix=${peekStr.take(50)}")

        if (isActuallyM3u8) {
            Log.d(TAG, "Detected M3U8 content via sniffing, delegating to downloadM3u8")
            inputStream.close()
            val sniffRecord = record.copy(url = urlStr)
            downloadM3u8(sniffRecord)
            return
        }

        // 非 M3U8：继续下载剩余内容
        var remainingRead = 0
        while (inputStream.read(buffer).also { bytesRead = it } != -1) {
            if (!isActive(id)) return
            outputStream.write(buffer, 0, bytesRead)
            downloaded += bytesRead
            remainingRead += bytesRead
            val progress = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt() else 0
            updateProgress(id, progress, totalBytes, downloaded)
        }
        inputStream.close()
        Log.d(TAG, "Downloaded remaining: $remainingRead bytes, total output: ${outputStream.size()} bytes")

        val bytes = outputStream.toByteArray()
        Log.d(TAG, "Final bytes: ${bytes.size} (empty=${bytes.isEmpty()})")
        if (bytes.isEmpty()) {
            markFailed(id, "下载内容为空")
            return
        }
        val fileName = record.fileName
        val savedPath = saveBytesToFile(bytes, fileName)
        Log.d(TAG, "saveBytesToFile result: $savedPath")

        synchronized(recordsLock) {
            if (savedPath != null) {
                val idx = records.indexOfFirst { it.id == id }
                if (idx >= 0) {
                    records[idx] = records[idx].copy(
                        status = DownloadStatus.COMPLETED,
                        progress = 100,
                        totalBytes = bytes.size.toLong(),
                        downloadedBytes = bytes.size.toLong(),
                        filePath = savedPath
                    )
                    saveRecords()
                    notifyStatusChanged(records[idx])
                }
            } else {
                Log.w(TAG, "saveBytesToFile returned null, download marked as failed")
                markFailed(id, "保存文件失败")
            }
        }
    }

    private fun parseM3u8Segments(m3u8Text: String, playlistUrl: String): List<String> {
        val baseUrl = playlistUrl.substringBeforeLast("/")
        val lines = m3u8Text.split("\n")
        val segments = mutableListOf<String>()
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            segments.add(if (trimmed.startsWith("http")) trimmed else "$baseUrl/$trimmed")
        }
        return segments
    }

    private suspend fun downloadM3u8(record: DownloadRecord) {
        val id = record.id
        Log.d(TAG, "downloadM3u8 start: url=${record.url}")
        try {
            var playlistBytes = downloadChunk(record.url)
            if (playlistBytes == null) {
                Log.w(TAG, "downloadM3u8: failed to download initial playlist")
                markFailed(id, "无法获取 m3u8 列表")
                return
            }
            Log.d(TAG, "downloadM3u8: initial playlist size=${playlistBytes.size}")

            var currentPlaylistUrl = record.url
            var text = String(playlistBytes, Charsets.UTF_8)

            // 处理 master 播放列表 → 子播放列表
            if (text.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
                Log.d(TAG, "Detected master playlist, looking for sub-playlist")
                val baseUrl = currentPlaylistUrl.substringBeforeLast("/")
                val lines = text.split("\n")
                var resolvedSubPlaylist: String? = null
                var highestBandwidth = -1L
                for (i in lines.indices) {
                    val line = lines[i].trim()
                    if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                        val bwMatch = Regex("BANDWIDTH=(\\d+)", RegexOption.IGNORE_CASE).find(line)
                        val bw = bwMatch?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                        if (bw >= highestBandwidth && i + 1 < lines.size) {
                            val urlLine = lines[i + 1].trim()
                            if (urlLine.isNotEmpty() && !urlLine.startsWith("#")) {
                                resolvedSubPlaylist = if (urlLine.startsWith("http")) urlLine else "$baseUrl/$urlLine"
                                highestBandwidth = bw
                            }
                        }
                    }
                }
                if (resolvedSubPlaylist == null) {
                    markFailed(id, "master 播放列表中无子列表")
                    return
                }
                Log.d(TAG, "Resolved sub-playlist: $resolvedSubPlaylist (bandwidth=$highestBandwidth)")
                playlistBytes = downloadChunk(resolvedSubPlaylist)
                if (playlistBytes == null) {
                    markFailed(id, "无法下载子播放列表")
                    return
                }
                currentPlaylistUrl = resolvedSubPlaylist
                text = String(playlistBytes, Charsets.UTF_8)
                Log.d(TAG, "downloadM3u8: sub-playlist size=${playlistBytes.size}")
            }

            if (!text.contains("#EXTM3U")) {
                Log.w(TAG, "downloadM3u8: content does not contain #EXTM3U")
                markFailed(id, "无效的 m3u8 列表")
                return
            }

            // 创建本地文件夹
            val folderName = record.fileName.removeSuffix(".mp4")
            val dir: File
            val isQ = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
            if (isQ) {
                // API 29+ 仍然可以使用 File API 访问 Download 目录（大多数设备兼容）
                @Suppress("DEPRECATION")
                val parent = android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS)
                dir = File(parent, "K40Browser/$folderName")
            } else {
                @Suppress("DEPRECATION")
                val parent = android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS)
                dir = File(parent, "K40Browser/$folderName")
            }
            dir.mkdirs()
            if (!dir.exists()) {
                markFailed(id, "无法创建下载目录")
                return
            }
            Log.d(TAG, "downloadM3u8: folder=$dir")

            // 解析 TS 分片 URL
            val baseUrl = currentPlaylistUrl.substringBeforeLast("/")
            val lines = text.split("\n")
            val segmentUrls = mutableListOf<String>()
            val segmentNames = mutableListOf<String>()
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                // 提取文件名用于本地保存
                val segName = trimmed.substringAfterLast("/").substringBefore("?")
                val segUrl = if (trimmed.startsWith("http")) trimmed else "$baseUrl/$trimmed"
                segmentUrls.add(segUrl)
                segmentNames.add(if (segName.isNotEmpty()) segName else "seg_${segmentUrls.size - 1}.ts")
            }
            Log.d(TAG, "Parsed ${segmentUrls.size} segment URLs from M3U8 playlist")

            if (segmentUrls.isEmpty()) {
                markFailed(id, "m3u8 列表中无可下载的分段")
                return
            }

            // 检查并下载 AES-128 密钥文件
            val keyUriMatch = Regex("#EXT-X-KEY:.*?URI=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(text)
            if (keyUriMatch != null) {
                val keyUri = keyUriMatch.groupValues[1]
                val keyUrl = if (keyUri.startsWith("http")) keyUri else "$baseUrl/$keyUri"
                Log.d(TAG, "Found encryption key: $keyUrl")
                val keyBytes = downloadChunk(keyUrl)
                if (keyBytes != null) {
                    File(dir, "key").writeBytes(keyBytes)
                    Log.d(TAG, "Key saved: ${keyBytes.size} bytes")
                } else {
                    Log.w(TAG, "Failed to download key file")
                }
            }

            // 重写 M3U8 内容为本地相对路径
            val sb = StringBuilder()
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    sb.append(line).append("\n")
                } else {
                    // 用本地文件名替换原路径
                    val segName = trimmed.substringAfterLast("/").substringBefore("?")
                    val localName = if (segName.isNotEmpty()) segName else "seg_${segmentUrls.size - 1}.ts"
                    sb.append(localName).append("\n")
                }
            }
            val localM3u8Text = sb.toString()

            // 先保存 M3U8 文件
            val playlistFile = File(dir, "playlist.m3u8")
            FileOutputStream(playlistFile).use { it.write(localM3u8Text.toByteArray(Charsets.UTF_8)) }

            // 下载 TS 分片
            val totalSegments = segmentUrls.size
            var downloadedSegments = 0
            var segSuccess = 0

            for (i in segmentUrls.indices) {
                if (!isActive(id)) return
                val segUrl = segmentUrls[i]
                val segName = segmentNames[i]
                val seg = downloadChunk(segUrl)
                if (seg != null) {
                    val segFile = File(dir, segName)
                    FileOutputStream(segFile).use { it.write(seg) }
                    segSuccess++
                } else {
                    Log.w(TAG, "Segment $i download returned null: ${segUrl.take(100)}")
                }
                downloadedSegments++
                val progress = (downloadedSegments * 100) / totalSegments
                updateProgress(id, progress, totalSegments.toLong(), downloadedSegments.toLong())
            }
            Log.d(TAG, "downloadM3u8: $segSuccess/$totalSegments segments OK")

            if (segSuccess == 0) {
                markFailed(id, "所有分段下载失败")
                return
            }

            val savedPath = playlistFile.absolutePath
            Log.d(TAG, "downloadM3u8: saved to folder $dir")

            synchronized(recordsLock) {
                val idx = records.indexOfFirst { it.id == id }
                if (idx >= 0) {
                    records[idx] = records[idx].copy(
                        status = DownloadStatus.COMPLETED,
                        progress = 100,
                        totalBytes = 0,
                        downloadedBytes = 0,
                        filePath = savedPath
                    )
                    saveRecords()
                    notifyStatusChanged(records[idx])
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "m3u8 download error", e)
            markFailed(id, e.message ?: "未知错误")
        }
    }

    private fun downloadChunk(urlStr: String): ByteArray? {
        return try {
            val url = URL(urlStr)
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 15000
            conn.readTimeout = 60000
            conn.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.6099.144 Mobile Safari/537.36")
            conn.setRequestProperty("Accept", "*/*")
            val referer = currentReferer.ifEmpty { urlStr.substringBeforeLast("/") }
            conn.setRequestProperty("Referer", referer)
            val cookies = CookieManager.getInstance().getCookie(urlStr)
            if (!cookies.isNullOrEmpty()) conn.setRequestProperty("Cookie", cookies)
            conn.connect()
            val responseCode = conn.responseCode
            val contentLength = conn.contentLength
            if (responseCode != 200) {
                Log.w(TAG, "downloadChunk: HTTP $responseCode for ${urlStr.take(100)}")
                return null
            }
            val bytes = conn.inputStream.readBytes()
            Log.d(TAG, "downloadChunk: ${bytes.size} bytes from ${urlStr.take(80)}")
            bytes
        } catch (e: Exception) {
            Log.e(TAG, "chunk error: ${urlStr.take(100)}", e)
            null
        }
    }

    private fun saveBytesToFile(bytes: ByteArray, fileName: String): String? {
        Log.d(TAG, "saveBytesToFile: fileName=$fileName bytes=${bytes.size}")
        return try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = android.content.ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, getMimeType(fileName))
                    put(MediaStore.Downloads.RELATIVE_PATH, VIDEO_DIR)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri == null) {
                    Log.w(TAG, "saveBytesToFile: MediaStore insert returned null")
                    return null
                }
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: run {
                    Log.w(TAG, "saveBytesToFile: openOutputStream returned null")
                    return null
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                val savedPath = uri.toString()
                Log.d(TAG, "saveBytesToFile: saved to $savedPath")
                savedPath
            } else {
                @Suppress("DEPRECATION")
                val dir = android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS)
                val file = File(dir, "K40Browser/$fileName")
                file.parentFile?.mkdirs()
                FileOutputStream(file).use { it.write(bytes) }
                val savedPath = file.absolutePath
                Log.d(TAG, "saveBytesToFile: saved to $savedPath")
                savedPath
            }
        } catch (e: Exception) {
            Log.e(TAG, "saveBytesToFile error", e)
            null
        }
    }

    private fun getMimeType(fileName: String): String {
        return when {
            fileName.endsWith(".mp4") -> "video/mp4"
            fileName.endsWith(".webm") -> "video/webm"
            fileName.endsWith(".ts") -> "video/mp2t"
            fileName.endsWith(".3gp") -> "video/3gp"
            fileName.endsWith(".mkv") -> "video/x-matroska"
            fileName.endsWith(".flv") -> "video/x-flv"
            fileName.endsWith(".avi") -> "video/x-msvideo"
            fileName.endsWith(".mov") -> "video/quicktime"
            else -> "video/mp4"
        }
    }

    private fun isActive(id: String): Boolean {
        return activeJobs.containsKey(id) && records.any { it.id == id && it.status == DownloadStatus.DOWNLOADING }
    }

    private fun updateProgress(id: String, progress: Int, totalBytes: Long, downloadedBytes: Long) {
        synchronized(recordsLock) {
            val idx = records.indexOfFirst { it.id == id }
            if (idx >= 0) {
                records[idx] = records[idx].copy(
                    progress = progress,
                    totalBytes = totalBytes,
                    downloadedBytes = downloadedBytes
                )
                notifyProgress(records[idx])
            }
        }
    }

    private fun markFailed(id: String, error: String) {
        synchronized(recordsLock) {
            val idx = records.indexOfFirst { it.id == id }
            if (idx >= 0) {
                records[idx] = records[idx].copy(
                    status = DownloadStatus.FAILED,
                    progress = 0
                )
                saveRecords()
                notifyStatusChanged(records[idx])
            }
        }
    }

    private fun notifyProgress(record: DownloadRecord) {
        val copy = record
        listeners.forEach { it.onProgressChanged(copy) }
    }

    private fun notifyStatusChanged(record: DownloadRecord) {
        val copy = record
        listeners.forEach { it.onStatusChanged(copy) }
    }

    private fun loadRecords() {
        try {
            val json = prefs.getString(KEY_RECORDS, null) ?: return
            val arr = JSONArray(json)
            records.clear()
            val limit = minOf(arr.length(), 50) // 限制最多 50 条，防止启动时大 JSON 解析卡顿
            for (i in 0 until limit) {
                val obj = arr.getJSONObject(i)
                records.add(DownloadRecord(
                    id = obj.getString("id"),
                    url = obj.getString("url"),
                    fileName = obj.getString("fileName"),
                    filePath = obj.getString("filePath"),
                    mimeType = obj.optString("mimeType", ""),
                    status = DownloadStatus.fromValue(obj.getInt("status")),
                    progress = obj.getInt("progress"),
                    totalBytes = obj.getLong("totalBytes"),
                    downloadedBytes = obj.getLong("downloadedBytes"),
                    timestamp = obj.getLong("timestamp")
                ))
            }
        } catch (e: Exception) {
            Log.e(TAG, "loadRecords error", e)
        }
    }

    private fun saveRecords() {
        try {
            val arr = JSONArray()
            for (r in records) {
                val obj = JSONObject().apply {
                    put("id", r.id)
                    put("url", r.url)
                    put("fileName", r.fileName)
                    put("filePath", r.filePath)
                    put("mimeType", r.mimeType)
                    put("status", r.status.value)
                    put("progress", r.progress)
                    put("totalBytes", r.totalBytes)
                    put("downloadedBytes", r.downloadedBytes)
                    put("timestamp", r.timestamp)
                }
                arr.put(obj)
            }
            prefs.edit().putString(KEY_RECORDS, arr.toString()).apply()
        } catch (e: Exception) {
            Log.e(TAG, "saveRecords error", e)
        }
    }

    fun cancelDownload(id: String) {
        activeJobs[id]?.cancel()
        activeJobs.remove(id)
    }

    fun retryDownload(id: String) {
        val record = getRecord(id) ?: return
        if (record.status != DownloadStatus.FAILED) return
        records.removeAll { it.id == id }
        saveRecords()
        startDownload(record.url, record.fileName)
    }
}
