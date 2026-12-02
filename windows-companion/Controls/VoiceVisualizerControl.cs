using System;
using System.Globalization;
using System.Windows;
using System.Windows.Media;
using SwiftCompanion.Models;

namespace SwiftCompanion.Controls
{
    /// <summary>
    /// Video 1 + Video 2 inspired 60fps circular holographic voice & assistant visualizer.
    /// Reacts dynamically to AssistantVisualState (Idle, Listening, Processing, Speaking, Error)
    /// and customizable theme presets (Orange Holographic, Cyan Pulse, Emerald Core, Violet Arc).
    /// </summary>
    public sealed class VoiceVisualizerControl : FrameworkElement
    {
        public static readonly DependencyProperty VisualStateProperty =
            DependencyProperty.Register(
                nameof(VisualState),
                typeof(AssistantVisualState),
                typeof(VoiceVisualizerControl),
                new FrameworkPropertyMetadata(AssistantVisualState.Idle, FrameworkPropertyMetadataOptions.AffectsRender));

        public static readonly DependencyProperty ThemePresetProperty =
            DependencyProperty.Register(
                nameof(ThemePreset),
                typeof(VisualizerThemePreset),
                typeof(VoiceVisualizerControl),
                new FrameworkPropertyMetadata(VisualizerThemePreset.OrangeHolographic, FrameworkPropertyMetadataOptions.AffectsRender));

        public static readonly DependencyProperty CompactModeProperty =
            DependencyProperty.Register(
                nameof(CompactMode),
                typeof(bool),
                typeof(VoiceVisualizerControl),
                new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender));

        public AssistantVisualState VisualState
        {
            get => (AssistantVisualState)GetValue(VisualStateProperty);
            set => SetValue(VisualStateProperty, value);
        }

        public VisualizerThemePreset ThemePreset
        {
            get => (VisualizerThemePreset)GetValue(ThemePresetProperty);
            set => SetValue(ThemePresetProperty, value);
        }

        public bool CompactMode
        {
            get => (bool)GetValue(CompactModeProperty);
            set => SetValue(CompactModeProperty, value);
        }

        private double _phase;
        private DateTime _lastTick = DateTime.UtcNow;

        public VoiceVisualizerControl()
        {
            Loaded += (_, _) => CompositionTarget.Rendering += OnRendering;
            Unloaded += (_, _) => CompositionTarget.Rendering -= OnRendering;
        }

        private void OnRendering(object? sender, EventArgs e)
        {
            var now = DateTime.UtcNow;
            var dt = Math.Min(0.05, (now - _lastTick).TotalSeconds);
            _lastTick = now;

            var speed = VisualState switch
            {
                AssistantVisualState.Listening => 2.8,
                AssistantVisualState.Processing => 4.2,
                AssistantVisualState.Speaking => 3.5,
                AssistantVisualState.Error => 1.8,
                _ => 0.85
            };
            _phase = (_phase + dt * speed) % (Math.PI * 200);
            InvalidateVisual();
        }

