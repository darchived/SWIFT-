package com.example.system

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import com.example.data.model.ChatImageItem
import com.example.data.model.LibraryOrigin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

enum class SwiftImageFilter(val label: String) {
    ORIGINAL("Original"),
    NOIR_MONO("Monochrome"),
    CRISP_CONTRAST("Crisp Contrast"),
    COOL_CYAN("Cool Cyber"),
    WARM_AMBER("Warm Glow"),
    INVERT("Invert")
}

enum class SwiftCropRatio(val label: String, val ratioX: Float?, val ratioY: Float?) {
    FREE("Full Frame", null, null),
    SQUARE("1:1 Square", 1f, 1f),
    LANDSCAPE_16_9("16:9 Wide", 16f, 9f),
    PORTRAIT_9_16("9:16 Wallpaper", 9f, 16f)
}

/**
 * Non-Destructive SWIFT Image Editor.
 * Loads any uploaded/cached/remote image, applies deterministic crop, color-matrix filters,
 * and optional caption watermark, then writes an independent EDITED PNG copy while
 * keeping the original source image untouched.
 */
object SwiftImageEditorEngine {

    suspend fun applyEdit(
        context: Context,
        source: ChatImageItem,
        filter: SwiftImageFilter = SwiftImageFilter.ORIGINAL,
        cropRatio: SwiftCropRatio = SwiftCropRatio.FREE,
        overlayCaption: String = ""
    ): Result<ChatImageItem> = withContext(Dispatchers.IO) {
        val rawBytes = SwiftImageAssistant.resolveImageBytes(context, source)
            ?: return@withContext Result.failure(IllegalStateException("Unable to load source image bytes for editing."))

        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
            ?: return@withContext Result.failure(IllegalStateException("Unsupported or corrupt image format."))

        try {
            val cropped = applyCenterCrop(decoded, cropRatio)
            val editedBitmap = Bitmap.createBitmap(
                cropped.width.coerceAtLeast(1),
                cropped.height.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888
            )
            val canvas = Canvas(editedBitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            buildColorMatrix(filter)?.let { matrix ->
                paint.colorFilter = ColorMatrixColorFilter(matrix)
            }
            canvas.drawBitmap(cropped, 0f, 0f, paint)

            val cleanCaption = overlayCaption.trim()
            if (cleanCaption.isNotBlank()) {
                drawCaptionBanner(canvas, editedBitmap.width, editedBitmap.height, cleanCaption)
            }

            val outStream = ByteArrayOutputStream()
            editedBitmap.compress(Bitmap.CompressFormat.PNG, 96, outStream)
            val outDir = File(context.filesDir, "swift_images/edited").apply { mkdirs() }
            val outFile = File(outDir, "edited_${System.currentTimeMillis()}.png")
            outFile.writeBytes(outStream.toByteArray())

            if (cropped !== decoded) cropped.recycle()
            decoded.recycle()
            editedBitmap.recycle()

            val tagParts = buildList {
                if (filter != SwiftImageFilter.ORIGINAL) add(filter.label)
                if (cropRatio != SwiftCropRatio.FREE) add(cropRatio.label)
                if (cleanCaption.isNotBlank()) add("Caption")
            }.ifEmpty { listOf("Edited") }.joinToString(" · ")

            Result.success(
                ChatImageItem(
                    id = UUID.randomUUID().toString(),
                    title = "${source.title.ifBlank { "Image" }} ($tagParts)",
                    localCachePath = outFile.absolutePath,
                    sourceName = "SWIFT Image Studio",
                    isGenerated = false,
                    pageUrl = source.pageUrl,
                    author = source.author,
                    license = source.license,
                    origin = LibraryOrigin.EDITED.code,
                    editedFromId = source.id
                )
            )
        } catch (e: Exception) {
            runCatching { decoded.recycle() }
            Result.failure(IllegalStateException("Image edit failed: ${e.message ?: "Unknown bitmap error"}"))
        }
    }

    internal fun applyCenterCrop(source: Bitmap, ratio: SwiftCropRatio): Bitmap {
        val rx = ratio.ratioX ?: return source
        val ry = ratio.ratioY ?: return source
        val targetAspect = rx / ry
        val srcW = source.width
        val srcH = source.height
        if (srcW <= 1 || srcH <= 1) return source
        val srcAspect = srcW.toFloat() / srcH.toFloat()

        return if (srcAspect > targetAspect) {
            val cropW = (srcH * targetAspect).toInt().coerceIn(1, srcW)
            val left = ((srcW - cropW) / 2).coerceAtLeast(0)
            Bitmap.createBitmap(source, left, 0, cropW, srcH)
        } else {
            val cropH = (srcW / targetAspect).toInt().coerceIn(1, srcH)
            val top = ((srcH - cropH) / 2).coerceAtLeast(0)
            Bitmap.createBitmap(source, 0, top, srcW, cropH)
        }
    }

    private fun buildColorMatrix(filter: SwiftImageFilter): ColorMatrix? {
        return when (filter) {
            SwiftImageFilter.ORIGINAL -> null
            SwiftImageFilter.NOIR_MONO -> ColorMatrix().apply { setSaturation(0f) }
            SwiftImageFilter.CRISP_CONTRAST -> ColorMatrix(
                floatArrayOf(
                    1.28f, 0f, 0f, 0f, -24f,
                    0f, 1.28f, 0f, 0f, -24f,
                    0f, 0f, 1.28f, 0f, -24f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            SwiftImageFilter.COOL_CYAN -> ColorMatrix(
                floatArrayOf(
                    0.92f, 0f, 0f, 0f, -8f,
                    0f, 1.04f, 0f, 0f, 6f,
                    0f, 0f, 1.18f, 0f, 16f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            SwiftImageFilter.WARM_AMBER -> ColorMatrix(
                floatArrayOf(
                    1.15f, 0f, 0f, 0f, 14f,
                    0f, 1.03f, 0f, 0f, 4f,
                    0f, 0f, 0.86f, 0f, -10f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            SwiftImageFilter.INVERT -> ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        }
    }

    private fun drawCaptionBanner(canvas: Canvas, width: Int, height: Int, caption: String) {
        val barHeight = (height * 0.14f).coerceIn(44f, 140f)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(175, 12, 13, 15)
        }
        canvas.drawRect(0f, height - barHeight, width.toFloat(), height.toFloat(), bgPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (barHeight * 0.42f).coerceIn(18f, 52f)
            textAlign = Paint.Align.CENTER
        }
        val bounds = Rect()
        textPaint.getTextBounds(caption, 0, caption.length, bounds)
        val yPos = height - barHeight / 2f + bounds.height() / 2f
        canvas.drawText(caption.take(48), width / 2f, yPos, textPaint)
    }
}
