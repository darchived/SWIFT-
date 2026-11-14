package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.SwiftProfileCatalog
import com.example.data.model.SwiftUserProfile
import com.example.data.profile.SwiftAvatarManager
import com.example.ui.SwiftMainViewModel
import com.example.util.SwiftVoiceEngine
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun SwiftAvatarBadge(
    profile: SwiftUserProfile?,
    localAvatarVersion: Long,
    sizeDp: Int,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val bgColor = remember(profile?.avatarBgHex) {
        try { Color(android.graphics.Color.parseColor(profile?.avatarBgHex ?: "#1E293B")) } catch (_: Exception) { Color(0xFF1E293B) }
    }
    val accentColor = remember(profile?.avatarAccentHex) {
        try { Color(android.graphics.Color.parseColor(profile?.avatarAccentHex ?: "#38BDF8")) } catch (_: Exception) { Color(0xFF38BDF8) }
    }
    val localBmp = remember(profile?.userId, profile?.avatarType, localAvatarVersion) {
        val uid = profile?.userId.orEmpty()
        if (profile?.avatarType == "custom" && uid.isNotBlank()) {
            val file = SwiftAvatarManager.getLocalAvatarFile(context, uid)
            if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
        } else null
    }
    val borderWidth = when (profile?.avatarDecoration) {
        "None" -> 0.dp
        "Neon Halo" -> 4.dp
        "Hex Shield" -> 3.dp
        else -> 2.5.dp
    }
    val badgeShape = if (profile?.avatarDecoration == "Hex Shield") RoundedCornerShape(22.dp) else CircleShape

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(sizeDp.dp)
            .clip(badgeShape)
            .background(bgColor)
            .then(
                if (borderWidth > 0.dp) Modifier.border(borderWidth, accentColor, badgeShape) else Modifier
            )
    ) {
        if (localBmp != null) {
            Image(
                bitmap = localBmp.asImageBitmap(),
                contentDescription = "Profile Avatar",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            val spec = SwiftProfileCatalog.BUILTIN_AVATARS.firstOrNull { it.id == profile?.builtinAvatarId }
                ?: SwiftProfileCatalog.BUILTIN_AVATARS.first()
            Text(text = spec.symbol, fontSize = (sizeDp * 0.42).sp, color = accentColor, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileCustomizationScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by viewModel.swiftProfile.collectAsState()
    val localAvatarVersion by viewModel.localAvatarVersion.collectAsState()

    var displayName by remember(profile) { mutableStateOf(profile?.displayName.orEmpty()) }
    var bio by remember(profile) { mutableStateOf(profile?.bio.orEmpty()) }
    var builtinId by remember(profile) { mutableStateOf(profile?.builtinAvatarId ?: "neural_core") }
    var avatarType by remember(profile) { mutableStateOf(profile?.avatarType ?: "builtin") }
    var bgHex by remember(profile) { mutableStateOf(profile?.avatarBgHex ?: "#1E293B") }
    var accentHex by remember(profile) { mutableStateOf(profile?.avatarAccentHex ?: "#38BDF8") }
    var decoration by remember(profile) { mutableStateOf(profile?.avatarDecoration ?: "Pulse Ring") }
    var themeName by remember(profile) { mutableStateOf(profile?.profileTheme ?: "Midnight Slate") }
    var isSaving by remember { mutableStateOf(false) }

    // Interactive Cropper state
    var pendingCropBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var cropZoom by remember { mutableFloatStateOf(1.2f) }
    var cropPanX by remember { mutableFloatStateOf(0f) }
    var cropPanY by remember { mutableFloatStateOf(0f) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            SwiftAvatarManager.decodeForCropper(context, uri)
                .onSuccess { candidate ->
                    pendingCropBitmap = candidate.bitmap
                    cropZoom = 1.2f
                    cropPanX = 0f
                    cropPanY = 0f
                }
                .onFailure { viewModel.showNotification(it.message ?: "Unable to open image") }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Customize Profile & Avatar", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .testTag("profile_customization_screen")
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                val previewProf = (profile ?: SwiftUserProfile()).copy(
                    avatarType = avatarType,
                    builtinAvatarId = builtinId,
                    avatarBgHex = bgHex,
                    avatarAccentHex = accentHex,
                    avatarDecoration = decoration
                )
                SwiftAvatarBadge(previewProf, localAvatarVersion, 88)
                Spacer(modifier = Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier.fillMaxWidth().testTag("upload_avatar_photo_button")
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Upload & Crop Photo")
                    }
                    if (avatarType == "custom") {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    viewModel.cloudSyncManager.removeCustomAvatar(builtinId)
                                    avatarType = "builtin"
                                    viewModel.showNotification("Custom avatar removed")
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Remove Custom Photo")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text("Built-in Avatars", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(SwiftProfileCatalog.BUILTIN_AVATARS) { av ->
                    val selected = avatarType == "builtin" && builtinId == av.id
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(Color(android.graphics.Color.parseColor(av.defaultBgHex)))
                            .border(2.dp, if (selected) Color.White else Color.DarkGray, CircleShape)
                            .clickable {
                                avatarType = "builtin"
                                builtinId = av.id
                                bgHex = av.defaultBgHex
                                accentHex = av.defaultAccentHex
                            }
                    ) {
                        Text(av.symbol, fontSize = 22.sp, color = Color(android.graphics.Color.parseColor(av.defaultAccentHex)))
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text("Avatar Decoration & Frame", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SwiftProfileCatalog.AVATAR_DECORATIONS) { deco ->
                    FilterChip(
                        selected = decoration == deco,
                        onClick = { decoration = deco },
                        label = { Text(deco, fontSize = 12.sp) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("Accent Ring Color", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(SwiftProfileCatalog.ACCENT_SWATCHES) { hex ->
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(android.graphics.Color.parseColor(hex)))
                            .border(2.dp, if (accentHex == hex) Color.White else Color.Transparent, CircleShape)
                            .clickable { accentHex = hex }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("Profile Card Theme", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SwiftProfileCatalog.PROFILE_THEMES) { t ->
                    FilterChip(
                        selected = themeName == t.name,
                        onClick = { themeName = t.name },
                        label = { Text(t.name, fontSize = 12.sp) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text("Display Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("profile_display_name_input")
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = bio,
                onValueChange = { bio = it },
                label = { Text("Bio / About (max 300 chars)") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth().testTag("profile_bio_input")
            )

            Spacer(modifier = Modifier.height(22.dp))
            Button(
                enabled = !isSaving,
                onClick = {
                    isSaving = true
                    scope.launch {
                        val res = viewModel.cloudSyncManager.updateProfileDetails(
                            displayName = displayName,
                            bio = bio,
                            builtinAvatarId = builtinId,
                            avatarType = avatarType,
                            avatarBgHex = bgHex,
                            avatarAccentHex = accentHex,
                            avatarDecoration = decoration,
                            profileTheme = themeName
                        )
                        isSaving = false
                        res.onSuccess {
                            viewModel.showNotification("Profile customization saved & synced")
                            onBack()
                        }.onFailure {
                            viewModel.showNotification(it.message ?: "Save failed")
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("save_profile_customization_button")
            ) {
                Text(if (isSaving) "Saving..." else "Save Profile Changes", fontWeight = FontWeight.Bold)
            }
        }
    }

    pendingCropBitmap?.let { bmp ->
        AlertDialog(
            onDismissRequest = { pendingCropBitmap = null },
            title = { Text("Adjust & Crop Avatar", fontWeight = FontWeight.Bold) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Drag image to reposition and adjust zoom:", fontSize = 12.sp, color = Color.Gray)
                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(180.dp)
                            .clip(CircleShape)
                            .background(Color.Black)
                            .border(2.dp, Color(0xFF38BDF8), CircleShape)
                            .pointerInput(Unit) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    cropPanX = (cropPanX + dragAmount.x / 120f).coerceIn(-1f, 1f)
                                    cropPanY = (cropPanY + dragAmount.y / 120f).coerceIn(-1f, 1f)
                                }
                            }
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Crop preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .offset { IntOffset((cropPanX * 36).roundToInt(), (cropPanY * 36).roundToInt()) }
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Zoom: ${"%.1f".format(cropZoom)}x", fontSize = 12.sp)
                    Slider(value = cropZoom, onValueChange = { cropZoom = it }, valueRange = 1.0f..3.0f)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            val bytes = SwiftAvatarManager.renderCroppedJpeg(bmp, cropZoom, cropPanX, cropPanY)
                            val res = viewModel.cloudSyncManager.uploadCustomAvatar(bytes)
                            pendingCropBitmap = null
                            res.onSuccess {
                                avatarType = "custom"
                                viewModel.showNotification("Avatar uploaded (${bytes.size / 1024} KB)")
                            }.onFailure {
                                viewModel.showNotification(it.message ?: "Avatar upload failed")
                            }
                        }
                    }
                ) { Text("Save Avatar") }
            },
            dismissButton = {
                TextButton(onClick = { pendingCropBitmap = null }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoicePersonalizationScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val savedVoice by viewModel.voicePreferences.collectAsState()
    var prefs by remember(savedVoice) { mutableStateOf(savedVoice) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Voice Personalization", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .testTag("voice_personalization_screen")
        ) {
            Text("Voice Engine Provider", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = prefs.provider == "android_tts",
                    onClick = { prefs = prefs.copy(provider = "android_tts") },
                    label = { Text("Android Device TTS") }
                )
                FilterChip(
                    selected = prefs.provider == "elevenlabs",
                    onClick = { prefs = prefs.copy(provider = "elevenlabs") },
                    label = { Text("ElevenLabs Neural API") }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("Gender & Tone", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("male", "female", "neutral").forEach { g ->
                    FilterChip(
                        selected = prefs.gender == g,
                        onClick = { prefs = prefs.copy(gender = g) },
                        label = { Text(g.replaceFirstChar { it.uppercase() }) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("Speaking Style", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SwiftVoiceEngine.VOICE_STYLES) { st ->
                    FilterChip(
                        selected = prefs.style == st,
                        onClick = { prefs = prefs.copy(style = st) },
                        label = { Text(st) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("Voice Preset", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SwiftVoiceEngine.ELEVENLABS_PRESETS) { preset ->
                    FilterChip(
                        selected = prefs.elevenLabsVoiceId == preset.voiceId,
                        onClick = {
                            prefs = prefs.copy(
                                elevenLabsVoiceId = preset.voiceId,
                                voiceName = preset.name,
                                gender = preset.gender,
                                style = preset.style,
                                accentLabel = preset.accent
                            )
                        },
                        label = { Text(preset.name, fontSize = 12.sp) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("Language & Accent", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SwiftVoiceEngine.SUPPORTED_LANGUAGES) { (code, label) ->
                    FilterChip(
                        selected = prefs.languageCode == code,
                        onClick = { prefs = prefs.copy(languageCode = code, accentLabel = label) },
                        label = { Text(label, fontSize = 12.sp) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text("Speaking Speed: ${"%.2f".format(prefs.speed)}x", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Slider(value = prefs.speed, onValueChange = { prefs = prefs.copy(speed = it) }, valueRange = 0.5f..2.0f)

            Text("Pitch: ${"%.2f".format(prefs.pitch)}x", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Slider(value = prefs.pitch, onValueChange = { prefs = prefs.copy(pitch = it) }, valueRange = 0.4f..1.6f)

            Text("Volume: ${(prefs.volume * 100).toInt()}%", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Slider(value = prefs.volume, onValueChange = { prefs = prefs.copy(volume = it) }, valueRange = 0.1f..1.0f)

            Spacer(modifier = Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        viewModel.voiceEngine.applyPreferences(prefs)
                        viewModel.voiceEngine.previewCurrentVoice()
                    },
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                    modifier = Modifier.weight(1f).testTag("voice_preview_button")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Preview Voice")
                }
                OutlinedButton(
                    onClick = {
                        prefs = viewModel.voiceEngine.resetToDefault()
                        viewModel.showNotification("Voice settings reset to defaults")
                    },
                    modifier = Modifier.weight(1f).testTag("voice_reset_button")
                ) {
                    Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Reset Default")
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = {
                    scope.launch {
                        viewModel.voiceEngine.applyPreferences(prefs)
                        viewModel.cloudSyncManager.savePrivacyAndVoicePreferences(voice = prefs)
                        viewModel.showNotification("Voice settings saved & synced")
                        onBack()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("save_voice_settings_button")
            ) {
                Text("Save Voice Personalization", fontWeight = FontWeight.Bold)
            }
        }
    }
}
