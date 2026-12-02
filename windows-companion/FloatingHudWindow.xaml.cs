using System;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Input;
using SwiftCompanion.Models;

namespace SwiftCompanion
{
    public partial class FloatingHudWindow : Window
    {
        private readonly Func<string, Task> _onSubmitCommand;
        private readonly Action _onWakeAllPhones;
        private readonly Action _onShowMainWindow;

        public FloatingHudWindow(
            Func<string, Task> onSubmitCommand,
            Action onWakeAllPhones,
            Action onShowMainWindow)
        {
            InitializeComponent();
            _onSubmitCommand = onSubmitCommand;
            _onWakeAllPhones = onWakeAllPhones;
            _onShowMainWindow = onShowMainWindow;

            Left = Math.Max(20, (SystemParameters.PrimaryScreenWidth - Width) / 2.0);
            Top = 14;
        }

        public void SyncState(
            AssistantVisualState state,
            VisualizerThemePreset theme,
            string statusLine)
        {
            HudVisualizer.VisualState = state;
            HudVisualizer.ThemePreset = theme;
            TxtHudStatus.Text = statusLine;
            HudRootBorder.BorderBrush = theme switch
            {
                VisualizerThemePreset.OrangeHolographic => new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(255, 122, 24)),
                VisualizerThemePreset.CyanPulse => new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(56, 189, 248)),
                VisualizerThemePreset.EmeraldCore => new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(34, 197, 94)),
                _ => new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(168, 85, 247))
            };
        }

        private void OnHudDragMove(object sender, MouseButtonEventArgs e)
        {
            if (e.LeftButton == MouseButtonState.Pressed)
            {
                try { DragMove(); } catch { }
            }
        }

        private async void OnHudInputKeyDown(object sender, System.Windows.Input.KeyEventArgs e)
        {
            if (e.Key == Key.Enter)
            {
                e.Handled = true;
                await SubmitHudInputAsync();
            }
        }

        private async void OnHudRunClick(object sender, RoutedEventArgs e)
        {
            await SubmitHudInputAsync();
        }

        private async Task SubmitHudInputAsync()
        {
            var text = InputHudPrompt.Text.Trim();
            if (string.IsNullOrWhiteSpace(text)) return;
            InputHudPrompt.Text = string.Empty;
            await _onSubmitCommand(text);
        }

        private void OnHudWakePhonesClick(object sender, RoutedEventArgs e) => _onWakeAllPhones();

        private void OnHudShowMainClick(object sender, RoutedEventArgs e) => _onShowMainWindow();

        private void OnHudHideClick(object sender, RoutedEventArgs e) => Hide();
    }
}
