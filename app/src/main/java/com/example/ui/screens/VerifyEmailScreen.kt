package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.auth.AuthFlowOutcome
import com.example.data.auth.OtpPurpose
import com.example.data.auth.PendingOtpChallenge
import com.example.ui.SwiftMainViewModel
import com.example.ui.theme.SwiftBlack
import com.example.ui.theme.SwiftDarkBorder
import com.example.ui.theme.SwiftDarkSurface
import com.example.ui.theme.SwiftGreen
import com.example.ui.theme.SwiftTextGrey
import com.example.ui.theme.animPopIn
import com.example.ui.theme.btnBounce
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun VerifyEmailScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val challengeState by viewModel.pendingOtpChallenge.collectAsState()
    val challenge = challengeState ?: PendingOtpChallenge(
        email = viewModel.authEmail.value,
        purpose = OtpPurpose.SIGNUP
    )
    val scope = rememberCoroutineScope()

    var inputCode by remember { mutableStateOf("") }
    var isVerifying by remember { mutableStateOf(false) }
    var isResending by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var cooldownSeconds by remember {
        mutableIntStateOf(viewModel.authManager.getRemainingResendCooldownSeconds())
    }

    LaunchedEffect(cooldownSeconds) {
        if (cooldownSeconds > 0) {
            delay(1000)
            cooldownSeconds--
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SwiftBlack)
            .padding(horizontal = 24.dp, vertical = 20.dp)
            .testTag("verify_email_screen")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("verify_back_button")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Text("Verification", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            }

            Spacer(modifier = Modifier.height(20.dp))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(SwiftDarkSurface)
                    .border(BorderStroke(1.dp, SwiftDarkBorder), CircleShape)
                    .animPopIn()
            ) {
                Icon(
                    imageVector = Icons.Default.Email,
                    contentDescription = "Email Verification",
                    tint = Color.White,
                    modifier = Modifier.size(34.dp)
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = challenge.purpose.title,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Enter the 6-digit verification code sent by Supabase to:",
                fontSize = 13.sp,
                color = SwiftTextGrey,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = challenge.email.ifBlank { "No email specified" },
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF38BDF8),
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(18.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SwiftDarkSurface)
                    .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.MarkEmailRead, contentDescription = null, tint = SwiftGreen, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Codes are validated directly against the authentication server. Expired or incorrect codes will be rejected.",
                        fontSize = 12.sp,
                        color = SwiftTextGrey,
                        lineHeight = 17.sp
                    )
                }
            }

            if (errorMessage != null || statusMessage != null) {
                Spacer(modifier = Modifier.height(14.dp))
                val isErr = errorMessage != null
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isErr) Color(0x33EF4444) else Color(0x3322C55E))
                        .border(1.dp, if (isErr) Color(0xFFEF4444) else Color(0xFF22C55E), RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = if (isErr) Color(0xFFF87171) else Color(0xFF4ADE80), modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = errorMessage ?: statusMessage.orEmpty(), color = Color.White, fontSize = 12.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            BasicTextField(
                value = inputCode,
                onValueChange = {
                    if (it.length <= 6 && it.all { ch -> ch.isDigit() }) {
                        inputCode = it
                        errorMessage = null
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                decorationBox = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        for (i in 0 until 6) {
                            val char = inputCode.getOrNull(i)?.toString() ?: ""
                            val isFocused = inputCode.length == i
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(SwiftDarkSurface)
                                    .border(
                                        BorderStroke(1.dp, if (isFocused) Color.White else SwiftDarkBorder),
                                        RoundedCornerShape(10.dp)
                                    )
                            ) {
                                Text(text = char, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("verify_code_input")
            )

            Spacer(modifier = Modifier.height(26.dp))

            Button(
                onClick = {
                    errorMessage = null
                    statusMessage = null
                    isVerifying = true
                    scope.launch {
                        try {
                            when (val res = viewModel.authManager.verifyOtpAndComplete(challenge, inputCode)) {
                                is AuthFlowOutcome.Error -> errorMessage = res.message
                                else -> viewModel.handleAuthFlowOutcome(res)
                            }
                        } finally {
                            isVerifying = false
                        }
                    }
                },
                enabled = !isVerifying && inputCode.length == 6,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .btnBounce()
                    .testTag("verify_submit_button")
            ) {
                if (isVerifying) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.Black, strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Verifying with Supabase...")
                } else {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Verify Code", fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (cooldownSeconds > 0) "Resend available in ${cooldownSeconds}s" else "Didn't get the email?",
                    fontSize = 12.sp,
                    color = SwiftTextGrey
                )
                if (cooldownSeconds == 0) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isResending) "Sending..." else "Resend Code",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF38BDF8),
                        modifier = Modifier
                            .clickable(enabled = !isResending) {
                                isResending = true
                                errorMessage = null
                                scope.launch {
                                    try {
                                        when (val res = viewModel.authManager.resendOtp(challenge)) {
                                            is AuthFlowOutcome.MessageSuccess -> {
                                                statusMessage = res.message
                                                cooldownSeconds = viewModel.authManager.getRemainingResendCooldownSeconds()
                                            }
                                            is AuthFlowOutcome.Error -> {
                                                errorMessage = res.message
                                                cooldownSeconds = viewModel.authManager.getRemainingResendCooldownSeconds()
                                            }
                                            else -> Unit
                                        }
                                    } finally {
                                        isResending = false
                                    }
                                }
                            }
                            .testTag("verify_resend_button")
                    )
                }
            }
        }
    }
}
