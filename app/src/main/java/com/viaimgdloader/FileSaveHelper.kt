package com.viaimgdloader55

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed class SaveResult {
    data class Success(val uri: Uri) : SaveResult()
    data class Skipped(val reason: String) : SaveResult()
    data class Failed(val error: String) : SaveResult()
}

object FileSaveHelper {

    private const val TAG = "FileSaveHelper"
    private const val IMAGE_DIR = "Download/ImageDownloader"
    private const val VIDEO_DIR = "Download/ImageDownloader"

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

        // GIF 检测：直接保存原始字节，不转 PNG
        if (isGif(bytes)) {
            val name = "动图_${System.currentTimeMillis()}.gif"
            Log.d(TAG, "saveImage: detected GIF, saving raw bytes as $name")
            return@withContext saveRawBytes(context, bytes, name, "image/gif")
        }

        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bitmap == null) {
            Log.e(TAG, "saveImage: bitmap decode failed")
            return@withContext SaveResult.Failed("decode failed")
        }
        val prefix = if (isBig) "大图" else "小图"
        val fileName = "${prefix}_${System.currentTimeMillis()}.png"
        Log.d(TAG, "saveImage: fileName=$fileName")

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "image/png")
                    put(MediaStore.Downloads.RELATIVE_PATH, IMAGE_DIR)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                Log.d(TAG, "saveImage: inserting MediaStore Downloads, RELATIVE_PATH=$IMAGE_DIR")
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri == null) {
                    Log.e(TAG, "saveImage: MediaStore insert returned null")
                    bitmap.recycle()
                    return@withContext SaveResult.Failed("MediaStore insert failed")
                }
                Log.d(TAG, "saveImage: MediaStore insert success, uri=$uri")
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.flush()
                    Log.d(TAG, "saveImage: compressed and flushed")
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                bitmap.recycle()
                Log.d(TAG, "saveImage: success")
                SaveResult.Success(uri)
            } else {
                bitmap.recycle()
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val file = java.io.File(dir, "ImageDownloader/$fileName")
                Log.d(TAG, "saveImage: fallback file path=${file.absolutePath}")
                file.parentFile?.mkdirs()
                val out = java.io.FileOutputStream(file)
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.close()
                Log.d(TAG, "saveImage: fallback success")
                SaveResult.Success(Uri.fromFile(file))
            }
        } catch (e: Exception) {
            Log.e(TAG, "saveImage: exception=${e.message}", e)
            bitmap.recycle()
            SaveResult.Failed(e.message ?: "unknown error")
        }
    }

    suspend fun saveSingleImage(
        context: Context,
        bytes: ByteArray
    ): SaveResult = withContext(Dispatchers.IO) {
        Log.d(TAG, "saveSingleImage called, bytes=${bytes.size}")
        if (bytes.isEmpty()) {
            Log.e(TAG, "saveSingleImage: empty data")
            return@withContext SaveResult.Failed("empty data")
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bitmap == null) {
            Log.e(TAG, "saveSingleImage: bitmap decode failed")
            return@withContext SaveResult.Failed("decode failed")
        }
        val fileName = "图片_${System.currentTimeMillis()}.png"
        Log.d(TAG, "saveSingleImage: fileName=$fileName")

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "image/png")
                    put(MediaStore.Downloads.RELATIVE_PATH, IMAGE_DIR)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                Log.d(TAG, "saveSingleImage: inserting MediaStore Downloads")
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri == null) {
                    Log.e(TAG, "saveSingleImage: MediaStore insert returned null")
                    bitmap.recycle()
                    return@withContext SaveResult.Failed("MediaStore insert failed")
                }
                Log.d(TAG, "saveSingleImage: insert success, uri=$uri")
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.flush()
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                bitmap.recycle()
                Log.d(TAG, "saveSingleImage: success")
                SaveResult.Success(uri)
            } else {
                bitmap.recycle()
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val file = java.io.File(dir, "ImageDownloader/$fileName")
                Log.d(TAG, "saveSingleImage: fallback path=${file.absolutePath}")
                file.parentFile?.mkdirs()
                val out = java.io.FileOutputStream(file)
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.close()
                Log.d(TAG, "saveSingleImage: fallback success")
                SaveResult.Success(Uri.fromFile(file))
            }
        } catch (e: Exception) {
            Log.e(TAG, "saveSingleImage: exception=${e.message}", e)
            bitmap.recycle()
            SaveResult.Failed(e.message ?: "unknown error")
        }
    }

    fun isGif(bytes: ByteArray): Boolean {
        return bytes.size > 6 &&
            bytes[0] == 0x47.toByte() && // G
            bytes[1] == 0x49.toByte() && // I
            bytes[2] == 0x46.toByte()    // F
    }

    /** Save raw bytes directly (no Bitmap decode — preserves GIF animation) */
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
        val mimeType = when {
            fileName.endsWith(".mp4") -> "video/mp4"
            fileName.endsWith(".webm") -> "video/webm"
            fileName.endsWith(".3gp") -> "video/3gp"
            else -> "video/mp4"
        }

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
