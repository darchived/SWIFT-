package com.example.system

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import com.example.data.local.LibraryFolderEntity
import com.example.data.local.LibraryItemEntity
import com.example.data.local.SwiftRoomDatabase
import com.example.data.model.ChatImageItem
import com.example.data.model.LibraryCategoryFilter
import com.example.data.model.LibraryOrigin
import com.example.data.model.LibrarySyncState
import com.example.data.model.SwiftCodeProject
import com.example.data.model.SwiftLibraryFolder
import com.example.data.model.SwiftLibraryItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * SWIFT 3.0 Centralized Library Manager.
 * Manages user-uploaded files, AI-generated artwork, web-retrieved attributed assets,
 * edited image copies, and Coding Studio project archives across Room v2 persistence,
 * thumbnail generation (Image/Video/PDF), folder organization, favorites, and sync states.
 */
class SwiftLibraryManager private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "SwiftLibraryManager"

        @Volatile
        private var instance: SwiftLibraryManager? = null

        fun getInstance(context: Context): SwiftLibraryManager {
            return instance ?: synchronized(this) {
                instance ?: SwiftLibraryManager(context.applicationContext).also { instance = it }
            }
        }
    }

    private val db = SwiftRoomDatabase.getInstance(appContext)
    private var activeUserId: String = "guest"

    private val _items = MutableStateFlow<List<SwiftLibraryItem>>(emptyList())
    val items: StateFlow<List<SwiftLibraryItem>> = _items.asStateFlow()

    private val _folders = MutableStateFlow<List<SwiftLibraryFolder>>(emptyList())
    val folders: StateFlow<List<SwiftLibraryFolder>> = _folders.asStateFlow()

    suspend fun bindUser(userId: String?) {
        activeUserId = userId?.takeIf { it.isNotBlank() } ?: "guest"
        reloadFromRoom()
    }

    suspend fun reloadFromRoom() = withContext(Dispatchers.IO) {
        val loadedItems = db.libraryDao().getItemsForUser(activeUserId).map { it.toModel() }
        val loadedFolders = db.libraryDao().getFoldersForUser(activeUserId).map { it.toModel() }
        _items.value = loadedItems
        _folders.value = loadedFolders
    }

    fun filterItems(
        category: LibraryCategoryFilter,
        query: String,
        selectedFolderId: String? = null
    ): List<SwiftLibraryItem> {
        val q = query.trim().lowercase(Locale.ROOT)
        val base = when (category) {
            LibraryCategoryFilter.SUGGESTED -> _items.value
                .sortedWith(
                    compareByDescending<SwiftLibraryItem> { it.isFavorite }
                        .thenByDescending { it.updatedAt }
                )
                .take(24)
            LibraryCategoryFilter.FAVORITES -> _items.value.filter { it.isFavorite }
            LibraryCategoryFilter.FOLDERS -> if (selectedFolderId != null) {
                _items.value.filter { it.folderId == selectedFolderId }
            } else {
                _items.value.filter { !it.folderId.isNullOrBlank() }
            }
            LibraryCategoryFilter.ALL -> _items.value
        }
        if (q.isBlank()) return base
        return base.filter { item ->
            item.title.lowercase(Locale.ROOT).contains(q) ||
                item.fileName.lowercase(Locale.ROOT).contains(q) ||
                item.itemType.lowercase(Locale.ROOT).contains(q) ||
                (item.sourceDomain?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                item.tags.any { it.lowercase(Locale.ROOT).contains(q) }
        }
    }

    suspend fun createFolder(name: String, colorHex: String = "#38BDF8"): SwiftLibraryFolder? = withContext(Dispatchers.IO) {
        val clean = name.trim()
        if (clean.isBlank()) return@withContext null
        val folder = SwiftLibraryFolder(
            id = UUID.randomUUID().toString(),
            name = clean.take(40),
            colorHex = colorHex
        )
        db.libraryDao().upsertFolder(folder.toEntity(activeUserId))
        reloadFromRoom()
        folder
    }

    suspend fun deleteFolder(folderId: String) = withContext(Dispatchers.IO) {
        val itemsInFolder = _items.value.filter { it.folderId == folderId }
        itemsInFolder.forEach { item ->
            db.libraryDao().upsertItem(item.copy(folderId = null, updatedAt = System.currentTimeMillis()).toEntity(activeUserId))
        }
        db.libraryDao().deleteFolder(activeUserId, folderId)
        reloadFromRoom()
    }

    suspend fun toggleFavorite(itemId: String): Boolean = withContext(Dispatchers.IO) {
        val current = _items.value.firstOrNull { it.id == itemId } ?: return@withContext false
        val updated = current.copy(isFavorite = !current.isFavorite, updatedAt = System.currentTimeMillis())
        db.libraryDao().upsertItem(updated.toEntity(activeUserId))
        reloadFromRoom()
        updated.isFavorite
    }

    suspend fun moveItemToFolder(itemId: String, folderId: String?) = withContext(Dispatchers.IO) {
        val current = _items.value.firstOrNull { it.id == itemId } ?: return@withContext
        val updated = current.copy(folderId = folderId, updatedAt = System.currentTimeMillis())
        db.libraryDao().upsertItem(updated.toEntity(activeUserId))
        reloadFromRoom()
    }

    suspend fun renameItem(itemId: String, newTitle: String) = withContext(Dispatchers.IO) {
        val clean = newTitle.trim()
        if (clean.isBlank()) return@withContext
        val current = _items.value.firstOrNull { it.id == itemId } ?: return@withContext
        db.libraryDao().upsertItem(current.copy(title = clean, updatedAt = System.currentTimeMillis()).toEntity(activeUserId))
        reloadFromRoom()
    }

    suspend fun deleteItem(itemId: String) = withContext(Dispatchers.IO) {
        db.libraryDao().deleteItem(activeUserId, itemId)
        reloadFromRoom()
    }

    suspend fun saveFromChatImage(
        image: ChatImageItem,
        linkedThreadId: String? = null,
        folderId: String? = null
    ): SwiftLibraryItem = withContext(Dispatchers.IO) {
        val origin = when {
            image.origin.isNotBlank() -> LibraryOrigin.fromCode(image.origin)
            image.isGenerated -> LibraryOrigin.AI_GENERATED
            !image.remoteUrl.isNullOrBlank() -> LibraryOrigin.INTERNET_RETRIEVED
            else -> LibraryOrigin.USER_UPLOADED
        }
        val bytes = SwiftImageAssistant.resolveImageBytes(appContext, image)
        var cachedPath = image.localCachePath
        var thumbPath: String? = null
        var size = 0L
        var digest: String? = null
        if (bytes != null && bytes.isNotEmpty()) {
            size = bytes.size.toLong()
            digest = sha256Hex(bytes)
            val libDir = File(appContext.filesDir, "swift_library/$activeUserId").apply { mkdirs() }
            if (cachedPath.isNullOrBlank() || !File(cachedPath).exists()) {
                val outFile = File(libDir, "img_${System.currentTimeMillis()}.png")
                outFile.writeBytes(bytes)
                cachedPath = outFile.absolutePath
            }
            thumbPath = generateImageThumbnail(bytes)
        }

        val item = SwiftLibraryItem(
            id = image.id.ifBlank { UUID.randomUUID().toString() },
            title = image.title.ifBlank { "Saved Image" },
            fileName = "${image.title.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "swift_image" }.take(32)}.png",
            mimeType = "image/png",
            itemType = "image",
            origin = origin,
            syncState = if (cachedPath != null) LibrarySyncState.LOCAL_ONLY else LibrarySyncState.OFFLINE,
            localPath = cachedPath,
            localUri = image.localUri,
            thumbnailPath = thumbPath,
            remoteUrl = image.remoteUrl,
            sourcePageUrl = image.pageUrl,
            sourceDomain = image.sourceName.takeIf { it.isNotBlank() },
            licenseInfo = image.license,
            folderId = folderId,
            isFavorite = false,
            byteSize = size,
            sha256 = digest,
            linkedThreadId = linkedThreadId,
            tags = listOf(origin.label)
        )
        db.libraryDao().upsertItem(item.toEntity(activeUserId))
        reloadFromRoom()
        item
    }

    suspend fun importFromUri(
        uri: Uri,
        explicitName: String? = null,
        folderId: String? = null,
        linkedThreadId: String? = null
    ): Result<SwiftLibraryItem> = withContext(Dispatchers.IO) {
        try {
            val resolver = appContext.contentResolver
            val queriedName = queryDisplayName(uri)
            val fileName = (explicitName ?: queriedName ?: "file_${System.currentTimeMillis() % 10000}").trim()
            val mime = resolver.getType(uri) ?: inferMimeType(fileName)
            val itemType = inferItemType(mime, fileName)

            val libDir = File(appContext.filesDir, "swift_library/$activeUserId").apply { mkdirs() }
            val safeName = fileName.replace(Regex("[^a-zA-Z0-9._\\-]"), "_")
            val destFile = File(libDir, "${System.currentTimeMillis() % 100_000}_$safeName")

            var totalBytes = 0L
            val md = MessageDigest.getInstance("SHA-256")
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        md.update(buffer, 0, read)
                        totalBytes += read
                    }
                }
            } ?: return@withContext Result.failure(IllegalStateException("Could not read selected file."))

            val sha256 = md.digest().joinToString("") { "%02x".format(it) }
            val thumbPath = generateThumbnailForFile(destFile, itemType, mime)

            val item = SwiftLibraryItem(
                title = fileName.substringBeforeLast('.').ifBlank { fileName },
                fileName = fileName,
                mimeType = mime,
                itemType = itemType,
                origin = LibraryOrigin.USER_UPLOADED,
                syncState = LibrarySyncState.LOCAL_ONLY,
                localPath = destFile.absolutePath,
                localUri = uri.toString(),
                thumbnailPath = thumbPath,
                folderId = folderId,
                byteSize = totalBytes,
                sha256 = sha256,
                linkedThreadId = linkedThreadId,
                tags = listOf(itemType.uppercase(Locale.ROOT))
            )
            db.libraryDao().upsertItem(item.toEntity(activeUserId))
            reloadFromRoom()
            Result.success(item)
        } catch (e: Exception) {
            Log.e(TAG, "importFromUri failed: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun saveCodeProjectZip(project: SwiftCodeProject, zipFile: File): SwiftLibraryItem = withContext(Dispatchers.IO) {
        val bytes = zipFile.readBytes()
        val item = SwiftLibraryItem(
            title = "${project.title} (${project.primaryLanguage.displayName})",
            fileName = zipFile.name,
            mimeType = "application/zip",
            itemType = "code",
            origin = LibraryOrigin.CODE_PROJECT,
            syncState = LibrarySyncState.LOCAL_ONLY,
            localPath = zipFile.absolutePath,
            byteSize = bytes.size.toLong(),
            sha256 = sha256Hex(bytes),
            linkedThreadId = project.linkedThreadId,
            tags = listOf(project.primaryLanguage.displayName, "ZIP")
        )
        db.libraryDao().upsertItem(item.toEntity(activeUserId))
        reloadFromRoom()
        item
    }

    suspend fun saveTransferredFile(file: File, deviceName: String): SwiftLibraryItem = withContext(Dispatchers.IO) {
        val mime = inferMimeType(file.name)
        val itemType = inferItemType(mime, file.name)
        val bytes = file.readBytes()
        val thumbPath = generateThumbnailForFile(file, itemType, mime)
        val item = SwiftLibraryItem(
            title = file.nameWithoutExtension.ifBlank { file.name },
            fileName = file.name,
            mimeType = mime,
            itemType = itemType,
            origin = LibraryOrigin.DEVICE_TRANSFER,
            syncState = LibrarySyncState.LOCAL_ONLY,
            localPath = file.absolutePath,
            thumbnailPath = thumbPath,
            sourceDomain = deviceName,
            byteSize = bytes.size.toLong(),
            sha256 = sha256Hex(bytes),
            tags = listOf("From $deviceName")
        )
        db.libraryDao().upsertItem(item.toEntity(activeUserId))
        reloadFromRoom()
        item
    }

    private fun generateThumbnailForFile(file: File, itemType: String, mime: String): String? {
        return try {
            when {
                itemType == "image" -> generateImageThumbnail(file.readBytes())
                itemType == "pdf" -> generatePdfThumbnail(file)
                itemType == "video" -> generateVideoThumbnail(file)
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Thumb skipped for ${file.name}: ${e.message}")
            null
        }
    }

    private fun generateImageThumbnail(bytes: ByteArray): String? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        val maxDim = maxOf(opts.outWidth, opts.outHeight).coerceAtLeast(1)
        val sample = (maxDim / 320).coerceAtLeast(1)
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        return writeThumbBitmap(bmp)
    }

    private fun generatePdfThumbnail(file: File): String? {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return pfd.use {
            val renderer = PdfRenderer(it)
            if (renderer.pageCount <= 0) {
                renderer.close()
                return null
            }
            val page = renderer.openPage(0)
            val width = 320
            val height = ((page.height.toFloat() / page.width.coerceAtLeast(1)) * width).toInt().coerceIn(200, 480)
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(android.graphics.Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            page.close()
            renderer.close()
            writeThumbBitmap(bmp)
        }
    }

    private fun generateVideoThumbnail(file: File): String? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val frame = retriever.getFrameAtTime(500_000L) ?: return null
            writeThumbBitmap(frame)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun writeThumbBitmap(bmp: Bitmap): String? {
        return try {
            val dir = File(appContext.filesDir, "swift_library_thumbs").apply { mkdirs() }
            val file = File(dir, "thumb_${UUID.randomUUID().toString().take(12)}.jpg")
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            bmp.recycle()
            file.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun inferMimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "mp4", "mov", "mkv" -> "video/mp4"
            "pdf" -> "application/pdf"
            "txt", "md" -> "text/plain"
            "doc", "docx" -> "application/msword"
            "py", "kt", "js", "ts", "html", "css", "json", "java", "cpp", "c", "cs", "go", "rs", "sql" -> "text/plain"
            "zip" -> "application/zip"
            "mp3", "wav", "m4a" -> "audio/mpeg"
            else -> "application/octet-stream"
        }
    }

    internal fun inferItemType(mime: String, name: String): String {
        val m = mime.lowercase(Locale.ROOT)
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when {
            m.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "webp", "gif") -> "image"
            m.startsWith("video/") || ext in setOf("mp4", "mov", "mkv", "webm") -> "video"
            m == "application/pdf" || ext == "pdf" -> "pdf"
            ext in setOf("py", "kt", "js", "ts", "html", "css", "java", "c", "cpp", "cs", "go", "rs", "php", "sql", "sh", "ps1", "dart", "rb", "swift") -> "code"
            ext == "zip" || m == "application/zip" -> "zip"
            m.startsWith("audio/") || ext in setOf("mp3", "wav", "m4a", "ogg") -> "audio"
            ext in setOf("doc", "docx", "txt", "md", "rtf") -> "doc"
            else -> "file"
        }
    }

    internal fun sha256Hex(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
    }

    private fun LibraryItemEntity.toModel() = SwiftLibraryItem(
        id = id,
        title = title,
        fileName = fileName,
        mimeType = mimeType,
        itemType = itemType,
        origin = LibraryOrigin.fromCode(origin),
        syncState = LibrarySyncState.fromCode(syncState),
        localPath = localPath,
        localUri = localUri,
        thumbnailPath = thumbnailPath,
        remoteUrl = remoteUrl,
        sourcePageUrl = sourcePageUrl,
        sourceDomain = sourceDomain,
        licenseInfo = licenseInfo,
        folderId = folderId,
        isFavorite = isFavorite,
        byteSize = byteSize,
        sha256 = sha256,
        linkedThreadId = linkedThreadId,
        tags = tagsCsv.split(',').map { it.trim() }.filter { it.isNotBlank() },
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun SwiftLibraryItem.toEntity(userId: String) = LibraryItemEntity(
        id = id,
        userId = userId,
        title = title,
        fileName = fileName,
        mimeType = mimeType,
        itemType = itemType,
        origin = origin.code,
        syncState = syncState.code,
        localPath = localPath,
        localUri = localUri,
        thumbnailPath = thumbnailPath,
        remoteUrl = remoteUrl,
        sourcePageUrl = sourcePageUrl,
        sourceDomain = sourceDomain,
        licenseInfo = licenseInfo,
        folderId = folderId,
        isFavorite = isFavorite,
        byteSize = byteSize,
        sha256 = sha256,
        linkedThreadId = linkedThreadId,
        tagsCsv = tags.joinToString(","),
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun LibraryFolderEntity.toModel() = SwiftLibraryFolder(
        id = id,
        name = name,
        parentFolderId = parentFolderId,
        colorHex = colorHex,
        iconKey = iconKey,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun SwiftLibraryFolder.toEntity(userId: String) = LibraryFolderEntity(
        id = id,
        userId = userId,
        name = name,
        parentFolderId = parentFolderId,
        colorHex = colorHex,
        iconKey = iconKey,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}
