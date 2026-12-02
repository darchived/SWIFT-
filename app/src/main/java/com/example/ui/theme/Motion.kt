package com.example.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Reusable Motion & Physics Tokens for SWIFT.
 * Consistent spring parameters, durations, and easing curves.
 */
object SwiftMotionTokens {
    const val DURATION_PRESS = 120
    const val DURATION_FAST = 200
    const val DURATION_STANDARD = 300
    const val DURATION_SLOW = 450
    const val DURATION_STARTUP = 800

    val SpringBouncy = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessLow
    )

    val SpringSnappy = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium
    )

    val SpringSmooth = spring<Float>(
        dampingRatio = Spring.DampingRatioLowBouncy,
        stiffness = Spring.StiffnessLow
    )
}

/**
 * Button Press Spring Compression (100–160ms responsive scale feedback)
 */
fun Modifier.btnBounce(onClick: (() -> Unit)? = null): Modifier = composed {
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "btnBounceScale"
    )

    this
        .scale(scale)
        .pointerInput(Unit) {
            while (true) {
                awaitPointerEventScope {
                    awaitFirstDown(requireUnconsumed = false)
                    isPressed = true
                    val up = waitForUpOrCancellation()
                    isPressed = false
                    if (up != null && onClick != null) {
                        onClick()
                    }
                }
            }
        }
}

/**
 * Card Lifting Feedback (subtle scale & elevation bounce on press/interaction)
 */
fun Modifier.cardLift(onClick: (() -> Unit)? = null): Modifier = composed {
    var isHovered by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isHovered) 1.025f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "cardLiftScale"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .pointerInput(Unit) {
            while (true) {
                awaitPointerEventScope {
                    awaitFirstDown(requireUnconsumed = false)
                    isHovered = true
                    val up = waitForUpOrCancellation()
                    isHovered = false
                    if (up != null && onClick != null) {
                        onClick()
                    }
                }
            }
        }
}

/**
 * animPopIn: Spring entrance scale & opacity reveal
 */
fun Modifier.animPopIn(delayMillis: Int = 0): Modifier = composed {
    val scale = remember { Animatable(0.85f) }
    val alpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        if (delayMillis > 0) delay(delayMillis.toLong())
        scale.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMedium
            )
        )
    }

    LaunchedEffect(Unit) {
        if (delayMillis > 0) delay(delayMillis.toLong())
        alpha.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
        )
    }

    this.graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
        this.alpha = alpha.value
    }
}

/**
 * Slide down from top (used for headers and alert banners)
 */
fun Modifier.animSlideDown(delayMillis: Int = 0): Modifier = composed {
    val translateY = remember { Animatable(-60f) }
    val alpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        if (delayMillis > 0) delay(delayMillis.toLong())
        translateY.animateTo(
            targetValue = 0f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium)
        )
    }
    LaunchedEffect(Unit) {
        if (delayMillis > 0) delay(delayMillis.toLong())
        alpha.animateTo(1f, tween(260))
    }

    this.graphicsLayer {
        this.translationY = translateY.value
        this.alpha = alpha.value
    }
}

/**
 * Staggered entrance animation for lists, dashboard cards, and tools
 */
fun Modifier.staggeredEntry(index: Int): Modifier = composed {
    val slideY = remember { Animatable(40f) }
    val alpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        delay((index * 45L).coerceAtMost(450L))
        slideY.animateTo(
            targetValue = 0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium
            )
        )
    }

    LaunchedEffect(Unit) {
        delay((index * 45L).coerceAtMost(450L))
        alpha.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 240)
        )
    }

    this.graphicsLayer {
        translationY = slideY.value
        this.alpha = alpha.value
    }
}

/**
 * Shimmer / Skeleton Loading modifier for cards and loading states
 */
fun Modifier.shimmerLoading(): Modifier = composed {
    val transition = rememberInfiniteTransition(label = "shimmerTransition")
    val translateAnim by transition.animateFloat(
        initialValue = -300f,
        targetValue = 1200f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1300, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerTranslate"
    )

    val shimmerColors = listOf(
        Color(0xFF1E2430),
        Color(0xFF334155),
        Color(0xFF1E2430)
    )

    val brush = Brush.linearGradient(
        colors = shimmerColors,
        start = Offset(translateAnim, translateAnim),
        end = Offset(translateAnim + 300f, translateAnim + 300f)
    )

    this.background(brush)
}

/**
 * Audio-Reactive Dynamic Waveform for SWIFT AI Assistant.
 * Responds to speech listening and playback state using Canvas bars.
 */
