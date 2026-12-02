package com.example.system

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class SwiftAudioRecordingState(
    val isRecording: Boolean = false,
    val activeFilePath: String? = null,
    val lastSavedPath: String? = null,
    val statusMessage: String = "Idle"
)

/**
 * Real Android Microphone Audio Recorder (`MediaRecorder` AAC `.m4a`).
 * Strictly requires `RECORD_AUDIO` permission and exports completed clips to MediaStore Audio.
 */
object SwiftAudioRecorderManager {
    private const val TAG = "SwiftAudioRecorder"

    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null

    private val _state = MutableStateFlow(SwiftAudioRecordingState())
    val state: StateFlow<SwiftAudioRecordingState> = _state.asStateFlow()

    @Synchronized
    fun startRecording(context: Context): Pair<Boolean, String> {
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            return false to "Microphone permission (RECORD_AUDIO) is required to record audio."
        }
        if (_state.value.isRecording && recorder != null) {
            return true to "Audio recording is already active (${currentFile?.name ?: "recording.m4a"})."
        }

        return try {
            val dir = File(context.filesDir, "audio_recordings").apply { mkdirs() }
            val outFile = File(dir, "swift_voice_${System.currentTimeMillis()}.m4a")
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128_000)
                setAudioSamplingRate(44_100)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            recorder = mr
            currentFile = outFile
            _state.value = SwiftAudioRecordingState(
                isRecording = true,
                activeFilePath = outFile.absolutePath,
                lastSavedPath = _state.value.lastSavedPath,
                statusMessage = "Recording microphone audio (${outFile.name})"
            )
            true to "Audio recording started (${outFile.name}). Say \"stop audio recording\" when finished."
        } catch (e: Exception) {
            Log.e(TAG, "Audio recording start failed: ${e.message}", e)
            runCatching { recorder?.release() }
            recorder = null
            currentFile = null
            false to "Could not start audio recording: ${e.message ?: "hardware error"}"
        }
    }

    @Synchronized
    fun stopRecording(context: Context): Pair<Boolean, String> {
        val active = recorder
        val file = currentFile
        recorder = null
        currentFile = null

        if (active == null || file == null) {
            _state.value = _state.value.copy(isRecording = false, activeFilePath = null)
            return false to "No active audio recording to stop."
        }

        return try {
            runCatching { active.stop() }
            runCatching { active.reset() }
            runCatching { active.release() }

            var savedRef = file.absolutePath
            if (file.exists() && file.length() > 0L) {
                exportToMediaStore(context, file)?.let { uriStr ->
                    savedRef = uriStr
                }
            }
            _state.value = SwiftAudioRecordingState(
                isRecording = false,
                activeFilePath = null,
                lastSavedPath = savedRef,
                statusMessage = "Audio recording saved ($savedRef)"
            )
            true to "Audio recording stopped and saved to $savedRef."
        } catch (e: Exception) {
            Log.e(TAG, "Audio recording stop failed: ${e.message}", e)
            _state.value = _state.value.copy(isRecording = false, activeFilePath = null)
            false to "Failed stopping audio recording: ${e.message}"
        }
    }

    private fun exportToMediaStore(context: Context, file: File): String? {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/SWIFT Recordings")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri.toString()
        } catch (e: Exception) {
            Log.w(TAG, "MediaStore audio export skipped: ${e.message}")
            null
        }
    }
}
