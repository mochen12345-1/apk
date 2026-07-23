@file:JvmName("FileSaveHelper")

package com.viaimgdloader55

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.webkit.MimeTypeMap

sealed class SaveResult {
    data class Success(val uri: Uri) : SaveResult()
    data class Skipped(val reason: String) : SaveResult()
    data class Failed(val error: String) : SaveResult()
}

object FileSaveHelper {

    private const val TAG = "FileSaveHelper"
    private const val IMAGE_DIR = "Download/K40Browser"
    private const val VIDEO_DIR = "Download/K40Browser/Videos"

    /** 检测是否 GIF（通过文件头） */
    fun isGif(bytes: ByteArray): Boolean {
        return bytes.size > 6 &&
            bytes[0] == 0x47.toByte() && // G
            bytes[1] == 0x49.toByte() && // I
            bytes[2] == 0x46.toByte()    // F
    }

    /** 从文件名推断 MIME 类型 */
    fun detectMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "avif" -> "image/avif"
            "svg", "svgz" -> "image/svg+xml"
            "ico" -> "image/x-icon"
            "heif", "heic" -> "image/heif"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "3gp" -> "video/3gp"
            else -> {
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                mime ?: "image/png"
            }
        }
    }

    /** 保存图片 — 原始字节直存，不 decode/re-encode，保持原始格式 */
    suspend fun saveImage(
        context: Context,
        bytes: ByteArray,
        isBig: Boolean
    ): SaveResult = withContext(Dispatchers.IO) {
        Log.d(TAG, "saveImage called, bytes=${bytes.size}, isBig=$isBig")
        if (bytes.isEmpty()) {
            Log.e(TAG, "saveImage: empty data")
            return@withContext SaveResult.Failed("empty data")
        }

        // GIF 检测：直接保存原始字节
        if (isGif(bytes)) {
            val name = "动图_${System.currentTimeMillis()}.gif"
            Log.d(TAG, "saveImage: detected GIF, saving raw bytes as $name")
            return@withContext saveRawBytes(context, bytes, name, "image/gif")
        }

        // 非 GIF：也直接保存原始字节（不 decode/re-encode 为 PNG）
        // 扩展名使用常见的图片格式
        val prefix = if (isBig) "大图" else "小图"
        val fileName = "${prefix}_${System.currentTimeMillis()}.jpg"
        return@withContext saveRawBytes(context, bytes, fileName, detectMimeType(fileName))
    }

    /** 保存单张图片（长按保存）— 原始字节直存 */
    suspend fun saveSingleImage(
        context: Context,
        bytes: ByteArray,
        fileName: String? = null
    ): SaveResult = withContext(Dispatchers.IO) {
        Log.d(TAG, "saveSingleImage called, bytes=${bytes.size}")
        if (bytes.isEmpty()) {
            Log.e(TAG, "saveSingleImage: empty data")
            return@withContext SaveResult.Failed("empty data")
        }

        val actualName = fileName ?: "图片_${System.currentTimeMillis()}.jpg"
        return@withContext saveRawBytes(context, bytes, actualName, detectMimeType(actualName))
    }

    /** 保存原始字节（不经过 Bitmap 解码，保持原始格式） */
    suspend fun saveRawBytes(
        context: Context,
        bytes: ByteArray,
        fileName: String,
        mimeType: String
    ): SaveResult = withContext(Dispatchers.IO) {
        Log.d(TAG, "saveRawBytes called, bytes=${bytes.size}, fileName=$fileName, mimeType=$mimeType")
        try {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, IMAGE_DIR)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            Log.d(TAG, "saveRawBytes: inserting MediaStore Downloads")
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri == null) {
                Log.e(TAG, "saveRawBytes: MediaStore insert returned null")
                return@withContext SaveResult.Failed("MediaStore insert failed")
            }
            Log.d(TAG, "saveRawBytes: insert success, uri=$uri")
            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
                out.flush()
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            Log.d(TAG, "saveRawBytes: success")
            SaveResult.Success(uri)
        } catch (e: Exception) {
            Log.e(TAG, "saveRawBytes: exception=${e.message}", e)
            SaveResult.Failed(e.message ?: "unknown error")
        }
    }

    /** Direct byte save for video (no Bitmap decoding needed) */
    suspend fun saveVideoBytes(
        context: Context,
        bytes: ByteArray,
        fileName: String
    ): SaveResult = withContext(Dispatchers.IO) {
        Log.d(TAG, "saveVideoBytes called, bytes=${bytes.size}, fileName=$fileName")
        val mimeType = detectMimeType(fileName)

        try {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, VIDEO_DIR)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
            }
            Log.d(TAG, "saveVideoBytes: inserting MediaStore Downloads")
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri == null) {
                Log.e(TAG, "saveVideoBytes: MediaStore insert returned null")
                return@withContext SaveResult.Failed("MediaStore insert failed")
            }
            Log.d(TAG, "saveVideoBytes: insert success, uri=$uri")
            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
                out.flush()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            Log.d(TAG, "saveVideoBytes: success")
            SaveResult.Success(uri)
        } catch (e: Exception) {
            Log.e(TAG, "saveVideoBytes: exception=${e.message}", e)
            SaveResult.Failed(e.message ?: "unknown error")
        }
    }
}
