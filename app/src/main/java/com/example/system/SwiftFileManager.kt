package com.example.system

import android.app.WallpaperManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

data class SwiftFileSummary(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val mimeType: String?,
    val uri: Uri? = null
)

/**
 * Android File & Storage Assistant
 * Operates natively with MediaStore, Storage Access Framework (SAF),
 * and Android WallpaperManager.
 */
object SwiftFileManager {

    private const val TAG = "SwiftFileManager"

    /**
     * Scans accessible media and public documents (Downloads, Documents, Pictures)
     * matching a search keyword without demanding invasive permissions.
     */
    fun searchRecentFiles(context: Context, query: String = "", limit: Int = 10): List<SwiftFileSummary> {
        val results = mutableListOf<SwiftFileSummary>()

        // 1. Check Downloads folder directly
        try {
            val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (downloadDir.exists() && downloadDir.isDirectory) {
                downloadDir.listFiles()?.filter { file ->
                    file.isFile && (query.isBlank() || file.name.contains(query, ignoreCase = true))
                }?.sortedByDescending { it.lastModified() }?.take(limit)?.forEach { file ->
                    results.add(
                        SwiftFileSummary(
                            name = file.name,
                            path = file.absolutePath,
                            sizeBytes = file.length(),
                            mimeType = getMimeType(file.name)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error scanning downloads directory: ${e.message}")
        }

        // 2. Query MediaStore Images for recent screenshots and pictures
        try {
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DATE_MODIFIED
            )
            val selection = if (query.isNotBlank()) "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?" else null
            val selectionArgs = if (query.isNotBlank()) arrayOf("%$query%") else null
            val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} DESC"

            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)

                while (cursor.moveToNext() && results.size < limit) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "image_${id}.jpg"
                    val size = cursor.getLong(sizeCol)
                    val uri = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString())
                    results.add(
                        SwiftFileSummary(
                            name = name,
                            path = uri.toString(),
                            sizeBytes = size,
                            mimeType = "image/*",
                            uri = uri
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error querying MediaStore images: ${e.message}")
        }

        return results.distinctBy { it.name }
    }

    /**
     * Reads the text content of a URI (e.g. from Storage Access Framework or file path).
     */
    fun readTextFromUri(context: Context, uri: Uri, maxChars: Int = 10_000): String {
        return try {
            val contentResolver: ContentResolver = context.contentResolver
            contentResolver.openInputStream(uri)?.use { inputStream ->
                BufferedReader(InputStreamReader(inputStream)).use { reader ->
                    val sb = StringBuilder()
                    var line = reader.readLine()
                    while (line != null && sb.length < maxChars) {
                        sb.append(line).append("\n")
                        line = reader.readLine()
                    }
                    if (sb.length >= maxChars) sb.append("\n...[Truncated for length]")
                    sb.toString()
                }
            } ?: "Unable to open file stream."
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read text from URI: ${e.message}", e)
            "Error reading file: ${e.localizedMessage}"
        }
    }

    /**
     * Decodes a Bitmap from a content URI safely with downsampling.
     */
    fun loadBitmapFromUri(context: Context, uri: Uri, maxDimension: Int = 1024): Bitmap? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val options = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                BitmapFactory.decodeStream(input, null, options)

                val (w, h) = options.outWidth to options.outHeight
                var inSampleSize = 1
                while (w / inSampleSize > maxDimension || h / inSampleSize > maxDimension) {
                    inSampleSize *= 2
                }

                context.contentResolver.openInputStream(uri)?.use { stream2 ->
                    val decodeOptions = BitmapFactory.Options().apply {
                        this.inSampleSize = inSampleSize
                    }
                    BitmapFactory.decodeStream(stream2, null, decodeOptions)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error decoding bitmap from URI: ${e.message}", e)
            null
        }
    }

    /**
     * Sets a Bitmap as the device wallpaper (Home screen, Lock screen, or both)
     * using the official Android WallpaperManager API.
     */
    fun setWallpaper(context: Context, bitmap: Bitmap, which: Int = WallpaperManager.FLAG_SYSTEM): Boolean {
        return try {
            val wallpaperManager = WallpaperManager.getInstance(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                wallpaperManager.setBitmap(bitmap, null, true, which)
            } else {
                wallpaperManager.setBitmap(bitmap)
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error applying wallpaper: ${e.message}", e)
            false
        }
    }

    /**
     * Finds and loads the most recent screenshot/photo on device as a Bitmap for Gemini Vision.
     */
    fun findLatestScreenshot(context: Context): Bitmap? {
        val files = searchRecentFiles(context, "screenshot", limit = 1)
        val target = files.firstOrNull() ?: searchRecentFiles(context, "", limit = 1).firstOrNull()
        return if (target?.uri != null) {
            loadBitmapFromUri(context, target.uri)
        } else if (target?.path != null) {
            try {
                BitmapFactory.decodeFile(target.path)
            } catch (e: Exception) {
                null
            }
        } else null
    }

    private fun getMimeType(fileName: String): String {
        return when {
            fileName.endsWith(".pdf", ignoreCase = true) -> "application/pdf"
            fileName.endsWith(".txt", ignoreCase = true) -> "text/plain"
            fileName.endsWith(".kt", ignoreCase = true) -> "text/x-kotlin"
            fileName.endsWith(".py", ignoreCase = true) -> "text/x-python"
            fileName.endsWith(".json", ignoreCase = true) -> "application/json"
            fileName.endsWith(".jpg", ignoreCase = true) || fileName.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
            fileName.endsWith(".png", ignoreCase = true) -> "image/png"
            fileName.endsWith(".mp4", ignoreCase = true) -> "video/mp4"
            fileName.endsWith(".mp3", ignoreCase = true) -> "audio/mpeg"
            else -> "*/*"
        }
    }
}
