package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.material3.Switch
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
import com.example.data.model.SwiftLanguageCatalog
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
    val autoSpeak by viewModel.autoSpeakResponses.collectAsState()
    val fetchedVoices by viewModel.elevenLabsVoices.collectAsState()
    var prefs by remember(savedVoice) { mutableStateOf(savedVoice) }
    var elevenConnected by remember(savedVoice) { mutableStateOf(viewModel.isElevenLabsConnected()) }
    var showResetVoiceDialog by remember { mutableStateOf(false) }
    var showElevenKeyDialog by remember { mutableStateOf(false) }
    var elevenKeyInput by remember { mutableStateOf("") }
    var elevenKeyError by remember { mutableStateOf<String?>(null) }
    var isConnectingEleven by remember { mutableStateOf(false) }
    var showAllLanguagesDialog by remember { mutableStateOf(false) }
    var langSearchQuery by remember { mutableStateOf("") }

    val voiceCatalog = remember(fetchedVoices) {
        fetchedVoices.ifEmpty { SwiftVoiceEngine.ELEVENLABS_PRESETS }
    }

    val cancelAndRevert: () -> Unit = {
        viewModel.voiceEngine.applyPreferences(savedVoice, persist = false)
        prefs = savedVoice
        onBack()
    }

    BackHandler(onBack = cancelAndRevert)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Voice & Language Studio", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = cancelAndRevert) {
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
            // Auto-Speak Replies Card
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Speak Wake & AI Replies Aloud", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text("SWIFT speaks when you say 'Swift' and replies in voice & chat", fontSize = 11.sp, color = Color.Gray)
                }
                Switch(
                    checked = autoSpeak,
                    onCheckedChange = { viewModel.setAutoSpeakResponses(it) },
                    modifier = Modifier.testTag("auto_speak_switch")
                )
            }

            Spacer(modifier = Modifier.height(14.dp))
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
                    onClick = {
                        if (!elevenConnected) {
                            elevenKeyError = null
                            showElevenKeyDialog = true
                        } else {
                            prefs = prefs.copy(provider = "elevenlabs")
                        }
                    },
                    label = { Text("ElevenLabs Neural API") }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            // ElevenLabs Step-by-Step Guide & Connection Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0F172A))
                    .border(1.dp, if (elevenConnected) Color(0xFF22C55E).copy(alpha = 0.5f) else Color(0xFF334155), RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (elevenConnected) Icons.Default.CloudDone else Icons.Default.Key,
                            contentDescription = null,
                            tint = if (elevenConnected) Color(0xFF22C55E) else Color(0xFF38BDF8),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (elevenConnected) "ElevenLabs Connected (${voiceCatalog.size} voices)" else "Connect ElevenLabs for Voice Switching",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "1. Connect your ElevenLabs API key  2. Sync voices from your account  3. Pick any voice below and Save!",
                    fontSize = 11.sp,
                    color = Color(0xFF94A3B8)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            elevenKeyError = null
                            showElevenKeyDialog = true
                        },
                        modifier = Modifier.weight(1f).testTag("connect_elevenlabs_voice_button")
                    ) {
                        Text(if (elevenConnected) "Update Key" else "Connect Key", fontSize = 12.sp)
                    }
                    if (elevenConnected) {
                        OutlinedButton(
                            onClick = { viewModel.fetchElevenLabsVoices() },
                            modifier = Modifier.weight(1f).testTag("refresh_elevenlabs_voices_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Sync Voices", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                viewModel.updateElevenLabsKey("")
                                elevenConnected = false
                                prefs = prefs.copy(provider = "android_tts")
                            }
                        ) {
                            Text("Remove", fontSize = 12.sp, color = Color(0xFFFCA5A5))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("Voice Selector (${voiceCatalog.size} Voices)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text("Tap a voice to switch SWIFT's active voice:", fontSize = 11.sp, color = Color.Gray)
            Spacer(modifier = Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(voiceCatalog, key = { it.voiceId }) { preset ->
                    val isSelected = prefs.elevenLabsVoiceId == preset.voiceId
                    Column(
                        modifier = Modifier
                            .width(155.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) Color(0xFF0284C7).copy(alpha = 0.22f) else MaterialTheme.colorScheme.surface)
                            .border(
                                1.5.dp,
                                if (isSelected) Color(0xFF38BDF8) else MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable {
                                prefs = prefs.copy(
                                    provider = if (elevenConnected) "elevenlabs" else prefs.provider,
                                    voiceId = preset.voiceId,
                                    elevenLabsVoiceId = preset.voiceId,
                                    voiceName = preset.name,
                                    gender = preset.gender,
                                    style = preset.style,
                                    accentLabel = preset.accent
                                )
                            }
                            .padding(10.dp)
                    ) {
                        Text(
                            preset.name,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isSelected) Color(0xFF38BDF8) else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            "${preset.gender.replaceFirstChar { it.uppercase() }} · ${preset.accent}",
                            fontSize = 10.sp,
                            color = Color.Gray,
                            maxLines = 1
                        )
                        Text(
                            preset.style,
                            fontSize = 10.sp,
                            color = Color(0xFF94A3B8),
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("Language (Speaking, Listening & Typing)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text("Defaults: English (US) & English (UK) — or pick any global language:", fontSize = 11.sp, color = Color.Gray)
            Spacer(modifier = Modifier.height(6.dp))
            val currentLangSpec = SwiftLanguageCatalog.findByCode(prefs.languageCode)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                SwiftLanguageCatalog.PRIMARY_DEFAULTS.forEach { defCode ->
                    val spec = SwiftLanguageCatalog.findByCode(defCode)
                    FilterChip(
                        selected = prefs.languageCode.equals(spec.code, ignoreCase = true),
                        onClick = { prefs = prefs.copy(languageCode = spec.code, accentLabel = spec.label) },
                        label = { Text(spec.label, fontSize = 12.sp) }
                    )
                }
                OutlinedButton(
                    onClick = { showAllLanguagesDialog = true },
                    modifier = Modifier.testTag("open_all_languages_button")
                ) {
                    Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("All (${SwiftLanguageCatalog.ALL_LANGUAGES.size})", fontSize = 12.sp)
                }
            }
            if (currentLangSpec.code !in SwiftLanguageCatalog.PRIMARY_DEFAULTS) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Selected: ${currentLangSpec.label} (${currentLangSpec.nativeName})",
                    fontSize = 12.sp,
                    color = Color(0xFF38BDF8),
                    fontWeight = FontWeight.Medium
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
                        viewModel.voiceEngine.applyPreferences(prefs, persist = true)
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
                    onClick = { showResetVoiceDialog = true },
                    modifier = Modifier.weight(1f).testTag("voice_reset_button")
                ) {
                    Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Reset Default")
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = cancelAndRevert,
                modifier = Modifier.fillMaxWidth().testTag("voice_cancel_button")
            ) {
                Text("Cancel")
            }

            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = {
                    scope.launch {
                        viewModel.voiceEngine.applyPreferences(prefs, persist = true)
                        viewModel.cloudSyncManager.savePrivacyAndVoicePreferences(voice = prefs)
                        viewModel.showNotification("Voice & language settings saved (${currentLangSpec.label})")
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

    if (showElevenKeyDialog) {
        AlertDialog(
            onDismissRequest = { if (!isConnectingEleven) showElevenKeyDialog = false },
            title = { Text("Connect ElevenLabs API", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Paste your ElevenLabs xi-api-key. SWIFT verifies it live and downloads all your voices into encrypted storage so you can switch voices anytime.",
                        fontSize = 12.sp,
                        color = Color(0xFF94A3B8)
                    )
                    OutlinedTextField(
                        value = elevenKeyInput,
                        onValueChange = { elevenKeyInput = it; elevenKeyError = null },
                        label = { Text("ElevenLabs API Key") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("elevenlabs_key_input")
                    )
                    if (elevenKeyError != null) {
                        Text(elevenKeyError.orEmpty(), color = Color(0xFFEF4444), fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isConnectingEleven && elevenKeyInput.isNotBlank(),
                    onClick = {
                        isConnectingEleven = true
                        elevenKeyError = null
                        scope.launch {
                            val res = viewModel.connectElevenLabsKeyAndSwitch(elevenKeyInput)
                            isConnectingEleven = false
                            res.onSuccess { msg ->
                                elevenConnected = true
                                prefs = prefs.copy(provider = "elevenlabs")
                                showElevenKeyDialog = false
                                elevenKeyInput = ""
                                viewModel.showNotification(msg)
                            }.onFailure { err ->
                                elevenKeyError = err.message ?: "Unable to verify ElevenLabs API key."
                            }
                        }
                    },
                    modifier = Modifier.testTag("confirm_elevenlabs_key_button")
                ) {
                    Text(if (isConnectingEleven) "Verifying..." else "Connect & Load Voices")
                }
            },
            dismissButton = {
                TextButton(enabled = !isConnectingEleven, onClick = { showElevenKeyDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showAllLanguagesDialog) {
        val list = SwiftLanguageCatalog.search(langSearchQuery)
        AlertDialog(
            onDismissRequest = { showAllLanguagesDialog = false },
            title = { Text("Select SWIFT Language", fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = langSearchQuery,
                        onValueChange = { langSearchQuery = it },
                        placeholder = { Text("Search language (English, Tagalog, Spanish...)", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        list.forEach { spec ->
                            val selected = prefs.languageCode.equals(spec.code, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) Color(0xFF0284C7).copy(alpha = 0.25f) else Color(0xFF1E293B))
                                    .clickable {
                                        prefs = prefs.copy(languageCode = spec.code, accentLabel = spec.label)
                                        showAllLanguagesDialog = false
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(spec.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                    Text(spec.nativeName, fontSize = 11.sp, color = Color(0xFF94A3B8))
                                }
                                if (selected) {
                                    Text("✓", color = Color(0xFF22C55E), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAllLanguagesDialog = false }) { Text("Close") }
            }
        )
    }

    if (showResetVoiceDialog) {
        AlertDialog(
            onDismissRequest = { showResetVoiceDialog = false },
            title = { Text("Reset Voice Draft?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Resets your draft sliders, language (English US), and preset to defaults. Tap Cancel on the screen anytime to keep your previous saved voice.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        prefs = com.example.data.model.SwiftVoicePreferences()
                        showResetVoiceDialog = false
                        viewModel.showNotification("Voice draft reset to defaults")
                    }
                ) { Text("Reset Draft") }
            },
            dismissButton = {
                TextButton(onClick = { showResetVoiceDialog = false }) { Text("Keep Editing") }
            }
        )
    }
}
