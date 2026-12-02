using System;
using System.Globalization;
using System.Windows;
using System.Windows.Media;
using System.Windows.Threading;
using SwiftCompanion.Models;

namespace SwiftCompanion.Controls
{
    /// <summary>
    /// Desktop equivalent of Android LivingAssistantAvatar (Motion.kt):
    /// - Circular #0F1115 SW monogram core
    /// - Breathing idle cycle (0.95..1.05)
    /// - Outer pulsing ripple ring during Listening/Speaking
    /// - Rotating orbit segment during Processing
    /// - Semantic colors matching Color.kt (#38BDF8, #22C55E, #EF4444, #A855F7)
    /// </summary>
    public sealed class LivingAvatarControl : FrameworkElement
    {
        public static readonly DependencyProperty VisualStateProperty =
            DependencyProperty.Register(
                nameof(VisualState),
                typeof(AssistantVisualState),
                typeof(LivingAvatarControl),
                new FrameworkPropertyMetadata(AssistantVisualState.Idle, FrameworkPropertyMetadataOptions.AffectsRender));

        public AssistantVisualState VisualState
        {
            get => (AssistantVisualState)GetValue(VisualStateProperty);
            set => SetValue(VisualStateProperty, value);
        }

        private readonly DispatcherTimer _timer;
        private double _phase;

        public LivingAvatarControl()
        {
            _timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(22) };
            _timer.Tick += (_, _) =>
            {
                _phase += 0.045;
                if (_phase > 10000) _phase = 0;
                InvalidateVisual();
            };
            Loaded += (_, _) => _timer.Start();
            Unloaded += (_, _) => _timer.Stop();
        }

        protected override void OnRender(DrawingContext dc)
        {
            base.OnRender(dc);
            var w = ActualWidth;
            var h = ActualHeight;
            if (w <= 4 || h <= 4) return;

            var center = new System.Windows.Point(w / 2.0, h / 2.0);
            var baseRadius = Math.Min(w, h) * 0.34;

            var accent = VisualState switch
            {
                AssistantVisualState.Listening => System.Windows.Media.Color.FromRgb(34, 197, 94),
                AssistantVisualState.Speaking => System.Windows.Media.Color.FromRgb(56, 189, 248),
                AssistantVisualState.Processing => System.Windows.Media.Color.FromRgb(168, 85, 247),
                AssistantVisualState.Error => System.Windows.Media.Color.FromRgb(239, 68, 68),
                _ => System.Windows.Media.Color.FromRgb(56, 189, 248)
            };

            if (VisualState is AssistantVisualState.Speaking or AssistantVisualState.Listening)
            {
                var t = (_phase * 0.55) % 1.0;
                var rippleR = baseRadius * (1.0 + 0.36 * t);
                var alpha = (byte)(140 * (1.0 - t));
                var rippleBrush = new SolidColorBrush(System.Windows.Media.Color.FromArgb(alpha, accent.R, accent.G, accent.B));
                dc.DrawEllipse(rippleBrush, null, center, rippleR, rippleR);
            }
            else
            {
                var haloBrush = new SolidColorBrush(System.Windows.Media.Color.FromArgb(30, accent.R, accent.G, accent.B));
                dc.DrawEllipse(haloBrush, null, center, baseRadius * 1.24, baseRadius * 1.24);
            }

            var scale = VisualState == AssistantVisualState.Idle
                ? 0.96 + 0.06 * (0.5 + 0.5 * Math.Sin(_phase * 0.9))
                : 1.0;
            var coreR = baseRadius * scale;

            var coreFill = new SolidColorBrush(System.Windows.Media.Color.FromRgb(15, 17, 21));
            var ringPen = new System.Windows.Media.Pen(new SolidColorBrush(accent), 3.0);
            dc.DrawEllipse(coreFill, ringPen, center, coreR, coreR);

            if (VisualState == AssistantVisualState.Processing)
            {
                var angleDeg = (_phase * 95.0) % 360.0;
                var startRad = angleDeg * Math.PI / 180.0;
                var endRad = (angleDeg + 100.0) * Math.PI / 180.0;
                var rArc = coreR * 1.14;
                var p1 = new System.Windows.Point(center.X + rArc * Math.Cos(startRad), center.Y + rArc * Math.Sin(startRad));
                var p2 = new System.Windows.Point(center.X + rArc * Math.Cos(endRad), center.Y + rArc * Math.Sin(endRad));
                var geo = new StreamGeometry();
                using (var ctx = geo.Open())
                {
                    ctx.BeginFigure(p1, false, false);
                    ctx.ArcTo(p2, new System.Windows.Size(rArc, rArc), 0, false, SweepDirection.Clockwise, true, false);
                }
                dc.DrawGeometry(null, new System.Windows.Media.Pen(new SolidColorBrush(System.Windows.Media.Color.FromRgb(56, 189, 248)), 2.5), geo);
            }

            var dpi = VisualTreeHelper.GetDpi(this).PixelsPerDip;
            var ft = new FormattedText(
                "SW",
                CultureInfo.InvariantCulture,
                System.Windows.FlowDirection.LeftToRight,
                new Typeface(new System.Windows.Media.FontFamily("Segoe UI"), FontStyles.Normal, FontWeights.Bold, FontStretches.Normal),
                Math.Max(12, coreR * 0.62),
                System.Windows.Media.Brushes.White,
                dpi);
            dc.DrawText(ft, new System.Windows.Point(center.X - ft.Width / 2.0, center.Y - ft.Height / 2.0));
        }
    }
}
