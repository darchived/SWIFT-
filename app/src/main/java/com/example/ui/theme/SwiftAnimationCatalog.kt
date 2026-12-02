package com.example.ui.theme

enum class SwiftAnimCategory(val label: String) {
    ALL("All (108)"),
    TEXT("Text (22)"),
    LOADING("Loading (22)"),
    VOICE_ORB("Voice & Orb (18)"),
    BUTTON_CARD("Buttons & Cards (18)"),
    GEOMETRIC("Canvas FX (14)"),
    ENTRANCE("Entrances (14)")
}

data class SwiftAnimSpec(
    val id: Int,
    val name: String,
    val category: SwiftAnimCategory,
    val subtitle: String,
    val variantIndex: Int
)

/**
 * Complete catalog of 108 distinct kinetic animations spanning text effects,
 * loading indicators, voice waveforms/orbs, interactive cards, procedural Canvas art, and transitions.
 */
object SwiftAnimationCatalog {

    val ALL: List<SwiftAnimSpec> = buildList {
        var nextId = 1

        val textSpecs = listOf(
            "Typewriter Stream" to "Character-by-character live token reveal",
            "Word Fade Cascade" to "Staggered opacity unlock per token",
            "Neon Marquee Slide" to "Continuous horizontal ticker glide",
            "Elastic Letter Bounce" to "Spring vertical hop across characters",
            "Cyber Glitch Jitter" to "Micro RGB horizontal offset bursts",
            "Kinetic Skew Lean" to "Dynamic velocity shear on headlines",
            "Shimmer Wave Sweep" to "Linear gradient highlight pass",
            "Chroma Spectrum Flow" to "Smooth hue shift across brand copy",
            "Letter Spacing Expand" to "Aerodynamic tracking breathe",
            "Vertical Roll Counter" to "Odometer digit tumbler reveal",
            "Whisper Opacity Pulse" to "Gentle ambient focus fade",
            "Spotlight Cursor Scan" to "Moving luminance beam over text",
            "Matrix Decode Scramble" to "Cipher glyph resolve into headline",
            "Baseline Wave Sinusoid" to "Harmonic vertical wave per letter",
            "Subscript Pop Reveal" to "Elastic baseline settle on mount",
            "Strobe Status Blink" to "High-contrast telemetry indicator",
            "Underline Draw Trace" to "Vector accent rule expansion",
            "Stamp Slam Scale" to "Crisp overshoot settle on labels",
            "Split Curtain Unveil" to "Dual-half mask expansion reveal",
            "Mirror Flip Axis" to "3D rotationX headline flip",
            "Echo Trail Ghost" to "Delayed translucent shadow copy",
            "Sparkle Accent Pulse" to "Synchronized star glyph twinkle"
        )
        textSpecs.forEachIndexed { idx, (name, desc) ->
            add(SwiftAnimSpec(nextId++, name, SwiftAnimCategory.TEXT, desc, idx))
        }

        val loadingSpecs = listOf(
            "Orbital Triple Ring" to "Concentric arcs rotating at prime speeds",
            "Dual Counter-Spin" to "Opposing cyan & violet segments",
            "Hypersonic Indeterminate" to "Accelerating track capsule sweep",
            "Quantum Five Dots" to "Phase-shifted harmonic dot bounce",
            "EKG Heartbeat Line" to "Oscilloscope health pulse sweep",
            "Radar Sweep Scanner" to "360-degree emerald telemetry beam",
            "Morphing Squircle" to "Corner-radius & rotation shape shift",
            "DNA Helix Twin" to "Intertwined dual cosine ribbons",
            "Hex Matrix Stagger" to "Sequential micro-grid illumination",
            "Liquid Fill Gauge" to "Oscillating wave level rise",
            "Neon Arc Dash" to "Elastic growing/shrinking circular stroke",
            "Sonar Ping Ripples" to "Concentric expanding radial fade",
            "Metronome Pendulum" to "Eased arc swing calibration",
            "Gyroscope Multi-Axis" to "Elliptical 3D orbit projection",
            "Skeleton Shimmer Stack" to "Multi-row linear gradient sweep",
            "Domino Waterfall" to "Cascading tilt sequence bars",
            "Hourglass Inversion" to "180-degree snap pause cadence",
            "Kaleidoscope Bloom" to "Radial petal scale & spin",
            "Elastic Rubber Loop" to "Stretch-and-snap capsule progress",
            "Constellation Link" to "Connecting moving vertices graph",
            "Infinity Trace Path" to "Figure-eight glowing comet dot",
            "Micro-Spinner Clock" to "12-spoke crisp tick fade"
        )
        loadingSpecs.forEachIndexed { idx, (name, desc) ->
            add(SwiftAnimSpec(nextId++, name, SwiftAnimCategory.LOADING, desc, idx))
        }

        val voiceSpecs = listOf(
            "Living SW Core" to "Breathing assistant avatar ring",
            "Sync Halo Pulse" to "Subtle 1.09x pulse during cloud sync",
            "Listening Emerald Wave" to "Multi-ring microphone pickup glow",
            "Speaking Frequency 18" to "18-bar symmetric speech equalizer",
            "Thinking Violet Vortex" to "High-velocity AI inference spin",
            "Wake Flash Burst" to "Amber hotword detection ring",
            "Vocal Peak Meter" to "Reactive stereo twin-column meter",
            "Whisper Low-Pass Tide" to "Gentle low-amplitude sine drift",
            "Dual Harmonics Ribbon" to "Overlaid dual-phase voice waves",
            "Neural Synapse Spark" to "Firing node pulses inside orb",
            "Echo Trail Concentric" to "Delayed vocal ripple dissipation",
            "Bass Thump Aura" to "Sub-frequency radial expansion",
            "Command Lock Reticle" to "Focusing crosshair confirmation",
            "Telemetry Radar Orb" to "Sweeping arc inside circular HUD",
            "Entangled Twin Cores" to "Orbiting voice & cloud nodes",
            "Plasma Edge Shimmer" to "Animated gradient orb perimeter",
            "Sonic Shockwave Ring" to "Crisp radial trigger blast",
            "Idle Calm Horizon" to "Minimal sleep-mode steady breathe"
        )
        voiceSpecs.forEachIndexed { idx, (name, desc) ->
            add(SwiftAnimSpec(nextId++, name, SwiftAnimCategory.VOICE_ORB, desc, idx))
        }

        val buttonSpecs = listOf(
            "Spring 0.94x Press" to "Tactile damping compression bounce",
            "Card Lift 1.025x" to "Subtle hover & touch elevation boost",
            "Magnetic Micro-Tilt" to "Responsive corner lean on touch",
            "Sheen Light Sweep" to "Diagonal specular highlight glint",
            "shockwave Ripple" to "Expanding touch circle fill",
            "Elastic Jelly Snap" to "Non-uniform X/Y squash & stretch",
            "Badge Status Pulse" to "Live green/amber indicator throb",
            "Floating Shadow Lift" to "Dynamic elevation shadow expansion",
            "Outline Trace Glow" to "Rotating gradient border sweep",
            "Spring ExpandCard" to "Smooth animateContentSize() drawer",
            "Peek Slide Action" to "Contextual chevron nudge motion",
            "Confirm Burst Dots" to "Six-particle radial celebration",
            "Error Shake Impulse" to "Horizontal harmonic rejection jiggle",
            "Toggle Pill Morph" to "Smooth track color & thumb glide",
            "Width Morph CTA" to "Label-to-spinner smooth morph",
            "Hold-to-Charge Bar" to "Progressive fill confirm fill",
            "Frosted Glint Border" to "Metallic glass edge reflection",
            "Layered Depth Parallax" to "Foreground/background offset shift"
        )
        buttonSpecs.forEachIndexed { idx, (name, desc) ->
            add(SwiftAnimSpec(nextId++, name, SwiftAnimCategory.BUTTON_CARD, desc, idx))
        }

        val geometricSpecs = listOf(
            "Starfield Parallax" to "Multi-depth drifting space particles",
            "Hexagonal Hive Grid" to "Synchronized honeycomb scale wave",
            "Golden Spiral Orbit" to "Fibonacci rotating particle stream",
            "Sine Interference" to "Intersecting triple phase curves",
            "Lissajous Curve Trace" to "Parametric X/Y harmonic knot",
            "Prism Spectrum Split" to "Triangle beam dispersion arcs",
            "Voronoi Pulse Mesh" to "Oscillating geometric polygons",
            "Circuit Board Trace" to "Traveling electrons on PCB rails",
            "Compass Seek Needle" to "Damped overshoot cardinal settle",
            "Nebula Radial Cloud" to "Layered translucent color blooms",
            "Gravity Satellite Ring" to "Keplerian inner/outer orbital speeds",
            "Kaleidoscope Star" to "Six-fold symmetric vector bloom",
            "Digital Matrix Drop" to "Vertical luminance column cascade",
            "Concentric Diamond" to "Rotating nested diamond lattice"
        )
        geometricSpecs.forEachIndexed { idx, (name, desc) ->
            add(SwiftAnimSpec(nextId++, name, SwiftAnimCategory.GEOMETRIC, desc, idx))
        }

        val entranceSpecs = listOf(
            "Spring Pop-In" to "0.85x to 1.0x bouncy entrance reveal",
            "Slide Down Curtain" to "Top-edge banner spring arrival",
            "Staggered List Entry" to "45ms cascading row entrance",
            "Bottom Sheet Inertia" to "Smooth vertical sheet rise",
            "Circular Iris Expand" to "Radial mask reveal from center",
            "Zoom Axis Crisp" to "Depth Z-axis screen transition",
            "Diagonal Glide In" to "Combined X/Y offset reveal",
            "3D Card Flip Turn" to "RotationY 90-to-0 degree turn",
            "Stack Unfold Fan" to "Spread fan card reveal",
            "Ribbon Horizontal Unroll" to "Width clip expansion pass",
            "Drop & Bounce Settle" to "Gravity accelerate + bounce settle",
            "Smooth Cross-Dissolve" to "Reduced-motion accessible fade",
            "Swipe Peek Entrance" to "Horizontal slide + alpha pair",
            "Hero Avatar Expand" to "Scale bounce + halo ring flash"
        )
        entranceSpecs.forEachIndexed { idx, (name, desc) ->
            add(SwiftAnimSpec(nextId++, name, SwiftAnimCategory.ENTRANCE, desc, idx))
        }
    }
}
