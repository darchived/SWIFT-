package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.SwiftAnimCategory
import com.example.ui.theme.SwiftAnimSpec
import com.example.ui.theme.SwiftDarkBorder
import com.example.ui.theme.SwiftDarkSurface
import com.example.ui.theme.SwiftTextGrey
import com.example.ui.theme.btnBounce
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun SwiftAnimationStageBanner(
    selected: SwiftAnimSpec,
    replaySeed: Int,
    onReplay: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF0B0F17))
            .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.5f), RoundedCornerShape(18.dp))
            .clickable { onReplay() }
            .padding(16.dp)
            .testTag("animation_stage_banner")
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "#${selected.id} · ${selected.name}",
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "${selected.category.label} · ${selected.subtitle}",
                        color = SwiftTextGrey,
                        fontSize = 11.sp
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF38BDF8).copy(alpha = 0.18f))
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Replay animation",
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            androidx.compose.runtime.key(selected.id, replaySeed) {
                SwiftAnimPreviewRenderer(
                    spec = selected,
                    isLargeStage = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                )
            }
        }
    }
}

@Composable
fun SwiftAnimationCatalogItemCard(
    spec: SwiftAnimSpec,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderCol by animateColorAsState(
        targetValue = if (isSelected) Color(0xFF38BDF8) else SwiftDarkBorder,
        animationSpec = tween(220),
        label = "animCardBorder"
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SwiftDarkSurface)
            .border(BorderStroke(if (isSelected) 1.5.dp else 1.dp, borderCol), RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(12.dp)
            .btnBounce()
            .testTag("anim_catalog_item_${spec.id}")
    ) {
        Column {
            SwiftAnimPreviewRenderer(
                spec = spec,
                isLargeStage = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(62.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF06090F))
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "#${spec.id} ${spec.name}",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = spec.subtitle,
                color = SwiftTextGrey,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun SwiftAnimPreviewRenderer(
    spec: SwiftAnimSpec,
    isLargeStage: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "anim_${spec.id}")
    val duration = 1200 + (spec.variantIndex % 5) * 280
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = duration, easing = LinearEasing),
            repeatMode = if (spec.variantIndex % 2 == 0) RepeatMode.Restart else RepeatMode.Reverse
        ),
        label = "phase_${spec.id}"
    )

    val wave by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_${spec.id}"
    )

    val primary = when (spec.variantIndex % 5) {
        0 -> Color(0xFF38BDF8)
        1 -> Color(0xFF22C55E)
        2 -> Color(0xFFA855F7)
        3 -> Color(0xFFF59E0B)
        else -> Color(0xFFEC4899)
    }

    Box(contentAlignment = Alignment.Center, modifier = modifier) {
        when (spec.category) {
            SwiftAnimCategory.TEXT -> {
                val sample = "SWIFT"
                when (spec.variantIndex % 6) {
                    0 -> {
                        val visibleCount = ((phase * (sample.length + 1)).toInt()).coerceIn(1, sample.length)
                        Text(
                            text = sample.take(visibleCount) + if (phase < 0.5f) "_" else "",
                            color = primary,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = if (isLargeStage) 28.sp else 16.sp
                        )
                    }
                    1 -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            sample.forEachIndexed { idx, ch ->
                                val dy = sin((wave + idx * 0.8f).toDouble()).toFloat() * (if (isLargeStage) 10f else 5f)
                                Text(
                                    text = ch.toString(),
                                    color = Color.White,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = if (isLargeStage) 26.sp else 15.sp,
                                    modifier = Modifier.offset { IntOffset(0, dy.roundToInt()) }
                                )
                            }
                        }
                    }
                    2 -> {
                        val tracking = (2f + abs(sin(wave.toDouble())).toFloat() * 8f).sp
                        Text(
                            text = sample,
                            color = primary,
                            letterSpacing = tracking,
                            fontWeight = FontWeight.Black,
                            fontSize = if (isLargeStage) 24.sp else 14.sp
                        )
                    }
                    3 -> {
                        val jitter = if ((phase * 10).toInt() % 4 == 0) 4f else 0f
                        Box {
                            Text(
                                text = sample,
                                color = Color(0xFFEC4899).copy(alpha = 0.7f),
                                fontWeight = FontWeight.Black,
                                fontSize = if (isLargeStage) 26.sp else 15.sp,
                                modifier = Modifier.offset(x = (-jitter).dp)
                            )
                            Text(
                                text = sample,
                                color = primary,
                                fontWeight = FontWeight.Black,
                                fontSize = if (isLargeStage) 26.sp else 15.sp,
                                modifier = Modifier.offset(x = jitter.dp)
                            )
                        }
                    }
                    4 -> {
                        val s = 0.85f + 0.28f * abs(sin(wave.toDouble())).toFloat()
                        Text(
                            text = spec.name.split(" ").first().uppercase(),
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = if (isLargeStage) 24.sp else 13.sp,
                            modifier = Modifier
                                .scale(s)
                                .alpha(0.5f + 0.5f * abs(cos(wave.toDouble())).toFloat())
                        )
                    }
                    else -> {
                        val tilt = sin(wave.toDouble()).toFloat() * 18f
                        Text(
                            text = "SW·AI",
                            color = primary,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = if (isLargeStage) 26.sp else 15.sp,
                            modifier = Modifier.graphicsLayer {
                                rotationY = tilt * 2f
                                rotationZ = tilt * 0.4f
                            }
                        )
                    }
                }
            }

            SwiftAnimCategory.LOADING, SwiftAnimCategory.ALL -> {
                Canvas(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val minR = size.minDimension * 0.36f
                    when (spec.variantIndex % 5) {
                        0 -> {
                            rotate(phase * 360f, pivot = Offset(cx, cy)) {
                                drawArc(
                                    color = primary,
                                    startAngle = 0f,
                                    sweepAngle = 240f,
                                    useCenter = false,
                                    topLeft = Offset(cx - minR, cy - minR),
                                    size = Size(minR * 2, minR * 2),
                                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                                )
                            }
                            rotate(-phase * 540f, pivot = Offset(cx, cy)) {
                                val r2 = minR * 0.6f
                                drawArc(
                                    color = Color.White,
                                    startAngle = 40f,
                                    sweepAngle = 150f,
                                    useCenter = false,
                                    topLeft = Offset(cx - r2, cy - r2),
                                    size = Size(r2 * 2, r2 * 2),
                                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
                                )
                            }
                        }
                        1 -> {
                            val dots = 5
                            val spacing = size.width * 0.14f
                            val startX = cx - (dots - 1) * spacing / 2f
                            for (i in 0 until dots) {
                                val dy = sin((wave + i * 0.7f).toDouble()).toFloat() * (size.height * 0.22f)
                                drawCircle(primary, radius = (if (isLargeStage) 7 else 4).dp.toPx(), center = Offset(startX + i * spacing, cy + dy))
                            }
                        }
                        2 -> {
                            val barW = size.width * 0.72f
                            val barH = (if (isLargeStage) 10 else 6).dp.toPx()
                            val left = cx - barW / 2f
                            drawRoundRect(
                                color = Color(0xFF1E293B),
                                topLeft = Offset(left, cy - barH / 2f),
                                size = Size(barW, barH),
                                cornerRadius = CornerRadius(barH / 2f)
                            )
                            val segW = barW * 0.38f
                            val travel = (barW - segW) * ((sin(wave.toDouble()) + 1.0) / 2.0).toFloat()
                            drawRoundRect(
                                color = primary,
                                topLeft = Offset(left + travel, cy - barH / 2f),
                                size = Size(segW, barH),
                                cornerRadius = CornerRadius(barH / 2f)
                            )
                        }
                        3 -> {
                            for (ring in 0..2) {
                                val p = (phase + ring * 0.33f) % 1f
                                drawCircle(
                                    color = primary.copy(alpha = (1f - p).coerceIn(0f, 1f)),
                                    radius = minR * 1.2f * p,
                                    center = Offset(cx, cy),
                                    style = Stroke(width = 2.dp.toPx())
                                )
                            }
                        }
                        else -> {
                            val p = Path()
                            val steps = 28
                            val w = size.width * 0.76f
                            val startX = cx - w / 2f
                            for (i in 0..steps) {
                                val t = i.toFloat() / steps
                                val px = startX + t * w
                                val py = cy + sin((wave * 1.5f + t * 8f).toDouble()).toFloat() * (size.height * 0.25f)
                                if (i == 0) p.moveTo(px, py) else p.lineTo(px, py)
                            }
                            drawPath(p, color = primary, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
                        }
                    }
                }
            }

            SwiftAnimCategory.VOICE_ORB -> {
                Canvas(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val r = size.minDimension * 0.28f
                    if (spec.variantIndex % 2 == 0) {
                        val pulse = 1f + 0.35f * sin(wave.toDouble()).toFloat()
                        drawCircle(primary.copy(alpha = 0.22f), radius = r * pulse * 1.4f, center = Offset(cx, cy))
                        drawCircle(primary, radius = r, center = Offset(cx, cy), style = Stroke(width = 3.dp.toPx()))
                    } else {
                        val bars = 11
                        val bw = size.width / (bars * 2.2f)
                        val gap = bw * 0.9f
                        val startX = cx - (bars * (bw + gap)) / 2f
                        for (i in 0 until bars) {
                            val amp = abs(sin((wave + i * 0.55f).toDouble())).toFloat()
                            val bh = (size.height * 0.65f * amp).coerceAtLeast(4f)
                            drawRoundRect(
                                color = primary,
                                topLeft = Offset(startX + i * (bw + gap), cy - bh / 2f),
                                size = Size(bw, bh),
                                cornerRadius = CornerRadius(bw / 2f)
                            )
                        }
                    }
                }
            }

            SwiftAnimCategory.BUTTON_CARD -> {
                val lift = if (spec.variantIndex % 2 == 0) {
                    0.90f + 0.14f * abs(sin(wave.toDouble())).toFloat()
                } else {
                    1.0f + 0.06f * sin(wave.toDouble()).toFloat()
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(width = if (isLargeStage) 150.dp else 88.dp, height = if (isLargeStage) 52.dp else 32.dp)
                        .scale(lift)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Brush.horizontalGradient(listOf(primary, primary.copy(alpha = 0.65f))))
                ) {
                    Text(
                        text = if (isLargeStage) "Interactive Touch" else "Tap FX",
                        color = Color.Black,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = if (isLargeStage) 13.sp else 10.sp
                    )
                }
            }

            SwiftAnimCategory.GEOMETRIC -> {
                Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val radius = size.minDimension * 0.38f
                    val count = 6 + (spec.variantIndex % 5)
                    for (i in 0 until count) {
                        val a = wave + (i * (2f * PI.toFloat() / count))
                        val dist = radius * (0.4f + 0.5f * abs(cos((wave * 0.7f + i).toDouble())).toFloat())
                        val px = cx + cos(a.toDouble()).toFloat() * dist
                        val py = cy + sin(a.toDouble()).toFloat() * dist
                        drawCircle(primary, radius = (if (isLargeStage) 5 else 3).dp.toPx(), center = Offset(px, py))
                        drawLine(primary.copy(alpha = 0.35f), Offset(cx, cy), Offset(px, py), strokeWidth = 1.5.dp.toPx())
                    }
                }
            }

            SwiftAnimCategory.ENTRANCE -> {
                val progress = ((sin(wave.toDouble()) + 1.0) / 2.0).toFloat().coerceIn(0.15f, 1f)
                val tx = when (spec.variantIndex % 3) {
                    0 -> 0f
                    1 -> (1f - progress) * 28f
                    else -> -(1f - progress) * 28f
                }
                val ty = if (spec.variantIndex % 3 == 0) (1f - progress) * 22f else 0f
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(width = if (isLargeStage) 140.dp else 80.dp, height = if (isLargeStage) 50.dp else 30.dp)
                        .graphicsLayer {
                            scaleX = 0.7f + 0.3f * progress
                            scaleY = 0.7f + 0.3f * progress
                            translationX = tx
                            translationY = ty
                            alpha = progress
                        }
                        .clip(RoundedCornerShape(10.dp))
                        .background(primary.copy(alpha = 0.25f))
                        .border(1.5.dp, primary, RoundedCornerShape(10.dp))
                ) {
                    Text(
                        text = if (isLargeStage) "Reveal Motion" else "Enter",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = if (isLargeStage) 12.sp else 10.sp
                    )
                }
            }
        }
    }
}
