package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.auth.AuthFlowOutcome
import com.example.data.model.SwiftProfileCatalog
import com.example.data.profile.SwiftAvatarManager
import com.example.ui.SwiftMainViewModel
import com.example.ui.theme.SwiftBlack
import com.example.ui.theme.SwiftDarkBorder
import com.example.ui.theme.SwiftDarkSurface
import com.example.ui.theme.SwiftTextGrey
import com.example.ui.theme.btnBounce
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun GoogleProfileSetupScreen(
    viewModel: SwiftMainViewModel
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val suggestedName by viewModel.googleSetupHintName.collectAsState()
    val email by viewModel.googleSetupEmail.collectAsState()

    var username by remember(suggestedName) {
        mutableStateOf(
            suggestedName.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(18)
        )
    }
    var displayName by remember(suggestedName) { mutableStateOf(suggestedName) }
    var selectedAvatarId by remember { mutableStateOf("neural_core") }
    var customAvatarBytes by remember { mutableStateOf<ByteArray?>(null) }
    var customPreviewBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            SwiftAvatarManager.decodeForCropper(context, uri)
                .onSuccess { candidate ->
                    val jpeg = SwiftAvatarManager.renderCroppedJpeg(candidate.bitmap)
                    customAvatarBytes = jpeg
                    customPreviewBitmap = candidate.bitmap
                    errorMessage = null
                }
                .onFailure { errorMessage = it.message }
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = SwiftDarkSurface,
        unfocusedContainerColor = SwiftDarkSurface,
        focusedBorderColor = Color.White,
        unfocusedBorderColor = SwiftDarkBorder,
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .background(SwiftBlack)
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
            .testTag("google_profile_setup_screen")
    ) {
        Spacer(modifier = Modifier.height(24.dp))
        Text("Complete Your Profile", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Signed in with Google ($email). Choose your unique @username and avatar.",
            fontSize = 13.sp,
            color = SwiftTextGrey,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(20.dp))

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(96.dp)
                .clip(CircleShape)
                .background(SwiftDarkSurface)
                .border(2.dp, Color(0xFF38BDF8), CircleShape)
        ) {
            val bmp = customPreviewBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Selected avatar",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                val spec = SwiftProfileCatalog.BUILTIN_AVATARS.firstOrNull { it.id == selectedAvatarId }
                    ?: SwiftProfileCatalog.BUILTIN_AVATARS.first()
                Text(spec.symbol, fontSize = 36.sp, color = Color.White)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedButton(
            onClick = {
                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            border = BorderStroke(1.dp, SwiftDarkBorder),
            shape = RoundedCornerShape(10.dp)
        ) {
            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color(0xFF38BDF8))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Upload from Gallery", color = Color.White, fontSize = 13.sp)
        }

        Spacer(modifier = Modifier.height(14.dp))

        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(SwiftProfileCatalog.BUILTIN_AVATARS) { av ->
                val active = customAvatarBytes == null && selectedAvatarId == av.id
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(SwiftDarkSurface)
                        .border(2.dp, if (active) Color(0xFF38BDF8) else SwiftDarkBorder, CircleShape)
                        .clickable {
                            customAvatarBytes = null
                            customPreviewBitmap = null
                            selectedAvatarId = av.id
                        }
                ) {
                    Text(av.symbol, fontSize = 22.sp, color = Color.White)
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        OutlinedTextField(
            value = username,
            onValueChange = { username = it; errorMessage = null },
            label = { Text("SWIFT Username (Required)", color = SwiftTextGrey) },
            leadingIcon = { Icon(Icons.Default.AlternateEmail, contentDescription = null, tint = SwiftTextGrey) },
            singleLine = true,
            colors = fieldColors,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("google_setup_username_input")
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it },
            label = { Text("Display Name (Optional)", color = SwiftTextGrey) },
            singleLine = true,
            colors = fieldColors,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )

        if (errorMessage != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(errorMessage.orEmpty(), color = Color(0xFFF87171), fontSize = 12.sp)
        }

        Spacer(modifier = Modifier.height(22.dp))

        Button(
            onClick = {
                isSaving = true
                errorMessage = null
                scope.launch {
                    try {
                        val res = viewModel.authManager.completeGoogleProfileSetup(
                            username = username,
                            displayName = displayName,
                            builtinAvatarId = selectedAvatarId,
                            pendingCustomAvatarBytes = customAvatarBytes
                        )
                        when (res) {
                            is AuthFlowOutcome.Error -> errorMessage = res.message
                            else -> viewModel.handleAuthFlowOutcome(res)
                        }
                    } finally {
                        isSaving = false
                    }
                }
            },
            enabled = !isSaving,
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .btnBounce()
                .testTag("google_setup_continue_button")
        ) {
            if (isSaving) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.Black, strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Creating Profile...")
            } else {
                Text("Finish Setup & Enter SWIFT", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun WelcomeSequenceScreen(
    viewModel: SwiftMainViewModel,
    onContinueHome: () -> Unit
) {
    val profile by viewModel.swiftProfile.collectAsState()
    val isNewUser by viewModel.welcomeIsNewUser.collectAsState()
    val reducedMotion by viewModel.motionPrefs.reducedMotion.collectAsState()

    var revealAvatar by remember { mutableStateOf(false) }
    var revealGreeting by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (revealAvatar || reducedMotion) 1f else 0.72f,
        animationSpec = tween(durationMillis = if (reducedMotion) 10 else 520, easing = FastOutSlowInEasing),
        label = "welcomeAvatarScale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (revealGreeting || reducedMotion) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 10 else 420),
        label = "welcomeGreetingAlpha"
    )

    LaunchedEffect(Unit) {
        revealAvatar = true
        if (!reducedMotion) delay(180)
        revealGreeting = true
        delay(if (isNewUser) 1800L else 1000L)
        onContinueHome()
    }

    val username = profile?.username?.ifBlank { profile?.displayName } ?: "Explorer"
    val greeting = if (isNewUser) "Welcome to SWIFT, @$username!" else "Welcome back, @$username"
    val sub = if (isNewUser) "Your profile, voice & cloud workspace are ready." else "Your sessions and memory are synced."

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(SwiftBlack)
            .padding(24.dp)
            .testTag("welcome_sequence_screen")
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            SwiftAvatarBadge(
                profile = profile,
                localAvatarVersion = viewModel.localAvatarVersion.collectAsState().value,
                sizeDp = 112,
                modifier = Modifier.scale(scale)
            )

            Spacer(modifier = Modifier.height(24.dp))

            AnimatedVisibility(
                visible = revealGreeting || reducedMotion,
                enter = fadeIn(tween(if (reducedMotion) 1 else 360)) + scaleIn(tween(if (reducedMotion) 1 else 360))
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.alpha(alpha)) {
                    Text(
                        text = greeting,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = sub,
                        fontSize = 14.sp,
                        color = SwiftTextGrey,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
