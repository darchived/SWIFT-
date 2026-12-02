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

        // 0. Check SWIFT managed workspace files, screenshots, recordings
        val internalDirs = listOf(
            File(context.filesDir, "swift_files"),
            File(context.filesDir, "screenshots"),
            File(context.filesDir, "recordings"),
            File(context.filesDir, "audio_recordings")
        )
        internalDirs.forEach { dir ->
            if (dir.exists() && dir.isDirectory) {
                dir.listFiles()?.filter { file ->
                    file.isFile && (query.isBlank() || file.name.contains(query, ignoreCase = true))
                }?.sortedByDescending { it.lastModified() }?.forEach { file ->
                    if (results.size < limit) {
                        results.add(
                            SwiftFileSummary(
                                name = file.name,
                                path = file.absolutePath,
                                sizeBytes = file.length(),
                                mimeType = getMimeType(file.name),
                                uri = Uri.fromFile(file)
                            )
                        )
                    }
                }
            }
        }

        // 1. Check Downloads & Documents folders directly
        val publicDirs = listOf(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        )
        publicDirs.forEach { publicDir ->
            try {
                if (publicDir.exists() && publicDir.isDirectory) {
                    publicDir.listFiles()?.filter { file ->
                        file.isFile && (query.isBlank() || file.name.contains(query, ignoreCase = true))
                    }?.sortedByDescending { it.lastModified() }?.forEach { file ->
                        if (results.size < limit) {
                            results.add(
                                SwiftFileSummary(
                                    name = file.name,
                                    path = file.absolutePath,
                                    sizeBytes = file.length(),
                                    mimeType = getMimeType(file.name),
                                    uri = Uri.fromFile(file)
                                )
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error scanning ${publicDir.name}: ${e.message}")
            }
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

        return results.distinctBy { it.path }.take(limit)
    }

    /**
     * Reads text from a local file path, content URI, or filename query.
     */
    fun readFileContent(context: Context, fileIdOrQuery: String, maxChars: Int = 8_000): Pair<Boolean, String> {
        val raw = fileIdOrQuery.trim()
        if (raw.isBlank()) return false to "Provide a file name, path, or URI to read."

        if (raw.startsWith("content://") || raw.startsWith("file://")) {
            val uri = Uri.parse(raw)
            val txt = readTextFromUri(context, uri, maxChars)
            return (!txt.startsWith("Error reading file") && !txt.startsWith("Unable to open")) to txt
        }

        val directFile = File(raw)
        if (directFile.exists() && directFile.isFile) {
            return true to directFile.readText(Charsets.UTF_8).take(maxChars)
        }

        val found = searchRecentFiles(context, raw, limit = 5)
            .firstOrNull { it.name.equals(raw, true) || it.name.contains(raw, true) }
            ?: return false to "No readable file matching \"$raw\" was found in accessible storage."

        val local = File(found.path)
        if (local.exists() && local.isFile) {
            val content = local.readText(Charsets.UTF_8)
            val trimmed = if (content.length > maxChars) content.take(maxChars) + "\n...[Truncated]" else content
            return true to "${found.name}:\n$trimmed"
        }

        val uri = found.uri ?: return false to "Found ${found.name}, but its stream URI is unavailable."
        val txt = readTextFromUri(context, uri, maxChars)
        return true to "${found.name}:\n$txt"
    }

    /**
     * Writes or updates a text/code file in app storage and exports a copy to MediaStore Downloads on Android 10+.
     */
    fun saveTextFile(context: Context, fileName: String, content: String): Pair<Boolean, SwiftFileSummary?> {
        val cleanName = fileName.trim()
            .replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
            .ifBlank { "swift_note_${System.currentTimeMillis()}.txt" }
        return try {
            val dir = File(context.filesDir, "swift_files").apply { mkdirs() }
            val outFile = File(dir, cleanName)
            outFile.writeText(content, Charsets.UTF_8)

            var exportedUri: Uri? = Uri.fromFile(outFile)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching {
                    val values = android.content.ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
                        put(MediaStore.Downloads.MIME_TYPE, getMimeType(cleanName).let { if (it == "*/*") "text/plain" else it })
                        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/SWIFT")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        resolver.openOutputStream(uri)?.use { out ->
                            out.write(content.toByteArray(Charsets.UTF_8))
                        }
                        values.clear()
                        values.put(MediaStore.Downloads.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                        exportedUri = uri
                    }
                }
            }
            true to SwiftFileSummary(
                name = cleanName,
                path = outFile.absolutePath,
                sizeBytes = outFile.length(),
                mimeType = getMimeType(cleanName),
                uri = exportedUri
            )
        } catch (e: Exception) {
            Log.e(TAG, "saveTextFile failed: ${e.message}", e)
            false to null
        }
    }

    fun renameLocalFile(context: Context, sourceQueryOrPath: String, newName: String): Pair<Boolean, String> {
        val cleanNew = newName.trim().replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
        if (cleanNew.isBlank()) return false to "Invalid target filename."
        val targetFile = resolveEditableLocalFile(context, sourceQueryOrPath)
            ?: return false to "Could not find writable local file '$sourceQueryOrPath'."
        val dest = File(targetFile.parentFile, cleanNew)
        return if (targetFile.renameTo(dest)) {
            true to "Renamed ${targetFile.name} to ${dest.name}."
        } else {
            false to "Failed renaming ${targetFile.name}."
        }
    }

    fun copyLocalFile(context: Context, sourceQueryOrPath: String, destName: String): Pair<Boolean, String> {
        val cleanDest = destName.trim().replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
        if (cleanDest.isBlank()) return false to "Invalid destination filename."
        val src = resolveEditableLocalFile(context, sourceQueryOrPath)
            ?: return false to "Could not find readable local file '$sourceQueryOrPath'."
        val dest = File(File(context.filesDir, "swift_files").apply { mkdirs() }, cleanDest)
        return try {
            src.copyTo(dest, overwrite = true)
            true to "Copied ${src.name} to ${dest.name} (${dest.length()} bytes)."
        } catch (e: Exception) {
            false to "Copy failed: ${e.message}"
        }
    }

    private fun resolveEditableLocalFile(context: Context, queryOrPath: String): File? {
        val direct = File(queryOrPath.trim())
        if (direct.exists() && direct.isFile) return direct
        val hit = searchRecentFiles(context, queryOrPath, limit = 5).firstOrNull() ?: return null
        val f = File(hit.path)
        return f.takeIf { it.exists() && it.isFile }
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
            fileName.endsWith(".md", ignoreCase = true) -> "text/markdown"
            fileName.endsWith(".kt", ignoreCase = true) -> "text/x-kotlin"
            fileName.endsWith(".py", ignoreCase = true) -> "text/x-python"
            fileName.endsWith(".json", ignoreCase = true) -> "application/json"
            fileName.endsWith(".jpg", ignoreCase = true) || fileName.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
            fileName.endsWith(".png", ignoreCase = true) -> "image/png"
            fileName.endsWith(".mp4", ignoreCase = true) -> "video/mp4"
            fileName.endsWith(".m4a", ignoreCase = true) || fileName.endsWith(".mp3", ignoreCase = true) -> "audio/mpeg"
            else -> "*/*"
        }
    }
}
