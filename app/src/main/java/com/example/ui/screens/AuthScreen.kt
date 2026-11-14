package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.auth.AuthFlowOutcome
import com.example.data.supabase.SupabaseConfigProvider
import com.example.data.supabase.SwiftSecureStore
import com.example.ui.SwiftMainViewModel
import com.example.ui.components.GoogleSignInButton
import com.example.ui.theme.SwiftBlack
import com.example.ui.theme.SwiftDarkBorder
import com.example.ui.theme.SwiftDarkSurface
import com.example.ui.theme.SwiftTextGrey
import com.example.ui.theme.animPopIn
import com.example.ui.theme.btnBounce
import kotlinx.coroutines.launch

private enum class AuthScreenStep {
    LANDING,
    EMAIL_SIGNUP,
    LOGIN
}

@Composable
fun AuthScreen(
    viewModel: SwiftMainViewModel
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(AuthScreenStep.LANDING) }
    var isSubmitting by remember { mutableStateOf(false) }

    var username by remember { mutableStateOf("") }
    var emailOrIdentifier by remember { mutableStateOf(viewModel.authEmail.value) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var confirmPasswordVisible by remember { mutableStateOf(false) }

    var errorMessage by remember { mutableStateOf<String?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }

    // Forgot password dialog state
    var showForgotDialog by remember { mutableStateOf(false) }
    var recoveryStepCodeSent by remember { mutableStateOf(false) }
    var recoveryEmail by remember { mutableStateOf("") }
    var recoveryCode by remember { mutableStateOf("") }
    var recoveryNewPassword by remember { mutableStateOf("") }
    var recoveryConfirmPassword by remember { mutableStateOf("") }
    var recoveryFeedback by remember { mutableStateOf<String?>(null) }
    var isRecoveryBusy by remember { mutableStateOf(false) }

    // Optional Supabase Config override dialog for unconfigured local builds
    var showSupabaseConfigDialog by remember { mutableStateOf(false) }
    var sbUrlInput by remember { mutableStateOf(SupabaseConfigProvider.load(context).url) }
    var sbAnonInput by remember { mutableStateOf(SupabaseConfigProvider.load(context).anonKey) }
    val isConfigured = remember(showSupabaseConfigDialog) { viewModel.authManager.isBackendConfigured() }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = SwiftDarkSurface,
        unfocusedContainerColor = SwiftDarkSurface,
        focusedBorderColor = Color.White,
        unfocusedBorderColor = SwiftDarkBorder,
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SwiftBlack)
            .padding(horizontal = 24.dp)
            .testTag("auth_screen")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 36.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (step != AuthScreenStep.LANDING) {
                    IconButton(
                        onClick = {
                            step = AuthScreenStep.LANDING
                            errorMessage = null
                            infoMessage = null
                        },
                        modifier = Modifier.testTag("auth_back_to_landing")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                } else {
                    Spacer(modifier = Modifier.width(48.dp))
                }
                IconButton(
                    onClick = { showSupabaseConfigDialog = true },
                    modifier = Modifier.testTag("supabase_config_button")
                ) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = "Backend Setup",
                        tint = if (isConfigured) SwiftTextGrey else Color(0xFFF59E0B)
                    )
                }
            }

            Image(
                painter = painterResource(id = R.drawable.swift_logo),
                contentDescription = "SWIFT Logo",
                modifier = Modifier
                    .size(84.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .animPopIn()
            )

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = when (step) {
                    AuthScreenStep.LANDING -> "Welcome to SWIFT"
                    AuthScreenStep.EMAIL_SIGNUP -> "Create SWIFT Account"
                    AuthScreenStep.LOGIN -> "Sign in to SWIFT"
                },
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = when (step) {
                    AuthScreenStep.LANDING -> "Choose a secure sign-in method to sync your assistant."
                    AuthScreenStep.EMAIL_SIGNUP -> "Verified accounts unlock cross-device cloud backup & memory."
                    AuthScreenStep.LOGIN -> "Sign in with your username or verified email address."
                },
                fontSize = 13.sp,
                color = SwiftTextGrey,
                textAlign = TextAlign.Center
            )

            if (!isConfigured) {
                Spacer(modifier = Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x33F59E0B))
                        .border(1.dp, Color(0xFFF59E0B), RoundedCornerShape(12.dp))
                        .clickable { showSupabaseConfigDialog = true }
                        .padding(12.dp)
                ) {
                    Text(
                        text = "Supabase project URL & Anon Key are not set yet. Tap the gear icon above to enter them or configure .env secrets.",
                        color = Color(0xFFFDE68A),
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            AnimatedVisibility(visible = errorMessage != null || infoMessage != null) {
                val isErr = errorMessage != null
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isErr) Color(0x33EF4444) else Color(0x3322C55E))
                        .border(
                            BorderStroke(1.dp, if (isErr) Color(0xFFEF4444) else Color(0xFF22C55E)),
                            RoundedCornerShape(12.dp)
                        )
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = if (isErr) Color(0xFFF87171) else Color(0xFF4ADE80),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = errorMessage ?: infoMessage ?: "",
                            color = Color.White,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            when (step) {
                AuthScreenStep.LANDING -> {
                    GoogleSignInButton(
                        authManager = viewModel.authManager,
                        onFlowOutcome = { outcome ->
                            when (outcome) {
                                is AuthFlowOutcome.Error -> errorMessage = outcome.message
                                else -> viewModel.handleAuthFlowOutcome(outcome)
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Button(
                        onClick = {
                            errorMessage = null
                            step = AuthScreenStep.EMAIL_SIGNUP
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SwiftDarkSurface,
                            contentColor = Color.White
                        ),
                        border = BorderStroke(1.dp, SwiftDarkBorder),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .btnBounce()
                            .testTag("auth_continue_email_button")
                    ) {
                        Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Continue with Email", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    OutlinedButton(
                        onClick = {
                            errorMessage = null
                            step = AuthScreenStep.LOGIN
                        },
                        border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF38BDF8)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .btnBounce()
                            .testTag("auth_existing_login_button")
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Login to an existing account", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                AuthScreenStep.EMAIL_SIGNUP -> {
                    OutlinedTextField(
                        value = username,
                        onValueChange = {
                            username = it
                            errorMessage = null
                        },
                        label = { Text("SWIFT Username", color = SwiftTextGrey) },
                        placeholder = { Text("e.g. alex_swift", color = SwiftTextGrey) },
                        leadingIcon = { Icon(Icons.Default.AlternateEmail, contentDescription = null, tint = SwiftTextGrey) },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_username_input")
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = emailOrIdentifier,
                        onValueChange = {
                            emailOrIdentifier = it
                            errorMessage = null
                        },
                        label = { Text("Email Address", color = SwiftTextGrey) },
                        placeholder = { Text("you@example.com", color = SwiftTextGrey) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_email_input")
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = password,
                        onValueChange = {
                            password = it
                            errorMessage = null
                        },
                        label = { Text("Password (min 8 chars, letters + numbers)", color = SwiftTextGrey) },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = "Toggle password",
                                    tint = SwiftTextGrey
                                )
                            }
                        },
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_password_input")
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = {
                            confirmPassword = it
                            errorMessage = null
                        },
                        label = { Text("Confirm Password", color = SwiftTextGrey) },
                        singleLine = true,
                        visualTransformation = if (confirmPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { confirmPasswordVisible = !confirmPasswordVisible }) {
                                Icon(
                                    imageVector = if (confirmPasswordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = "Toggle confirm password",
                                    tint = SwiftTextGrey
                                )
                            }
                        },
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_confirm_password_input")
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    Button(
                        onClick = {
                            errorMessage = null
                            isSubmitting = true
                            scope.launch {
                                try {
                                    val res = viewModel.authManager.startEmailSignup(
                                        username = username,
                                        email = emailOrIdentifier,
                                        password = password,
                                        confirmPassword = confirmPassword
                                    )
                                    when (res) {
                                        is AuthFlowOutcome.Error -> errorMessage = res.message
                                        else -> viewModel.handleAuthFlowOutcome(res)
                                    }
                                } finally {
                                    isSubmitting = false
                                }
                            }
                        },
                        enabled = !isSubmitting,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .btnBounce()
                            .testTag("auth_submit_button")
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.Black, strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Sending verification email...", fontWeight = FontWeight.SemiBold)
                        } else {
                            Text("Sign Up & Send Verification Code", fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    TextButton(onClick = { step = AuthScreenStep.LOGIN; errorMessage = null }) {
                        Text("Already have an account? Log in", color = Color(0xFF38BDF8), fontSize = 13.sp)
                    }
                }

                AuthScreenStep.LOGIN -> {
                    OutlinedTextField(
                        value = emailOrIdentifier,
                        onValueChange = {
                            emailOrIdentifier = it
                            errorMessage = null
                        },
                        label = { Text("Username or Email Address", color = SwiftTextGrey) },
                        placeholder = { Text("@username or you@example.com", color = SwiftTextGrey) },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_email_input")
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = password,
                        onValueChange = {
                            password = it
                            errorMessage = null
                        },
                        label = { Text("Password", color = SwiftTextGrey) },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = "Toggle password",
                                    tint = SwiftTextGrey
                                )
                            }
                        },
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_password_input")
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Text(
                            text = "Forgot password?",
                            color = Color(0xFF38BDF8),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clickable {
                                    recoveryEmail = if (emailOrIdentifier.contains("@")) emailOrIdentifier else ""
                                    recoveryStepCodeSent = false
                                    recoveryCode = ""
                                    recoveryNewPassword = ""
                                    recoveryConfirmPassword = ""
                                    recoveryFeedback = null
                                    showForgotDialog = true
                                }
                                .padding(vertical = 4.dp)
                                .testTag("forgot_password_link")
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Button(
                        onClick = {
                            errorMessage = null
                            isSubmitting = true
                            scope.launch {
                                try {
                                    val res = viewModel.authManager.startEmailOrUsernameLogin(
                                        identifier = emailOrIdentifier,
                                        password = password
                                    )
                                    when (res) {
                                        is AuthFlowOutcome.Error -> errorMessage = res.message
                                        else -> viewModel.handleAuthFlowOutcome(res)
                                    }
                                } finally {
                                    isSubmitting = false
                                }
                            }
                        },
                        enabled = !isSubmitting,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .btnBounce()
                            .testTag("auth_submit_button")
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.Black, strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Verifying credentials...", fontWeight = FontWeight.SemiBold)
                        } else {
                            Text("Continue & Send Login Code", fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    TextButton(onClick = { step = AuthScreenStep.EMAIL_SIGNUP; errorMessage = null }) {
                        Text("New to SWIFT? Create an account", color = Color(0xFF38BDF8), fontSize = 13.sp)
                    }
                }
            }
        }
    }

    if (showForgotDialog) {
        AlertDialog(
            onDismissRequest = { showForgotDialog = false },
            containerColor = Color(0xFF151821),
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = { Text("Reset Password", fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Enter your account email to receive a real password-recovery verification code from Supabase.",
                        fontSize = 12.sp,
                        color = SwiftTextGrey
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = recoveryEmail,
                        onValueChange = { recoveryEmail = it },
                        label = { Text("Account Email") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                isRecoveryBusy = true
                                val res = viewModel.authManager.sendPasswordReset(recoveryEmail)
                                isRecoveryBusy = false
                                when (res) {
                                    is AuthFlowOutcome.NeedsOtpVerification -> {
                                        recoveryStepCodeSent = true
                                        recoveryFeedback = res.message
                                    }
                                    is AuthFlowOutcome.Error -> recoveryFeedback = res.message
                                    else -> Unit
                                }
                            }
                        },
                        enabled = !isRecoveryBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isRecoveryBusy) "Sending..." else "Send Recovery Code")
                    }
                    if (recoveryFeedback != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = recoveryFeedback.orEmpty(),
                            fontSize = 12.sp,
                            color = if (recoveryStepCodeSent) Color(0xFF4ADE80) else Color(0xFFF87171)
                        )
                    }
                    if (recoveryStepCodeSent) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = recoveryCode,
                            onValueChange = { if (it.length <= 6) recoveryCode = it },
                            label = { Text("6-Digit Recovery Code") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = recoveryNewPassword,
                            onValueChange = { recoveryNewPassword = it },
                            label = { Text("New Password") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = recoveryConfirmPassword,
                            onValueChange = { recoveryConfirmPassword = it },
                            label = { Text("Confirm New Password") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = {
                                scope.launch {
                                    isRecoveryBusy = true
                                    val res = viewModel.authManager.verifyRecoveryAndSetPassword(
                                        recoveryEmail,
                                        recoveryCode,
                                        recoveryNewPassword,
                                        recoveryConfirmPassword
                                    )
                                    isRecoveryBusy = false
                                    when (res) {
                                        is AuthFlowOutcome.MessageSuccess -> {
                                            infoMessage = res.message
                                            showForgotDialog = false
                                        }
                                        is AuthFlowOutcome.Error -> recoveryFeedback = res.message
                                        else -> Unit
                                    }
                                }
                            },
                            enabled = !isRecoveryBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Verify Code & Update Password")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showForgotDialog = false }) {
                    Text("Close", color = Color.White)
                }
            }
        )
    }

    if (showSupabaseConfigDialog) {
        AlertDialog(
            onDismissRequest = { showSupabaseConfigDialog = false },
            containerColor = Color(0xFF151821),
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = { Text("Supabase Project Configuration", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        "Enter your Supabase Project URL and public Anon Key (encrypted locally). Service role keys must never be placed here.",
                        fontSize = 12.sp,
                        color = SwiftTextGrey
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = sbUrlInput,
                        onValueChange = { sbUrlInput = it },
                        label = { Text("SUPABASE_URL (https://xxx.supabase.co)") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = sbAnonInput,
                        onValueChange = { sbAnonInput = it },
                        label = { Text("SUPABASE_ANON_KEY") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        SupabaseConfigProvider.saveRuntimeOverride(
                            SwiftSecureStore(context),
                            sbUrlInput,
                            sbAnonInput
                        )
                        showSupabaseConfigDialog = false
                        viewModel.showNotification("Supabase configuration saved.")
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showSupabaseConfigDialog = false }) {
                    Text("Cancel", color = Color.White)
                }
            }
        )
    }
}
