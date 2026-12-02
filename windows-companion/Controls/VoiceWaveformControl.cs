using System;
using System.Windows;
using System.Windows.Media;
using System.Windows.Threading;
using SwiftCompanion.Models;

namespace SwiftCompanion.Controls
{
    /// <summary>
    /// 18-bar animated voice waveform matching Android AssistantVoiceWaveform (Motion.kt).
    /// </summary>
    public sealed class VoiceWaveformControl : FrameworkElement
    {
        public static readonly DependencyProperty VisualStateProperty =
            DependencyProperty.Register(
                nameof(VisualState),
                typeof(AssistantVisualState),
                typeof(VoiceWaveformControl),
                new FrameworkPropertyMetadata(AssistantVisualState.Idle, FrameworkPropertyMetadataOptions.AffectsRender));

        public AssistantVisualState VisualState
        {
            get => (AssistantVisualState)GetValue(VisualStateProperty);
            set => SetValue(VisualStateProperty, value);
        }

        private readonly DispatcherTimer _timer;
        private double _phase;
        private const int BarCount = 18;

        public VoiceWaveformControl()
        {
            _timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(24) };
            _timer.Tick += (_, _) =>
            {
                var speed = VisualState == AssistantVisualState.Speaking ? 0.14 :
                            VisualState == AssistantVisualState.Listening ? 0.11 : 0.05;
                _phase += speed;
                if (_phase > Math.PI * 200) _phase = 0;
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
            if (w <= 12 || h <= 6) return;

            var barWidth = Math.Max(3.0, w / (BarCount * 1.9));
            var spacing = (w - (barWidth * BarCount)) / Math.Max(1, BarCount - 1);
            var centerY = h / 2.0;
            var maxAmp = (h * 0.86) / 2.0;

            var color = VisualState switch
            {
                AssistantVisualState.Speaking => System.Windows.Media.Color.FromRgb(56, 189, 248),
                AssistantVisualState.Listening => System.Windows.Media.Color.FromRgb(34, 197, 94),
                AssistantVisualState.Processing => System.Windows.Media.Color.FromRgb(168, 85, 247),
                AssistantVisualState.Error => System.Windows.Media.Color.FromRgb(239, 68, 68),
                _ => System.Windows.Media.Color.FromRgb(100, 116, 139)
            };
            var brush = new SolidColorBrush(color);

            for (int i = 0; i < BarCount; i++)
            {
                var progress = i / (double)BarCount;
                double amp = VisualState switch
                {
                    AssistantVisualState.Speaking => Math.Abs(Math.Sin(_phase + progress * 4.0 * Math.PI)) * maxAmp * 0.92 + 4.0,
                    AssistantVisualState.Listening => Math.Abs(Math.Sin(_phase * 1.4 + progress * 2.5 * Math.PI)) * maxAmp * 0.68 + 3.0,
                    AssistantVisualState.Processing => Math.Abs(Math.Sin(_phase * 1.8 + progress * 3.0 * Math.PI)) * maxAmp * 0.55 + 3.0,
                    _ => Math.Abs(Math.Sin(_phase * 0.5 + progress * Math.PI)) * 5.0 + 2.5
                };

                var x = i * (barWidth + spacing);
                var rect = new Rect(x, centerY - amp, barWidth, Math.Max(4.0, amp * 2.0));
                dc.DrawRoundedRectangle(brush, null, rect, barWidth / 2.0, barWidth / 2.0);
            }
        }
    }
}
