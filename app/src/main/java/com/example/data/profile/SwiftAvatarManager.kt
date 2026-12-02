package com.example.data.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.net.Uri
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.min

data class DecodedAvatarCandidate(
    val bitmap: Bitmap,
    val mimeType: String,
    val originalBytesCount: Int
)

/**
 * Handles privacy-friendly Photo Picker image loading, client-side interactive crop/zoom rendering
 * into compressed <=1MB JPEG bytes, and per-user local avatar file caching.
 */
object SwiftAvatarManager {
    private const val TAG = "SwiftAvatarManager"
    private const val MAX_INPUT_BYTES = 10 * 1024 * 1024 // 10MB source limit
    private const val MAX_UPLOAD_BYTES = 1024 * 1024 // 1MB compressed upload limit
    private const val TARGET_SIZE_PX = 512

    fun decodeForCropper(context: Context, uri: Uri): Result<DecodedAvatarCandidate> {
        return try {
            val resolver = context.contentResolver
            val mime = resolver.getType(uri) ?: "image/jpeg"
            if (!mime.startsWith("image/")) {
                return Result.failure(IllegalArgumentException("Please select a valid image file (JPEG, PNG, or WebP)."))
            }
            val rawBytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return Result.failure(IllegalArgumentException("Unable to read selected image."))
            if (rawBytes.size > MAX_INPUT_BYTES) {
                return Result.failure(IllegalArgumentException("Image is too large (max 10 MB)."))
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > 1024 || bounds.outHeight / sampleSize > 1024) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
                ?: return Result.failure(IllegalArgumentException("Selected file could not be decoded as an image."))

            Result.success(DecodedAvatarCandidate(bmp, mime, rawBytes.size))
        } catch (e: Exception) {
            Log.w(TAG, "Avatar decode failed: ${e.message}")
            Result.failure(IllegalArgumentException("Could not open selected image."))
        }
    }

    /**
     * Renders [source] using normalized pan ([panXFraction], [panYFraction]) and zoom ([zoom])
     * into a crisp 512x512 JPEG byte array guaranteed to be <= 1 MB.
     */
    fun renderCroppedJpeg(
        source: Bitmap,
        zoom: Float = 1.0f,
        panXFraction: Float = 0f,
        panYFraction: Float = 0f
    ): ByteArray {
        val safeZoom = zoom.coerceIn(1.0f, 3.5f)
        val out = Bitmap.createBitmap(TARGET_SIZE_PX, TARGET_SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val srcW = source.width.toFloat().coerceAtLeast(1f)
        val srcH = source.height.toFloat().coerceAtLeast(1f)

        val baseScale = max(TARGET_SIZE_PX / srcW, TARGET_SIZE_PX / srcH)
        val totalScale = baseScale * safeZoom
        val scaledW = srcW * totalScale
        val scaledH = srcH * totalScale
        val maxOffsetX = max(0f, (scaledW - TARGET_SIZE_PX) / 2f)
        val maxOffsetY = max(0f, (scaledH - TARGET_SIZE_PX) / 2f)
        val dx = (TARGET_SIZE_PX - scaledW) / 2f + panXFraction.coerceIn(-1f, 1f) * maxOffsetX
        val dy = (TARGET_SIZE_PX - scaledH) / 2f + panYFraction.coerceIn(-1f, 1f) * maxOffsetY

        val matrix = Matrix().apply {
            postScale(totalScale, totalScale)
            postTranslate(dx, dy)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)

        var quality = 90
        var result: ByteArray
        do {
            val baos = ByteArrayOutputStream()
            out.compress(Bitmap.CompressFormat.JPEG, quality, baos)
            result = baos.toByteArray()
            quality -= 10
        } while (result.size > MAX_UPLOAD_BYTES && quality >= 30)

        out.recycle()
        return result
    }

    fun renderCircularPreview(source: Bitmap, sizePx: Int = 256): Bitmap {
        val dest = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(dest)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
        canvas.drawOval(rect, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val scale = min(sizePx.toFloat() / source.width, sizePx.toFloat() / source.height)
        val w = source.width * scale
        val h = source.height * scale
        val drawRect = RectF((sizePx - w) / 2f, (sizePx - h) / 2f, (sizePx + w) / 2f, (sizePx + h) / 2f)
        canvas.drawBitmap(source, null, drawRect, paint)
        return dest
    }

    fun getLocalAvatarFile(context: Context, userId: String): File {
        val dir = File(context.filesDir, "avatars/$userId")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "avatar.jpg")
    }

    fun saveLocalAvatarBytes(context: Context, userId: String, bytes: ByteArray): File {
        val file = getLocalAvatarFile(context, userId)
        file.writeBytes(bytes)
        return file
    }

    fun deleteLocalAvatar(context: Context, userId: String) {
        val file = getLocalAvatarFile(context, userId)
        if (file.exists()) file.delete()
    }

    fun encodeThumbnailBase64(jpegBytes: ByteArray): String? {
        return try {
            val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return null
            val scaled = Bitmap.createScaledBitmap(bmp, 192, 192, true)
            if (scaled != bmp) bmp.recycle()
            var q = 80
            var outBytes: ByteArray
            do {
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, q, baos)
                outBytes = baos.toByteArray()
                q -= 10
            } while (outBytes.size > 150_000 && q >= 30)
            scaled.recycle()
            android.util.Base64.encodeToString(outBytes, android.util.Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    fun decodeBase64Bytes(encoded: String?): ByteArray? {
        if (encoded.isNullOrBlank()) return null
        return try {
            android.util.Base64.decode(encoded, android.util.Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }
}