@Composable
fun AssistantVoiceWaveform(
    isListening: Boolean,
    isSpeaking: Boolean,
    modifier: Modifier = Modifier,
    barCount: Int = 18,
    primaryColor: Color = Color(0xFF38BDF8),
    height: Dp = 48.dp
) {
    val infiniteTransition = rememberInfiniteTransition(label = "waveformTransition")

    // Dynamic wave phase
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 2f * Math.PI.toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isSpeaking) 600 else 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val totalWidth = size.width
        val barWidth = (totalWidth / (barCount * 1.8f)).coerceAtLeast(3f)
        val spacing = (totalWidth - (barWidth * barCount)) / (barCount - 1).coerceAtLeast(1)
        val centerY = size.height / 2f
        val maxAmplitude = (size.height * 0.85f) / 2f

        for (i in 0 until barCount) {
            val progress = i.toFloat() / barCount.toFloat()
            val waveHeight = if (isSpeaking) {
                // Energetic speaking frequencies
                val sinVal = Math.sin((phase + (progress * 4f * Math.PI)).toDouble()).toFloat()
                (Math.abs(sinVal) * maxAmplitude * 0.9f) + 6f
            } else if (isListening) {
                // Responsive listening pulse
                val sinVal = Math.sin((phase * 1.5 + (progress * 2.5f * Math.PI)).toDouble()).toFloat()
                (Math.abs(sinVal) * maxAmplitude * 0.65f) + 4f
            } else {
                // Idle breathing wave
                val sinVal = Math.sin((phase * 0.5 + (progress * Math.PI)).toDouble()).toFloat()
                (Math.abs(sinVal) * 8f) + 3f
            }

            val x = i * (barWidth + spacing)
            val top = centerY - waveHeight
            val bottom = centerY + waveHeight

            drawRoundRect(
                color = if (isSpeaking) primaryColor else if (isListening) Color(0xFF22C55E) else Color(0xFF64748B),
                topLeft = Offset(x, top),
                size = Size(barWidth, (bottom - top).coerceAtLeast(4f)),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

/**
 * Living Assistant Avatar with breathing idle, thinking rotation, and speaking ripple
 */
@Composable
fun LivingAssistantAvatar(
    state: String = "IDLE", // IDLE, LISTENING, THINKING, SPEAKING, ERROR, SUCCESS
    size: Dp = 72.dp,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "livingAvatar")

    // Idle breathing scale
    val breatheScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )

    // Pulse ripple for speaking
    val rippleScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ripple"
    )

    // Ripple alpha
    val rippleAlpha by infiniteTransition.animateFloat(
        initialValue = 0.6f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rippleAlpha"
    )

    // Thinking rotation
    val rotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "thinkRotate"
    )

    val currentScale = if (state == "IDLE") breatheScale else 1f

    val accentColor = when (state) {
        "LISTENING" -> Color(0xFF22C55E)
        "SPEAKING" -> Color(0xFF38BDF8)
        "THINKING" -> Color(0xFFA855F7)
        "ERROR" -> Color(0xFFEF4444)
        "SUCCESS" -> Color(0xFF10B981)
        else -> Color(0xFF38BDF8)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size * 1.4f)
    ) {
        // Outer pulsing ripple ring
        if (state == "SPEAKING" || state == "LISTENING") {
            Box(
                modifier = Modifier
                    .size(size * rippleScale)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = rippleAlpha))
            )
        }

        // Main circular avatar core
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size)
                .scale(currentScale)
                .graphicsLayer {
                    if (state == "THINKING") rotationZ = rotation
                }
                .clip(CircleShape)
                .background(Color(0xFF0F1115))
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    color = accentColor,
                    radius = this.size.minDimension / 2f - 4f,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            Text(
                text = "SW",
                color = Color.White,
                fontSize = (size.value * 0.32f).sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
            )
        }
    }
}

/**
 * Animated Checkmark Drawing Canvas (for task completions & permissions)
 */
@Composable
fun AnimatedSuccessCheckmark(
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    color: Color = Color(0xFF22C55E)
) {
    val progress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium)
        )
    }

    Canvas(modifier = modifier.size(size)) {
        val stroke = 4.dp.toPx()
        val w = this.size.width
        val h = this.size.height

        // Background circle
        drawCircle(
            color = color.copy(alpha = 0.15f),
            radius = w / 2f
        )
        drawCircle(
            color = color,
            radius = w / 2f - stroke / 2f,
            style = Stroke(width = stroke)
        )

        // Draw checkmark path based on animated progress
        val p = progress.value
        if (p > 0f) {
            val startX = w * 0.28f
            val startY = h * 0.52f
            val midX = w * 0.45f
            val midY = h * 0.70f
            val endX = w * 0.74f
            val endY = h * 0.34f

            if (p <= 0.45f) {
                val segProgress = p / 0.45f
                drawLine(
                    color = color,
                    start = Offset(startX, startY),
                    end = Offset(
                        startX + (midX - startX) * segProgress,
                        startY + (midY - startY) * segProgress
                    ),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
            } else {
                drawLine(
                    color = color,
                    start = Offset(startX, startY),
                    end = Offset(midX, midY),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
                val segProgress = (p - 0.45f) / 0.55f
                drawLine(
                    color = color,
                    start = Offset(midX, midY),
                    end = Offset(
                        midX + (endX - midX) * segProgress,
                        midY + (endY - midY) * segProgress
                    ),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

/**
 * Subtle sync pulse modifier for floating assistant controls & indicators during active cloud sync.
 */
fun Modifier.syncPulse(isSyncing: Boolean): Modifier = composed {
    if (!isSyncing) return@composed this
    val transition = rememberInfiniteTransition(label = "swiftSyncPulse")
    val pulseScale by transition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "syncPulseScale"
    )
    val pulseAlpha by transition.animateFloat(
        initialValue = 1.0f,
        targetValue = 0.78f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "syncPulseAlpha"
    )
    this.graphicsLayer {
        scaleX = pulseScale
        scaleY = pulseScale
        alpha = pulseAlpha
    }
}

