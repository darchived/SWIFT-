package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.testTag
import com.example.ui.components.SwiftAnimationCatalogItemCard
import com.example.ui.components.SwiftAnimationStageBanner
import com.example.ui.theme.SwiftAnimCategory
import com.example.ui.theme.SwiftAnimationCatalog
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.SwiftMainViewModel
import com.example.ui.theme.AnimatedSuccessCheckmark
import com.example.ui.theme.AnimationIntensity
import com.example.ui.theme.AnimationSpeed
import com.example.ui.theme.AssistantVoiceWaveform
import com.example.ui.theme.LivingAssistantAvatar
import com.example.ui.theme.SwiftBlack
import com.example.ui.theme.SwiftDarkBorder
import com.example.ui.theme.SwiftDarkSurface
import com.example.ui.theme.SwiftMotionPreferences
import com.example.ui.theme.SwiftTextGrey
import com.example.ui.theme.btnBounce
import com.example.ui.theme.cardLift
import com.example.ui.theme.shimmerLoading
import com.example.ui.theme.staggeredEntry
import kotlinx.coroutines.launch

/**
 * SWIFT ANIMATION LAB & INTERACTIVE PREVIEW GALLERY
 * Dedicated laboratory for configuring and previewing application-wide animations,
 * spring dynamics, living assistant states, reactive waveforms, and reduced-motion controls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnimationLabScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val motionPrefs = remember { SwiftMotionPreferences(context) }

    val intensity by motionPrefs.intensity.collectAsState()
    val speed by motionPrefs.speed.collectAsState()
    val reducedMotion by motionPrefs.reducedMotion.collectAsState()
    val pageTransitions by motionPrefs.pageTransitions.collectAsState()
    val buttonAnims by motionPrefs.buttonAnims.collectAsState()
    val assistantAnims by motionPrefs.assistantAnims.collectAsState()
    val waveformAnims by motionPrefs.waveformAnims.collectAsState()
    val cardAnims by motionPrefs.cardAnims.collectAsState()
    val loadingAnims by motionPrefs.loadingAnims.collectAsState()
    val haptics by motionPrefs.haptics.collectAsState()

    // Interactive Preview States
    var previewAssistantState by remember { mutableStateOf("IDLE") } // IDLE, LISTENING, THINKING, SPEAKING, ERROR, SUCCESS
    var previewWaveformListening by remember { mutableStateOf(false) }
    var previewWaveformSpeaking by remember { mutableStateOf(false) }
    var previewCardExpanded by remember { mutableStateOf(false) }
    var previewSuccessTrigger by remember { mutableStateOf(0) }
    var showBottomSheetPreview by remember { mutableStateOf(false) }
    var testButtonLoading by remember { mutableStateOf(false) }

    // 108-Animation Catalog Browser State
    var catalogSearch by remember { mutableStateOf("") }
    var selectedAnimCategory by remember { mutableStateOf(SwiftAnimCategory.ALL) }
    var selectedAnimSpec by remember { mutableStateOf(SwiftAnimationCatalog.ALL.first()) }
    var stageReplaySeed by remember { mutableIntStateOf(0) }

    val filteredCatalogSpecs = remember(catalogSearch, selectedAnimCategory) {
        SwiftAnimationCatalog.ALL.filter { spec ->
            val catMatch = selectedAnimCategory == SwiftAnimCategory.ALL || spec.category == selectedAnimCategory
            val q = catalogSearch.trim()
            val queryMatch = q.isEmpty() ||
                spec.name.contains(q, ignoreCase = true) ||
                spec.subtitle.contains(q, ignoreCase = true) ||
                spec.category.label.contains(q, ignoreCase = true)
            catMatch && queryMatch
        }
    }

    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Animation, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("SWIFT Animation Lab", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 18.sp)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                actions = {
                    IconButton(onClick = {
                        motionPrefs.resetDefaults()
                        viewModel.showNotification("Animation settings restored to defaults")
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reset Defaults", tint = SwiftTextGrey)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SwiftBlack)
            )
        },
        containerColor = SwiftBlack
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(scrollState)
                .padding(16.dp)
        ) {
            // Lab Intro Banner
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(SwiftDarkSurface)
                    .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(16.dp))
                    .padding(16.dp)
                    .staggeredEntry(0)
            ) {
                Column {
                    Text("Motion & Physics Engine", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Customize the application-wide spring physics, animation intensity, reactive waveforms, and accessibility motion overrides. Changes apply instantly across all SWIFT screens.",
                        color = SwiftTextGrey,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // SECTION 1: ANIMATION INTENSITY
            Text("ANIMATION INTENSITY", color = SwiftTextGrey, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().staggeredEntry(1)
            ) {
                AnimationIntensity.values().forEach { mode ->
                    val isSelected = intensity == mode
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) Color.White else SwiftDarkSurface)
                            .border(BorderStroke(1.dp, if (isSelected) Color.White else SwiftDarkBorder), RoundedCornerShape(12.dp))
                            .clickable { motionPrefs.setIntensity(mode) }
                    ) {
                        Text(
                            text = mode.name.lowercase().replaceFirstChar { it.uppercase() },
                            color = if (isSelected) Color.Black else Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // SECTION 2: ANIMATION SPEED
            Text("ANIMATION SPEED", color = SwiftTextGrey, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().staggeredEntry(2)
            ) {
                AnimationSpeed.values().forEach { spd ->
                    val isSelected = speed == spd
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) Color.White else SwiftDarkSurface)
                            .border(BorderStroke(1.dp, if (isSelected) Color.White else SwiftDarkBorder), RoundedCornerShape(12.dp))
                            .clickable { motionPrefs.setSpeed(spd) }
                    ) {
                        Text(
                            text = spd.name.lowercase().replaceFirstChar { it.uppercase() },
                            color = if (isSelected) Color.Black else Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // SECTION 3: ACCESSIBILITY & REDUCED MOTION
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF1E2430))
                    .border(BorderStroke(1.dp, Color(0xFF334155)), RoundedCornerShape(14.dp))
                    .padding(16.dp)
                    .staggeredEntry(3)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Reduce Motion (Accessibility)", fontWeight = FontWeight.SemiBold, color = Color.White, fontSize = 14.sp)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text("Replaces spring transforms with simple fades to respect system accessibility preferences.", color = SwiftTextGrey, fontSize = 12.sp)
                    }
                    Switch(
                        checked = reducedMotion,
                        onCheckedChange = { motionPrefs.setReducedMotion(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = Color(0xFF38BDF8)
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // SECTION 4: INDIVIDUAL ANIMATION TOGGLES
            Text("INDIVIDUAL ANIMATION MODULES", color = SwiftTextGrey, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(modifier = Modifier.height(8.dp))

            val toggles = listOf(
                Triple("Page Transitions", "Smooth horizontal crossfades and back navigation", pageTransitions to "pageTransitions"),
                Triple("Button Spring Feedback", "Tactile 0.94x scale compression on click", buttonAnims to "buttonAnims"),
                Triple("Living Assistant Animations", "Breathing idle, thinking rotation & ripples", assistantAnims to "assistantAnims"),
                Triple("Reactive Audio Waveform", "Canvas frequency visualizer for voice", waveformAnims to "waveformAnims"),
                Triple("Card Lifting & Hover", "Subtle 1.025x elevation lift on interaction", cardAnims to "cardAnims"),
                Triple("Shimmer Loading States", "Animated skeleton gradients for async operations", loadingAnims to "loadingAnims"),
                Triple("Haptic Feedback Pulses", "Vibrator manager haptic ticks on interactions", haptics to "haptics")
            )

            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                toggles.forEachIndexed { idx, (title, desc, pair) ->
                    val (state, key) = pair
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SwiftDarkSurface)
                            .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(12.dp))
                            .padding(14.dp)
                            .staggeredEntry(idx + 4)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(title, fontWeight = FontWeight.Medium, color = Color.White, fontSize = 13.sp)
                                Text(desc, color = SwiftTextGrey, fontSize = 11.sp)
                            }
                            Switch(
                                checked = state,
                                onCheckedChange = { motionPrefs.setToggle(key, it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF22C55E))
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            // SECTION 5: LIVE INTERACTIVE ANIMATION PREVIEW GALLERY
            Text("ANIMATION PREVIEW GALLERY", color = Color(0xFF38BDF8), fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(modifier = Modifier.height(10.dp))

            // 1. Assistant Identity Visualizer
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(SwiftDarkSurface)
                    .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text("Living Assistant Avatar Preview", fontWeight = FontWeight.SemiBold, color = Color.White, fontSize = 14.sp)
                    Text("Current state: $previewAssistantState", color = SwiftTextGrey, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(16.dp))

                    LivingAssistantAvatar(state = previewAssistantState, size = 80.dp)

                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf("IDLE", "LISTENING", "THINKING", "SPEAKING", "SUCCESS").forEach { st ->
                            val isSel = previewAssistantState == st
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSel) Color(0xFF38BDF8) else Color(0xFF1E2430))
                                    .clickable { previewAssistantState = st }
                            ) {
                                Text(st.take(4), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (isSel) Color.Black else Color.White)
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 2. Reactive Voice Waveform Preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(SwiftDarkSurface)
                    .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Column {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Reactive Canvas Waveform", fontWeight = FontWeight.SemiBold, color = Color.White, fontSize = 14.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { previewWaveformListening = !previewWaveformListening },
                                colors = ButtonDefaults.buttonColors(containerColor = if (previewWaveformListening) Color(0xFF22C55E) else Color(0xFF1E2430)),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text("Listen", fontSize = 11.sp, color = if (previewWaveformListening) Color.Black else Color.White)
                            }
                            Button(
                                onClick = { previewWaveformSpeaking = !previewWaveformSpeaking },
                                colors = ButtonDefaults.buttonColors(containerColor = if (previewWaveformSpeaking) Color(0xFF38BDF8) else Color(0xFF1E2430)),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text("Speak", fontSize = 11.sp, color = if (previewWaveformSpeaking) Color.Black else Color.White)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    AssistantVoiceWaveform(
                        isListening = previewWaveformListening,
                        isSpeaking = previewWaveformSpeaking,
                        height = 54.dp
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 3. Button Spring & Card Lift Gallery
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                // Interactive Spring Button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(100.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(SwiftDarkSurface)
                        .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(14.dp))
                        .btnBounce {
                            viewModel.showNotification("Spring compression 0.94x executed!")
                        }
                        .padding(12.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Spring Button", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("Tap to feel bounce", color = SwiftTextGrey, fontSize = 11.sp)
                    }
                }

                // Card Lift on Touch
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(100.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(SwiftDarkSurface)
                        .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(14.dp))
                        .cardLift {
                            viewModel.showNotification("Card Lift 1.025x triggered!")
                        }
                        .padding(12.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Card Lift", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("Press to elevate", color = SwiftTextGrey, fontSize = 11.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 4. Expandable Animated Card Preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SwiftDarkSurface)
                    .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(14.dp))
                    .clickable { previewCardExpanded = !previewCardExpanded }
                    .animateContentSize(animationSpec = spring())
                    .padding(16.dp)
            ) {
                Column {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Expandable Motion Card", fontWeight = FontWeight.SemiBold, color = Color.White, fontSize = 14.sp)
                        Icon(
                            imageVector = Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (previewCardExpanded) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            "This card smoothly expands and contracts using Compose's animateContentSize() with spring damping physics. Perfect for reading log details, memory records, and diagnostic reports.",
                            color = SwiftTextGrey,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 5. Skeleton Shimmer Loading Preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SwiftDarkSurface)
                    .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(14.dp))
                    .padding(16.dp)
            ) {
                Column {
                    Text("Shimmer / Skeleton Loading", fontWeight = FontWeight.SemiBold, color = Color.White, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(12.dp))
                    Box(modifier = Modifier.fillMaxWidth(0.7f).height(14.dp).clip(RoundedCornerShape(4.dp)).shimmerLoading())
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(modifier = Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(4.dp)).shimmerLoading())
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(modifier = Modifier.fillMaxWidth(0.4f).height(14.dp).clip(RoundedCornerShape(4.dp)).shimmerLoading())
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 6. Success Checkmark Drawing & Modal Preview
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                // Success Checkmark trigger
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(110.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(SwiftDarkSurface)
                        .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(14.dp))
                        .clickable { previewSuccessTrigger++ }
                        .padding(12.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        AnimatedSuccessCheckmark(
                            key = previewSuccessTrigger,
                            size = 46.dp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text("Tap to redraw check", color = SwiftTextGrey, fontSize = 11.sp)
                    }
                }

                // Modal Bottom Sheet Preview
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(110.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(SwiftDarkSurface)
                        .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(14.dp))
                        .clickable { showBottomSheetPreview = true }
                        .padding(12.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(28.dp))
                        Spacer(modifier = Modifier.height(6.dp))
                        Text("Spring Bottom Sheet", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 12.sp)
                        Text("Tap to slide up", color = SwiftTextGrey, fontSize = 10.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            // SECTION 6: 108+ SWIFT ANIMATION CATALOG (TEXT, LOADING, ORBS, BUTTONS, CANVAS FX, ENTRANCES)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "108+ SWIFT ANIMATION CATALOG",
                        color = Color(0xFF38BDF8),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Text(
                        "Text effects, loaders, voice orbs, buttons, Canvas FX & transitions",
                        color = SwiftTextGrey,
                        fontSize = 11.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF38BDF8).copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        "${filteredCatalogSpecs.size} live",
                        color = Color(0xFF38BDF8),
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = catalogSearch,
                onValueChange = { catalogSearch = it },
                placeholder = { Text("Search ${SwiftAnimationCatalog.ALL.size} animations (text, loading, orb...)", fontSize = 12.sp, color = SwiftTextGrey) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = SwiftTextGrey, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color(0xFF38BDF8),
                    unfocusedBorderColor = SwiftDarkBorder,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedContainerColor = SwiftDarkSurface,
                    unfocusedContainerColor = SwiftDarkSurface
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("anim_catalog_search")
            )

            Spacer(modifier = Modifier.height(10.dp))

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(SwiftAnimCategory.entries) { category ->
                    val isSelectedCat = selectedAnimCategory == category
                    FilterChip(
                        selected = isSelectedCat,
                        onClick = { selectedAnimCategory = category },
                        label = {
                            Text(
                                category.label,
                                fontSize = 11.sp,
                                fontWeight = if (isSelectedCat) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF38BDF8),
                            selectedLabelColor = Color.Black,
                            containerColor = SwiftDarkSurface,
                            labelColor = Color.White
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            SwiftAnimationStageBanner(
                selected = selectedAnimSpec,
                replaySeed = stageReplaySeed,
                onReplay = { stageReplaySeed++ }
            )

            Spacer(modifier = Modifier.height(12.dp))

            if (filteredCatalogSpecs.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SwiftDarkSurface)
                        .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(14.dp))
                        .padding(24.dp)
                ) {
                    Text(
                        "No animations match \"$catalogSearch\"",
                        color = SwiftTextGrey,
                        fontSize = 13.sp
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    filteredCatalogSpecs.chunked(2).forEach { pair ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            pair.forEach { spec ->
                                SwiftAnimationCatalogItemCard(
                                    spec = spec,
                                    isSelected = selectedAnimSpec.id == spec.id,
                                    onClick = {
                                        selectedAnimSpec = spec
                                        stageReplaySeed++
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (pair.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(30.dp))
        }

        // Preview Bottom Sheet
        if (showBottomSheetPreview) {
            ModalBottomSheet(
                onDismissRequest = { showBottomSheetPreview = false },
                containerColor = Color(0xFF151821),
                contentColor = Color.White,
                sheetState = rememberModalBottomSheetState()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 20.dp)
                ) {
                    Text("Spring Motion Bottom Sheet", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "Demonstrates SWIFT's 300–400ms entrance physics with inertia tracking and swipe-to-dismiss drag gestures.",
                        color = SwiftTextGrey,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Button(
                        onClick = { showBottomSheetPreview = false },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text("Dismiss Bottom Sheet", fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
fun AnimatedSuccessCheckmark(
    key: Int,
    size: androidx.compose.ui.unit.Dp = 50.dp
) {
    androidx.compose.runtime.key(key) {
        AnimatedSuccessCheckmark(size = size)
    }
}
