package com.example.system

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

data class SwiftScreenCaptureStatus(
    val isRecording: Boolean = false,
    val isCapturingScreenshot: Boolean = false,
    val activeRecordingPath: String? = null,
    val lastSavedRecordingPath: String? = null,
    val lastScreenshotPath: String? = null,
    val lastScreenshotUri: String? = null,
    val statusMessage: String = "Idle",
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class SwiftScreenshotArtifact(
    val id: String,
    val filePath: String,
    val galleryUri: String?,
    val width: Int,
    val height: Int,
    val analyzeAfterCapture: Boolean = false,
    val capturedAtMs: Long = System.currentTimeMillis()
)

/**
 * Real Android MediaProjection Foreground Service for:
 * 1) Single-frame hardware display screenshot capture -> PNG saved to Pictures/SWIFT Screenshots + app cache
 * 2) Live screen video recording (.mp4 via MediaRecorder) -> saved to Movies/SWIFT Recordings
 *
 * Requires explicit Android MediaProjection consent obtained via MediaProjectionManager.createScreenCaptureIntent().
 */
class SwiftScreenCaptureService : Service() {

    companion object {
        private const val TAG = "SwiftScreenCaptureSvc"
        private const val CHANNEL_ID = "swift_screen_capture_channel"
        private const val NOTIFICATION_ID = 3190

        const val ACTION_CAPTURE_SCREENSHOT = "com.example.action.CAPTURE_SCREENSHOT"
        const val ACTION_START_RECORDING = "com.example.action.START_SCREEN_RECORDING"
        const val ACTION_STOP_RECORDING = "com.example.action.STOP_SCREEN_RECORDING"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_ANALYZE_AFTER = "extra_analyze_after"

        private val _captureStatus = MutableStateFlow(SwiftScreenCaptureStatus())
        val captureStatus: StateFlow<SwiftScreenCaptureStatus> = _captureStatus.asStateFlow()

        private val _latestScreenshotEvent = MutableStateFlow<SwiftScreenshotArtifact?>(null)
        val latestScreenshotEvent: StateFlow<SwiftScreenshotArtifact?> = _latestScreenshotEvent.asStateFlow()

        fun startScreenshotCapture(
            context: Context,
            resultCode: Int,
            data: Intent,
            analyzeAfter: Boolean = false
        ) {
            val intent = Intent(context, SwiftScreenCaptureService::class.java).apply {
                action = ACTION_CAPTURE_SCREENSHOT
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
                putExtra(EXTRA_ANALYZE_AFTER, analyzeAfter)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun startScreenRecording(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, SwiftScreenCaptureService::class.java).apply {
                action = ACTION_START_RECORDING
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopScreenRecording(context: Context): Boolean {
            if (!_captureStatus.value.isRecording) return false
            context.startService(
                Intent(context, SwiftScreenCaptureService::class.java).apply {
                    action = ACTION_STOP_RECORDING
                }
            )
            return true
        }

        fun persistCapturedBitmap(
            context: Context,
            bitmap: Bitmap,
            analyzeAfter: Boolean = false
        ): SwiftScreenshotArtifact {
            val ts = System.currentTimeMillis()
            val dir = File(context.filesDir, "screenshots").apply { mkdirs() }
            val localFile = File(dir, "swift_screenshot_$ts.png")
            FileOutputStream(localFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }

            val galleryUri = savePngToMediaStore(context, localFile.name, bitmap)
            val artifact = SwiftScreenshotArtifact(
                id = "shot_$ts",
                filePath = localFile.absolutePath,
                galleryUri = galleryUri?.toString(),
                width = bitmap.width,
                height = bitmap.height,
                analyzeAfterCapture = analyzeAfter,
                capturedAtMs = ts
            )
            _captureStatus.value = _captureStatus.value.copy(
                isCapturingScreenshot = false,
                lastScreenshotPath = localFile.absolutePath,
                lastScreenshotUri = galleryUri?.toString(),
                statusMessage = "Screenshot saved (${bitmap.width}×${bitmap.height})",
                updatedAtMs = ts
            )
            _latestScreenshotEvent.value = artifact
            return artifact
        }

        fun consumeScreenshotEvent(id: String) {
            if (_latestScreenshotEvent.value?.id == id) {
                _latestScreenshotEvent.value = null
            }
        }

        private fun savePngToMediaStore(context: Context, fileName: String, bitmap: Bitmap): Uri? {
            return try {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/SWIFT Screenshots")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                uri
            } catch (e: Exception) {
                Log.w(TAG, "MediaStore screenshot export failed: ${e.message}")
                null
            }
        }
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var mediaRecorder: MediaRecorder? = null
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private var recordingTempFile: File? = null
    private val screenshotFrameCaptured = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_RECORDING -> {
                finalizeAndSaveRecording()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CAPTURE_SCREENSHOT -> {
                ensureChannel()
                promoteForeground("Capturing screenshot...")
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
                val analyzeAfter = intent.getBooleanExtra(EXTRA_ANALYZE_AFTER, false)
                if (code != Activity.RESULT_OK || data == null) {
                    _captureStatus.value = _captureStatus.value.copy(
                        isCapturingScreenshot = false,
                        statusMessage = "Screen capture permission was not granted."
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }
                captureSingleScreenshot(code, data, analyzeAfter)
            }
            ACTION_START_RECORDING -> {
                ensureChannel()
                promoteForeground("Recording screen video...", includeStopAction = true)
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
                if (code != Activity.RESULT_OK || data == null) {
                    _captureStatus.value = _captureStatus.value.copy(
                        isRecording = false,
                        statusMessage = "Screen recording permission was not granted."
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }
                beginVideoRecording(code, data)
            }
        }
        return START_NOT_STICKY
    }

    private fun promoteForeground(contentText: String, includeStopAction: Boolean = false) {
        val notification = buildNotification(contentText, includeStopAction)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun captureSingleScreenshot(resultCode: Int, data: Intent, analyzeAfter: Boolean) {
        screenshotFrameCaptured.set(false)
        _captureStatus.value = _captureStatus.value.copy(
            isCapturingScreenshot = true,
            statusMessage = "Capturing screen frame..."
        )
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mpm.getMediaProjection(resultCode, data) ?: run {
                _captureStatus.value = _captureStatus.value.copy(
                    isCapturingScreenshot = false,
                    statusMessage = "Failed to initialize MediaProjection."
                )
                stopSelf()
                return
            }
            mediaProjection = projection
            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    cleanUpProjectionOnly()
                }
            }, Handler(Looper.getMainLooper()))

            workerThread = HandlerThread("SwiftShotWorker").apply { start() }
            workerHandler = Handler(workerThread!!.looper)

            val metrics = resources.displayMetrics
            val width = metrics.widthPixels.coerceIn(480, 1440)
            val height = metrics.heightPixels.coerceIn(640, 3200)
            val reader = ImageReader.newInstance(width, height, android.graphics.PixelFormat.RGBA_8888, 2)
            imageReader = reader

            reader.setOnImageAvailableListener({ r ->
                if (!screenshotFrameCaptured.compareAndSet(false, true)) return@setOnImageAvailableListener
                val image = r.acquireLatestImage()
                if (image == null) {
                    screenshotFrameCaptured.set(false)
                    return@setOnImageAvailableListener
                }
                try {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * width
                    val paddedWidth = width + (rowPadding / pixelStride.coerceAtLeast(1))
                    val rawBmp = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
                    rawBmp.copyPixelsFromBuffer(buffer)
                    val cropped = Bitmap.createBitmap(rawBmp, 0, 0, width, height)
                    rawBmp.recycle()

                    persistCapturedBitmap(this, cropped, analyzeAfter)
                    cropped.recycle()
                } catch (e: Exception) {
                    Log.e(TAG, "Screenshot decode error: ${e.message}", e)
                    _captureStatus.value = _captureStatus.value.copy(
                        isCapturingScreenshot = false,
                        statusMessage = "Screenshot failed: ${e.message}"
                    )
                } finally {
                    image.close()
                    cleanUpProjectionOnly()
                    stopSelf()
                }
            }, workerHandler)

            virtualDisplay = projection.createVirtualDisplay(
                "SwiftScreenshotDisplay",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                workerHandler
            )
        } catch (e: Exception) {
            Log.e(TAG, "Single screenshot failed: ${e.message}", e)
            _captureStatus.value = _captureStatus.value.copy(
                isCapturingScreenshot = false,
                statusMessage = "Screenshot capture error: ${e.message}"
            )
            cleanUpProjectionOnly()
            stopSelf()
        }
    }

    private fun beginVideoRecording(resultCode: Int, data: Intent) {
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mpm.getMediaProjection(resultCode, data) ?: run {
                _captureStatus.value = _captureStatus.value.copy(
                    isRecording = false,
                    statusMessage = "Unable to create MediaProjection session."
                )
                stopSelf()
                return
            }
            mediaProjection = projection
            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    finalizeAndSaveRecording()
                    stopSelf()
                }
            }, Handler(Looper.getMainLooper()))

            val metrics = resources.displayMetrics
            // Clamp to even encoder-friendly resolution (e.g., 720p portrait)
            val width = 720
            val rawHeight = ((metrics.heightPixels.toFloat() / metrics.widthPixels.coerceAtLeast(1)) * width).toInt()
            val height = (rawHeight.coerceIn(720, 1920) / 2) * 2

            val dir = File(filesDir, "recordings").apply { mkdirs() }
            val outFile = File(dir, "swift_screen_${System.currentTimeMillis()}.mp4")
            recordingTempFile = outFile

            val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }

            recorder.apply {
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                if (hasMic) {
                    runCatching { setAudioSource(MediaRecorder.AudioSource.MIC) }
                }
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(outFile.absolutePath)
                setVideoSize(width, height)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                if (hasMic) {
                    runCatching {
                        setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        setAudioEncodingBitRate(96_000)
                        setAudioSamplingRate(44_100)
                    }
                }
                setVideoEncodingBitRate(4_500_000)
                setVideoFrameRate(30)
                prepare()
            }
            mediaRecorder = recorder

            virtualDisplay = projection.createVirtualDisplay(
                "SwiftScreenRecorder",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                recorder.surface,
                null,
                null
            )
            recorder.start()

            _captureStatus.value = _captureStatus.value.copy(
                isRecording = true,
                activeRecordingPath = outFile.absolutePath,
                statusMessage = "Recording screen (${width}×${height}${if (hasMic) " + mic audio" else ""})",
                updatedAtMs = System.currentTimeMillis()
            )
        } catch (e: Exception) {
            Log.e(TAG, "Screen recording start failed: ${e.message}", e)
            cleanUpProjectionOnly()
            _captureStatus.value = _captureStatus.value.copy(
                isRecording = false,
                activeRecordingPath = null,
                statusMessage = "Screen recording failed: ${e.message}"
            )
            stopSelf()
        }
    }

    private fun finalizeAndSaveRecording() {
        val tempFile = recordingTempFile
        recordingTempFile = null
        try {
            mediaRecorder?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "MediaRecorder stop warning: ${e.message}")
        }
        runCatching { mediaRecorder?.reset() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
        cleanUpProjectionOnly()

        var finalPath = tempFile?.absolutePath
        if (tempFile != null && tempFile.exists() && tempFile.length() > 0L) {
            val exportedUri = exportMp4ToMediaStore(this, tempFile)
            if (exportedUri != null) {
                finalPath = exportedUri.toString()
            }
        }

        _captureStatus.value = _captureStatus.value.copy(
            isRecording = false,
            activeRecordingPath = null,
            lastSavedRecordingPath = finalPath,
            statusMessage = if (finalPath != null) "Screen recording saved ($finalPath)" else "Screen recording stopped.",
            updatedAtMs = System.currentTimeMillis()
        )
    }

    private fun exportMp4ToMediaStore(context: Context, file: File): Uri? {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/SWIFT Recordings")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (e: Exception) {
            Log.w(TAG, "MediaStore video export failed: ${e.message}")
            null
        }
    }

    private fun cleanUpProjectionOnly() {
        runCatching { virtualDisplay?.release() }
        runCatching { imageReader?.close() }
        runCatching { mediaProjection?.stop() }
        runCatching { workerThread?.quitSafely() }
        virtualDisplay = null
        imageReader = null
        mediaProjection = null
        workerThread = null
        workerHandler = null
    }

    override fun onDestroy() {
        if (mediaRecorder != null) {
            finalizeAndSaveRecording()
        } else {
            cleanUpProjectionOnly()
        }
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "SWIFT Screen Capture & Recording",
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
        }
    }

    private fun buildNotification(text: String, includeStopAction: Boolean): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.swift_logo)
            .setContentTitle("SWIFT Screen Capture")
            .setContentText(text)
            .setOngoing(true)

        if (includeStopAction) {
            val stopPending = PendingIntent.getService(
                this,
                3191,
                Intent(this, SwiftScreenCaptureService::class.java).apply { action = ACTION_STOP_RECORDING },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Stop Recording", stopPending)
        }
        return builder.build()
    }
}
