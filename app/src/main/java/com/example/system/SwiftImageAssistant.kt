package com.example.system

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import com.example.data.ai.AiEngineProvider
import com.example.data.ai.SwiftAiDiagnostics
import com.example.data.model.ChatImageItem
import com.example.data.model.LibraryOrigin
import com.example.data.security.SwiftKeyConfigProvider
import com.example.data.security.SwiftSecureStore
import com.example.util.OkHttpSwiftTransport
import com.example.util.SwiftHttpTransport
import com.example.util.SwiftNetworkMonitor
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * SWIFT 3.0 Unified Image Creation, Attributed Web Image Search, Local Device Image Discovery,
 * and Zero-Permission Gallery Album Saving / SAF Export Engine.
 * Strictly separates AI_GENERATED, INTERNET_RETRIEVED, USER_UPLOADED, and EDITED origins.
 */
object SwiftImageAssistant {

    private const val TAG = "SwiftImageAssistant"
    private const val USER_AGENT = "SWIFT-Android/3.0 (https://github.com/st3rlight/swift)"

    private val imageHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(65, TimeUnit.SECONDS)
            .build()
    }

    private val defaultImageTransport: SwiftHttpTransport by lazy {
        OkHttpSwiftTransport(client = imageHttpClient)
    }

    suspend fun createAiImage(
        context: Context,
        rawPrompt: String,
        transport: SwiftHttpTransport = defaultImageTransport
    ): Result<ChatImageItem> = withContext(Dispatchers.IO) {
        val cleanPrompt = rawPrompt.trim()
        if (cleanPrompt.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Please describe what image you want to create."))
        }
        val netSnap = SwiftNetworkMonitor.getInstance(context).refresh()
        if (!netSnap.isOnline) {
            return@withContext Result.failure(IllegalStateException("Internet connection required to generate AI images."))
        }

        val secureStore = SwiftSecureStore(context)
        val effectiveEngine = SwiftAiDiagnostics.resolveEffectiveEngine()

        val openAiKey = SwiftKeyConfigProvider.getOpenAiKey(secureStore)
        if (effectiveEngine == AiEngineProvider.OPENAI && openAiKey.isNotBlank()) {
            val openAiRes = generateViaOpenAi(context, cleanPrompt, openAiKey, transport)
            if (openAiRes.isSuccess) return@withContext openAiRes
        }

        if (effectiveEngine == AiEngineProvider.GEMINI && !SwiftKeyConfigProvider.hasGeminiByokKey(secureStore)) {
            val firebaseRes = generateViaFirebaseAiLogic(context, cleanPrompt)
            if (firebaseRes.isSuccess) return@withContext firebaseRes
        }

        generateViaFluxHttps(context, cleanPrompt, transport)
    }

    private suspend fun generateViaFirebaseAiLogic(
        context: Context,
        prompt: String
    ): Result<ChatImageItem> {
        return try {
            val config = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
            val model = Firebase.ai.generativeModel(
                modelName = "gemini-nano-banana-2.1",
                generationConfig = config
            )
            val bitmap = withTimeout(60_000L) {
                val response = model.generateContent(prompt)
                response.candidates.firstOrNull()
                    ?.content?.parts?.filterIsInstance<ImagePart>()
                    ?.firstOrNull()?.image
            } ?: return Result.failure(IllegalStateException("Gemini image model returned no image."))

            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
            val cachedFile = saveToInternalCache(context, out.toByteArray(), "swift_gen", "png")
            Result.success(
                ChatImageItem(
                    id = UUID.randomUUID().toString(),
                    title = prompt.take(80),
                    localCachePath = cachedFile.absolutePath,
                    sourceName = "Gemini Imagen",
                    isGenerated = true,
                    origin = LibraryOrigin.AI_GENERATED.code
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Firebase AI image gen fallback needed: ${e.message}")
            Result.failure(e)
        }
    }

    private suspend fun generateViaOpenAi(
        context: Context,
        prompt: String,
        apiKey: String,
        transport: SwiftHttpTransport
    ): Result<ChatImageItem> {
        return try {
            val bodyJson = JSONObject().apply {
                put("model", "dall-e-3")
                put("prompt", prompt)
                put("n", 1)
                put("size", "1024x1024")
                put("response_format", "b64_json")
            }.toString()
            val res = transport.execute(
                method = "POST",
                url = "https://api.openai.com/v1/images/generations",
                headers = mapOf(
                    "Authorization" to "Bearer $apiKey",
                    "Content-Type" to "application/json",
                    "User-Agent" to USER_AGENT
                ),
                bodyBytes = bodyJson.toByteArray(Charsets.UTF_8)
            )
            if (!res.isSuccessful) {
                return Result.failure(IllegalStateException("OpenAI image error HTTP ${res.code}"))
            }
            val root = JSONObject(res.body)
            val data0 = root.optJSONArray("data")?.optJSONObject(0)
                ?: return Result.failure(IllegalStateException("Empty OpenAI image response"))
            val b64 = data0.optString("b64_json", "").trim()
            val bytes = if (b64.isNotBlank()) {
                Base64.decode(b64, Base64.DEFAULT)
            } else {
                val url = data0.optString("url", "").trim()
                if (url.isBlank()) ByteArray(0)
                else transport.execute("GET", url, mapOf("User-Agent" to USER_AGENT)).bytes
            }
            if (!looksLikeRasterImage(bytes)) {
                return Result.failure(IllegalStateException("OpenAI returned invalid image bytes"))
            }
            val file = saveToInternalCache(context, bytes, "swift_dalle", "png")
            Result.success(
                ChatImageItem(
                    id = UUID.randomUUID().toString(),
                    title = prompt.take(80),
                    localCachePath = file.absolutePath,
                    sourceName = "ChatGPT DALL-E 3",
                    isGenerated = true,
                    origin = LibraryOrigin.AI_GENERATED.code
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "OpenAI image gen failed: ${e.message}")
            Result.failure(e)
        }
    }

    private suspend fun generateViaFluxHttps(
        context: Context,
        prompt: String,
        transport: SwiftHttpTransport
    ): Result<ChatImageItem> {
        val encoded = URLEncoder.encode(prompt, "UTF-8")
        val seed = (System.currentTimeMillis() % 999_999L).toInt()
        val url = "https://image.pollinations.ai/prompt/$encoded?width=1024&height=1024&model=flux&nologo=true&seed=$seed"
        val res = transport.execute(
            method = "GET",
            url = url,
            headers = mapOf(
                "User-Agent" to USER_AGENT,
                "Accept" to "image/jpeg,image/png,image/*;q=0.9"
            )
        )
        if (res.isNetworkError) {
            return Result.failure(IllegalStateException("Network error while creating image: ${res.errorMessage ?: "connection failed"}"))
        }
        if (!res.isSuccessful || !looksLikeRasterImage(res.bytes)) {
            return Result.failure(
                IllegalStateException("AI image service returned HTTP ${res.code}. Please try again in a moment.")
            )
        }
        val ext = detectExtensionFromBytes(res.bytes)
        val file = saveToInternalCache(context, res.bytes, "swift_gen", ext)
        return Result.success(
            ChatImageItem(
                id = UUID.randomUUID().toString(),
                title = prompt.take(80),
                remoteUrl = url,
                localCachePath = file.absolutePath,
                sourceName = "AI Flux Studio",
                isGenerated = true,
                origin = LibraryOrigin.AI_GENERATED.code
            )
        )
    }

    /**
     * Searches real web photography / diagrams / stock references via Unsplash (if key configured),
     * Pexels (if key configured), Wikimedia Commons (`extmetadata` attribution), and Openverse.
     * NEVER substitutes AI image generation on a web search request.
     */
    suspend fun searchWebImages(
        context: Context,
        rawQuery: String,
        transport: SwiftHttpTransport = defaultImageTransport,
        limit: Int = 6
    ): Result<List<ChatImageItem>> = withContext(Dispatchers.IO) {
        val cleanQuery = rawQuery.trim()
        if (cleanQuery.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Please say or type what images to search for."))
        }
        val netSnap = SwiftNetworkMonitor.getInstance(context).refresh()
        if (!netSnap.isOnline) {
            return@withContext Result.failure(IllegalStateException("Internet connection required to search web images."))
        }

        val secureStore = SwiftSecureStore(context)
        val encoded = URLEncoder.encode(cleanQuery, "UTF-8")

        // 1. Optional User-Supplied Unsplash Access Key
        val unsplashKey = SwiftKeyConfigProvider.getUnsplashKey(secureStore)
        if (unsplashKey.isNotBlank()) {
            val uUrl = "https://api.unsplash.com/search/photos?query=$encoded&per_page=$limit"
            val uRes = transport.execute(
                method = "GET",
                url = uUrl,
                headers = mapOf(
                    "Authorization" to "Client-ID $unsplashKey",
                    "User-Agent" to USER_AGENT,
                    "Accept" to "application/json"
                )
            )
            if (uRes.isSuccessful && uRes.body.isNotBlank()) {
                val uItems = parseUnsplashImagesJson(uRes.body)
                if (uItems.isNotEmpty()) return@withContext Result.success(uItems.take(limit))
            }
        }

        // 2. Optional User-Supplied Pexels API Key
        val pexelsKey = SwiftKeyConfigProvider.getPexelsKey(secureStore)
        if (pexelsKey.isNotBlank()) {
            val pUrl = "https://api.pexels.com/v1/search?query=$encoded&per_page=$limit"
            val pRes = transport.execute(
                method = "GET",
                url = pUrl,
                headers = mapOf(
                    "Authorization" to pexelsKey,
                    "User-Agent" to USER_AGENT,
                    "Accept" to "application/json"
                )
            )
            if (pRes.isSuccessful && pRes.body.isNotBlank()) {
                val pItems = parsePexelsImagesJson(pRes.body)
                if (pItems.isNotEmpty()) return@withContext Result.success(pItems.take(limit))
            }
        }

        // 3. Keyless Wikimedia Commons (with descriptionurl, extmetadata author & license)
        val wikiUrl = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrnamespace=6&gsrsearch=$encoded&gsrlimit=$limit&prop=imageinfo&iiprop=url|mime|size|extmetadata&iiurlwidth=800&format=json"
        val wikiRes = transport.execute(
            method = "GET",
            url = wikiUrl,
            headers = mapOf(
                "User-Agent" to USER_AGENT,
                "Accept" to "application/json"
            )
        )
        if (wikiRes.isSuccessful && wikiRes.body.isNotBlank()) {
            val wikiItems = parseWikimediaImagesJson(wikiRes.body)
            if (wikiItems.isNotEmpty()) {
                return@withContext Result.success(wikiItems.take(limit))
            }
        }

        // 4. Keyless Openverse Creative Commons search
        val openverseUrl = "https://api.openverse.org/v1/images/?q=$encoded&page_size=$limit"
        val ovRes = transport.execute(
            method = "GET",
            url = openverseUrl,
            headers = mapOf(
                "User-Agent" to USER_AGENT,
                "Accept" to "application/json"
            )
        )
        if (ovRes.isSuccessful && ovRes.body.isNotBlank()) {
            val ovItems = parseOpenverseImagesJson(ovRes.body)
            if (ovItems.isNotEmpty()) {
                return@withContext Result.success(ovItems.take(limit))
            }
        }

        if (wikiRes.isNetworkError && ovRes.isNetworkError) {
            Result.failure(IllegalStateException("Unable to reach web image search right now."))
        } else {
            Result.success(emptyList())
        }
    }

    internal fun parseUnsplashImagesJson(rawJson: String): List<ChatImageItem> {
        return try {
            val arr = JSONObject(rawJson).optJSONArray("results") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val urls = obj.optJSONObject("urls") ?: continue
                    val full = urls.optString("regular", "").ifBlank { urls.optString("full", "") }
                    val thumb = urls.optString("small", "").ifBlank { full }
                    if (full.isBlank()) continue
                    val userObj = obj.optJSONObject("user")
                    val author = userObj?.optString("name", "")?.takeIf { it.isNotBlank() }
                    val htmlLink = obj.optJSONObject("links")?.optString("html", "")
                    val desc = obj.optString("alt_description", "").ifBlank { obj.optString("description", "") }
                    add(
                        ChatImageItem(
                            id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                            title = desc.ifBlank { "Unsplash Photo" }.take(80),
                            remoteUrl = full,
                            thumbnailUrl = thumb,
                            sourceName = "unsplash.com",
                            isGenerated = false,
                            pageUrl = htmlLink?.takeIf { it.isNotBlank() } ?: full,
                            author = author,
                            license = "Unsplash License",
                            origin = LibraryOrigin.INTERNET_RETRIEVED.code
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun parsePexelsImagesJson(rawJson: String): List<ChatImageItem> {
        return try {
            val arr = JSONObject(rawJson).optJSONArray("photos") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val src = obj.optJSONObject("src") ?: continue
                    val full = src.optString("large2x", "").ifBlank { src.optString("large", "") }
                    val thumb = src.optString("medium", "").ifBlank { full }
                    if (full.isBlank()) continue
                    add(
                        ChatImageItem(
                            id = obj.optLong("id", 0L).takeIf { it > 0 }?.toString() ?: UUID.randomUUID().toString(),
                            title = obj.optString("alt", "").ifBlank { "Pexels Photo" }.take(80),
                            remoteUrl = full,
                            thumbnailUrl = thumb,
                            sourceName = "pexels.com",
                            isGenerated = false,
                            pageUrl = obj.optString("url", "").ifBlank { full },
                            author = obj.optString("photographer", "").takeIf { it.isNotBlank() },
                            license = "Pexels License",
                            origin = LibraryOrigin.INTERNET_RETRIEVED.code
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun parseWikimediaImagesJson(rawJson: String): List<ChatImageItem> {
        return try {
            val root = JSONObject(rawJson)
            val pages = root.optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
            val results = mutableListOf<ChatImageItem>()
            val keys = pages.keys()
            while (keys.hasNext()) {
                val page = pages.optJSONObject(keys.next()) ?: continue
                val title = page.optString("title", "").removePrefix("File:").substringBeforeLast('.')
                val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                val mime = info.optString("mime", "").lowercase(Locale.ROOT)
                val thumb = info.optString("thumburl", "").trim()
                val full = info.optString("url", "").trim()
                val descUrl = info.optString("descriptionurl", "").trim()
                val extMeta = info.optJSONObject("extmetadata")
                val author = extMeta?.optJSONObject("Artist")?.optString("value", "")
                    ?.replace(Regex("<[^>]*>"), "")?.trim()?.take(60)
                    ?.takeIf { it.isNotBlank() }
                val license = extMeta?.optJSONObject("LicenseShortName")?.optString("value", "")
                    ?.trim()?.takeIf { it.isNotBlank() }
                val preferredUrl = full.ifBlank { thumb }
                if (preferredUrl.isBlank()) continue
                val lowerUrl = preferredUrl.lowercase(Locale.ROOT)
                if (mime.isNotBlank() && (!mime.startsWith("image/") || mime.contains("svg") || mime.contains("tiff"))) continue
                if (lowerUrl.endsWith(".svg") || lowerUrl.endsWith(".tif") || lowerUrl.endsWith(".tiff") || lowerUrl.endsWith(".pdf")) continue
                val landingPage = descUrl.ifBlank { preferredUrl }
                val sourceLabel = if (descUrl.isBlank() || descUrl.contains("wikimedia.org", ignoreCase = true)) {
                    "Wikimedia Commons"
                } else {
                    extractDomainOrFallback(descUrl, "Wikimedia Commons")
                }
                results.add(
                    ChatImageItem(
                        id = UUID.randomUUID().toString(),
                        title = title.ifBlank { "Image result" },
                        remoteUrl = preferredUrl,
                        thumbnailUrl = thumb.ifBlank { preferredUrl },
                        sourceName = sourceLabel,
                        isGenerated = false,
                        pageUrl = landingPage,
                        author = author,
                        license = license ?: "Wikimedia Commons",
                        origin = LibraryOrigin.INTERNET_RETRIEVED.code
                    )
                )
            }
            results
        } catch (e: Exception) {
            Log.w(TAG, "Wikimedia parse failure: ${e.message}")
            emptyList()
        }
    }

    internal fun parseOpenverseImagesJson(rawJson: String): List<ChatImageItem> {
        return try {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("results") ?: return emptyList()
            val list = mutableListOf<ChatImageItem>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val url = item.optString("url", "").trim()
                val thumb = item.optString("thumbnail", "").trim()
                if (url.isBlank() && thumb.isBlank()) continue
                val title = item.optString("title", "").trim().ifBlank { "Web Image" }
                val rawLanding = item.optString("foreign_landing_url", "").trim()
                val landing = rawLanding.ifBlank { url.ifBlank { thumb } }
                val sourceRaw = item.optString("source", "").trim()
                val sourceLabel = when {
                    sourceRaw.isNotBlank() -> sourceRaw.replaceFirstChar { it.uppercase() }
                    rawLanding.isNotBlank() -> extractDomainOrFallback(rawLanding, "openverse.org")
                    else -> "Openverse"
                }
                val author = item.optString("creator", "").trim().takeIf { it.isNotBlank() }
                val license = item.optString("license", "").trim().uppercase(Locale.ROOT).takeIf { it.isNotBlank() }
                list.add(
                    ChatImageItem(
                        id = item.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                        title = title,
                        remoteUrl = url.ifBlank { thumb },
                        thumbnailUrl = thumb.ifBlank { url },
                        sourceName = sourceLabel,
                        isGenerated = false,
                        pageUrl = landing,
                        author = author,
                        license = license,
                        origin = LibraryOrigin.INTERNET_RETRIEVED.code
                    )
                )
            }
            list
        } catch (e: Exception) {
            Log.w(TAG, "Openverse parse failure: ${e.message}")
            emptyList()
        }
    }

    internal fun extractDomainOrFallback(urlStr: String, fallback: String): String {
        return try {
            val host = URI(urlStr).host.orEmpty().removePrefix("www.")
            host.ifBlank { fallback }
        } catch (_: Exception) {
            fallback
        }
    }

    fun findDeviceImages(
        context: Context,
        rawQuery: String,
        limit: Int = 8
    ): List<ChatImageItem> {
        val clean = rawQuery.trim()
        val files = SwiftFileManager.searchRecentFiles(context, clean, limit * 2)
        return files.filter { file ->
            val mime = file.mimeType.orEmpty().lowercase(Locale.ROOT)
            val lowerName = file.name.lowercase(Locale.ROOT)
            mime.startsWith("image/") ||
                lowerName.endsWith(".jpg") ||
                lowerName.endsWith(".jpeg") ||
                lowerName.endsWith(".png") ||
                lowerName.endsWith(".webp") ||
                lowerName.endsWith(".gif")
        }.take(limit).map { file ->
            ChatImageItem(
                id = UUID.randomUUID().toString(),
                title = file.name,
                localUri = file.uri?.toString(),
                localCachePath = if (file.uri == null && File(file.path).exists()) file.path else null,
                sourceName = "Device Gallery",
                isGenerated = false,
                origin = LibraryOrigin.USER_UPLOADED.code
            )
        }
    }

    suspend fun saveImageToAlbum(
        context: Context,
        image: ChatImageItem,
        albumName: String = "SWIFT",
        transport: SwiftHttpTransport = defaultImageTransport
    ): Result<String> = withContext(Dispatchers.IO) {
        val bytes = resolveImageBytes(context, image, transport)
            ?: return@withContext Result.failure(IllegalStateException("Could not load image data to save."))

        val safeAlbum = albumName.trim()
            .replace(Regex("[^a-zA-Z0-9_\\- ]"), "")
            .trim()
            .ifBlank { "SWIFT" }
        val ext = detectExtensionFromBytes(bytes)
        val mime = when (ext) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }
        val cleanBase = image.title
            .replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            .trim('_')
            .take(36)
            .ifBlank { "swift_image" }
        val fileName = "${cleanBase}_${System.currentTimeMillis() % 100_000}.$ext"

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val relPath = "${Environment.DIRECTORY_PICTURES}/$safeAlbum"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, mime)
                    put(MediaStore.Images.Media.RELATIVE_PATH, relPath)
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext Result.failure(IllegalStateException("Gallery MediaStore rejected the insert."))
                try {
                    resolver.openOutputStream(itemUri)?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: return@withContext Result.failure(IllegalStateException("Unable to open gallery output stream."))
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(itemUri, values, null, null)
                } catch (e: Exception) {
                    runCatching { resolver.delete(itemUri, null, null) }
                    return@withContext Result.failure(e)
                }
                Result.success("Saved to $relPath/$fileName")
            } else {
                @Suppress("DEPRECATION")
                val picRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                val albumDir = File(picRoot, safeAlbum).apply { mkdirs() }
                val dest = File(albumDir, fileName)
                dest.writeBytes(bytes)
                MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mime), null)
                Result.success("Saved to Pictures/$safeAlbum/$fileName")
            }
        } catch (e: Exception) {
            Log.e(TAG, "saveImageToAlbum failed: ${e.message}", e)
            Result.failure(IllegalStateException("Failed saving to album: ${e.localizedMessage ?: "Permission or storage error"}"))
        }
    }

    suspend fun exportImageToUri(
        context: Context,
        image: ChatImageItem,
        destinationUri: Uri,
        transport: SwiftHttpTransport = defaultImageTransport
    ): Result<String> = withContext(Dispatchers.IO) {
        val bytes = resolveImageBytes(context, image, transport)
            ?: return@withContext Result.failure(IllegalStateException("Could not load image bytes for export."))
        try {
            context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return@withContext Result.failure(IllegalStateException("Destination file could not be opened."))
            Result.success("Image moved to selected folder.")
        } catch (e: Exception) {
            Log.e(TAG, "exportImageToUri failed: ${e.message}", e)
            Result.failure(IllegalStateException("Move failed: ${e.localizedMessage ?: "Storage error"}"))
        }
    }

    internal suspend fun resolveImageBytes(
        context: Context,
        image: ChatImageItem,
        transport: SwiftHttpTransport = defaultImageTransport
    ): ByteArray? {
        image.localCachePath?.let { path ->
            val file = File(path)
            if (file.exists() && file.length() > 0) {
                return file.readBytes()
            }
        }
        image.localUri?.let { uriStr ->
            try {
                val uri = Uri.parse(uriStr)
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val b = stream.readBytes()
                    if (b.isNotEmpty()) return b
                }
            } catch (_: Exception) {
            }
        }
        val remote = image.remoteUrl?.takeIf { it.isNotBlank() }
            ?: image.thumbnailUrl?.takeIf { it.isNotBlank() }
            ?: return null
        val res = transport.execute(
            method = "GET",
            url = remote,
            headers = mapOf("User-Agent" to USER_AGENT)
        )
        return if (res.isSuccessful && res.bytes.isNotEmpty()) res.bytes else null
    }

    private fun saveToInternalCache(context: Context, bytes: ByteArray, prefix: String, ext: String): File {
        val dir = File(context.filesDir, "swift_images").apply { mkdirs() }
        val file = File(dir, "${prefix}_${System.currentTimeMillis()}.$ext")
        file.writeBytes(bytes)
        return file
    }

    internal fun looksLikeRasterImage(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val isPng = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        val isJpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
        val isWebp = bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte()
        val isGif = bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()
        return isPng || isJpeg || isWebp || isGif
    }

    private fun detectExtensionFromBytes(bytes: ByteArray): String {
        if (bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte()) return "png"
        if (bytes.size >= 12 && bytes[0] == 'R'.code.toByte() && bytes[8] == 'W'.code.toByte()) return "webp"
        return "jpg"
    }
}