        protected override void OnRender(DrawingContext dc)
        {
            base.OnRender(dc);
            var w = ActualWidth;
            var h = ActualHeight;
            if (w <= 8 || h <= 8) return;

            var cx = w / 2.0;
            var cy = h / 2.0;
            var center = new System.Windows.Point(cx, cy);
            var maxRadius = Math.Min(w, h) * 0.44;

            var (primary, secondary) = ResolvePalette();

            // Outer ambient holographic glow
            var pulse = VisualState switch
            {
                AssistantVisualState.Speaking => 0.90 + 0.12 * Math.Sin(_phase * 4.5),
                AssistantVisualState.Listening => 0.92 + 0.08 * Math.Sin(_phase * 3.0),
                AssistantVisualState.Processing => 0.95 + 0.05 * Math.Cos(_phase * 5.0),
                _ => 0.96 + 0.03 * Math.Sin(_phase * 1.4)
            };

            var glowBrush = new RadialGradientBrush
            {
                GradientStops = new GradientStopCollection
                {
                    new GradientStop(System.Windows.Media.Color.FromArgb(95, primary.R, primary.G, primary.B), 0.0),
                    new GradientStop(System.Windows.Media.Color.FromArgb(24, secondary.R, secondary.G, secondary.B), 0.55),
                    new GradientStop(System.Windows.Media.Color.FromArgb(0, primary.R, primary.G, primary.B), 1.0)
                }
            };
            dc.DrawEllipse(glowBrush, null, center, maxRadius * 1.08 * pulse, maxRadius * 1.08 * pulse);

            // Rotating segmented outer & inner rings
            DrawArcRing(dc, center, maxRadius * 0.94, 2.2, primary, 185, _phase * 38.0, 220);
            DrawArcRing(dc, center, maxRadius * 0.78, 3.0, secondary, 230, -_phase * 52.0 + 40, 240);
            DrawArcRing(dc, center, maxRadius * 0.60, 1.8, primary, 150, _phase * 72.0 + 110, 190);

            // Harmonic waveform spikes when Speaking/Listening/Processing
            int barCount = CompactMode ? 24 : 36;
            double barAmpBase = VisualState switch
            {
                AssistantVisualState.Speaking => maxRadius * 0.17,
                AssistantVisualState.Listening => maxRadius * 0.13,
                AssistantVisualState.Processing => maxRadius * 0.09,
                _ => maxRadius * 0.035
            };
            var barPen = new System.Windows.Media.Pen(new SolidColorBrush(System.Windows.Media.Color.FromArgb(200, secondary.R, secondary.G, secondary.B)), CompactMode ? 1.6 : 2.1)
            {
                StartLineCap = PenLineCap.Round,
                EndLineCap = PenLineCap.Round
            };
            for (int i = 0; i < barCount; i++)
            {
                double angle = (i / (double)barCount) * Math.PI * 2.0 + _phase * 0.35;
                double wave = 0.4 + 0.6 * Math.Abs(Math.Sin(_phase * 3.1 + i * 0.55));
                double rInner = maxRadius * 0.43;
                double rOuter = rInner + barAmpBase * wave;
                var p1 = new System.Windows.Point(cx + Math.Cos(angle) * rInner, cy + Math.Sin(angle) * rInner);
                var p2 = new System.Windows.Point(cx + Math.Cos(angle) * rOuter, cy + Math.Sin(angle) * rOuter);
                dc.DrawLine(barPen, p1, p2);
            }

            // Inner glowing core orb
            var coreRadius = maxRadius * 0.36 * pulse;
            var coreFill = new RadialGradientBrush
            {
                GradientStops = new GradientStopCollection
                {
                    new GradientStop(System.Windows.Media.Color.FromArgb(225, secondary.R, secondary.G, secondary.B), 0.0),
                    new GradientStop(System.Windows.Media.Color.FromArgb(145, primary.R, primary.G, primary.B), 0.65),
                    new GradientStop(System.Windows.Media.Color.FromArgb(30, primary.R, primary.G, primary.B), 1.0)
                }
            };
            dc.DrawEllipse(coreFill, new System.Windows.Media.Pen(new SolidColorBrush(System.Windows.Media.Color.FromArgb(220, secondary.R, secondary.G, secondary.B)), 1.4), center, coreRadius, coreRadius);

            if (!CompactMode)
            {
                var label = VisualState.ToString().ToUpperInvariant();
                var dpi = VisualTreeHelper.GetDpi(this).PixelsPerDip;
                var ft = new FormattedText(
                    label,
                    CultureInfo.InvariantCulture,
                    System.Windows.FlowDirection.LeftToRight,
                    new Typeface(new System.Windows.Media.FontFamily("Segoe UI"), FontStyles.Normal, FontWeights.Bold, FontStretches.Normal),
                    Math.Max(9.5, maxRadius * 0.14),
                    System.Windows.Media.Brushes.White,
                    dpi);
                dc.DrawText(ft, new System.Windows.Point(cx - ft.Width / 2.0, cy - ft.Height / 2.0));
            }
        }

        private (System.Windows.Media.Color Primary, System.Windows.Media.Color Secondary) ResolvePalette()
        {
            if (VisualState == AssistantVisualState.Error)
            {
                return (System.Windows.Media.Color.FromRgb(239, 68, 68), System.Windows.Media.Color.FromRgb(252, 165, 165));
            }
            return ThemePreset switch
            {
                VisualizerThemePreset.OrangeHolographic => (System.Windows.Media.Color.FromRgb(255, 115, 22), System.Windows.Media.Color.FromRgb(255, 194, 92)),
                VisualizerThemePreset.CyanPulse => (System.Windows.Media.Color.FromRgb(14, 165, 233), System.Windows.Media.Color.FromRgb(103, 232, 249)),
                VisualizerThemePreset.EmeraldCore => (System.Windows.Media.Color.FromRgb(16, 185, 129), System.Windows.Media.Color.FromRgb(110, 231, 183)),
                _ => (System.Windows.Media.Color.FromRgb(168, 85, 247), System.Windows.Media.Color.FromRgb(216, 180, 254))
            };
        }

        private static void DrawArcRing(
            DrawingContext dc,
            System.Windows.Point center,
            double radius,
            double thickness,
            System.Windows.Media.Color color,
            byte alpha,
            double startDeg,
            double sweepDeg)
        {
            if (radius <= 2) return;
            double startRad = startDeg * Math.PI / 180.0;
            double endRad = (startDeg + sweepDeg) * Math.PI / 180.0;

            var p1 = new System.Windows.Point(
                center.X + Math.Cos(startRad) * radius,
                center.Y + Math.Sin(startRad) * radius);
            var p2 = new System.Windows.Point(
                center.X + Math.Cos(endRad) * radius,
                center.Y + Math.Sin(endRad) * radius);

            var geo = new StreamGeometry();
            using (var ctx = geo.Open())
            {
                ctx.BeginFigure(p1, false, false);
                ctx.ArcTo(
                    p2,
                    new System.Windows.Size(radius, radius),
                    0,
                    sweepDeg > 180,
                    SweepDirection.Clockwise,
                    true,
                    false);
            }
            geo.Freeze();

            var pen = new System.Windows.Media.Pen(new SolidColorBrush(System.Windows.Media.Color.FromArgb(alpha, color.R, color.G, color.B)), thickness)
            {
                StartLineCap = PenLineCap.Round,
                EndLineCap = PenLineCap.Round
            };
            dc.DrawGeometry(null, pen, geo);
        }
    }
}
