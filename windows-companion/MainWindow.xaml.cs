using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using SwiftCompanion.Helpers;
using SwiftCompanion.Models;
using SwiftCompanion.Services;

namespace SwiftCompanion
{
    public partial class MainWindow : Window
    {
        private readonly CompanionConfig _config;
        private readonly DpapiSecretStore _secretStore;
        private readonly GoogleDesktopAuthService _auth;
        private readonly FirestoreSyncClient _firestoreClient;
        private readonly DesktopWallpaperService _wallpaperService;
        private readonly MultiPhoneManager _multiPhone;
        private readonly OfflineAssistantEngine _assistant;
        private readonly LanBridgeServer _bridge;
        private readonly ScreenCaptureStreamer _screenStreamer;
        private readonly SwiftHubClient _hubClient;
        private readonly ObservableCollection<ChatMessageEntry> _chatMessages = new();
        private readonly DispatcherTimer _cloudSyncTimer;

        private FloatingHudWindow? _floatingHud;
        private PendingTier3Approval? _pendingApproval;
        private bool _isUiReady;
        private bool _isDrawerExpanded = true;
        private bool _voicePowerEnabled = true;
        private string _activePageTag = "Home";
        private string? _renamingDeviceId;
        private bool _renamingCurrentPc;
        private int _syncTickCount;
        private ConnectionPhase _connectionPhase = ConnectionPhase.SignedOut;

        public MainWindow()
        {
            _config = CompanionConfigStore.Load();
            _secretStore = new DpapiSecretStore();
            _auth = new GoogleDesktopAuthService(_config, _secretStore);
            _firestoreClient = new FirestoreSyncClient(_auth);
            _wallpaperService = new DesktopWallpaperService();
            _multiPhone = new MultiPhoneManager();
            _multiPhone.AttachCloudSync(_firestoreClient, _config);
            _assistant = new OfflineAssistantEngine(_config, _multiPhone, _wallpaperService, _secretStore);
            _bridge = new LanBridgeServer(_config, _multiPhone);
            _screenStreamer = new ScreenCaptureStreamer();
            _hubClient = new SwiftHubClient();

            _cloudSyncTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(5) };
            _cloudSyncTimer.Tick += async (_, _) => await RunCloudSyncTickAsync();

            App.ApplySwiftTheme(_config.IsDarkTheme);
            InitializeComponent();

            ListChatMessages.ItemsSource = _chatMessages;
            WireEvents();
            SyncInitialUiFromConfig();
            AttachSwiftMotionEffects();
            _isUiReady = true;

            _bridge.Start();
            TxtLanAddress.Text = $"LAN Bridge: {LanBridgeServer.ResolveLocalLanIp()}:{_bridge.BoundPort} (0.0.0.0:{_bridge.BoundPort})";
            TxtPairingCode.Text = $"Manual Fallback Code: {_bridge.GenerateNewSixDigitCode()}";

            AppendChatMessage(new ChatMessageEntry
            {
                Sender = "swift",
                SourceLabel = "Companion Engine",
                Text = "SWIFT Windows Companion initialized. Your Google account session, desktop controls, and synced Android devices are ready."
            });

            _ = InitializeSessionAndDiscoveryAsync();
        }

        private void WireEvents()
        {
            _auth.LogEmitted += AppendLog;
            _auth.SessionChanged += session => Dispatcher.Invoke(() => UpdateAuthVisuals(session));

            _firestoreClient.LogEmitted += AppendLog;
            _firestoreClient.ThisPcRevocationChanged += revoked => Dispatcher.Invoke(() =>
            {
                PcRevokedBanner.Visibility = revoked ? Visibility.Visible : Visibility.Collapsed;
                TxtCurrentPcStatus.Text = revoked
                    ? "Access Revoked · Blocked from remote execution"
                    : $"Account Synced · {LanBridgeServer.ResolveLocalLanIp()}:{_bridge.BoundPort}";
                if (revoked)
                {
                    SetConnectionPhase(ConnectionPhase.Error, "PC Access Revoked");
                    ShowNotificationBanner("Remote access to this PC was revoked. Click 'Restore PC Access' on Home to re-enable.");
                }
            });

            _bridge.LogEmitted += AppendLog;
            _bridge.PairedDeviceConnected += (deviceName, uid) => Dispatcher.Invoke(() =>
            {
                if (!string.IsNullOrWhiteSpace(uid) && string.IsNullOrWhiteSpace(_config.PairedUserId))
                {
                    _config.PairedUserId = uid;
                    CompanionConfigStore.Save(_config);
                }
                ShowNotificationBanner($"Connected over LAN: {deviceName}");
                _ = _multiPhone.RefreshAllPhonesAsync();
            });
            _bridge.FileReceived += entry => Dispatcher.Invoke(() =>
            {
                ListReceivedFiles.Items.Insert(0,
                    $"[{entry.ReceivedAt:HH:mm:ss}] {(entry.Sha256Verified ? "SHA-256 OK" : "CHECK FAIL")} · {entry.FileName} ({entry.SizeBytes / 1024.0:F1} KB) -> {entry.SavedPath}");
                ShowNotificationBanner($"Received verified file: {entry.FileName}");
            });

            _multiPhone.LogEmitted += AppendLog;
            _multiPhone.PhonesUpdated += phones => Dispatcher.Invoke(() => RefreshPhonesUi(phones));

            _assistant.LogEmitted += AppendLog;

            _screenStreamer.FrameReady += (bmp, frames) => Dispatcher.Invoke(() =>
            {
                ImgScreenPreview.Source = bmp;
                TxtPreviewOverlay.Visibility = Visibility.Collapsed;
                if (frames % 30 == 0)
                {
                    AppendLog("SCREEN", $"Live PC screen preview streaming ({frames} frames captured)");
                }
            });

            _hubClient.LogEmitted += AppendLog;
            _hubClient.StateChanged += status => Dispatcher.Invoke(() =>
            {
                TxtHubRelayStatus.Text = $"Hub Relay: {status}";
            });
            _hubClient.ApprovalNeeded += (action, arg, risk) => Dispatcher.Invoke(() =>
            {
                ShowNotificationBanner($"Sentinel blocked unconfirmed {risk} action '{action}' ({arg})");
            });

            WindowsSentinelGate.AuditRecorded += rec => Dispatcher.Invoke(() =>
            {
                AppendLog("SENTINEL", $"{rec.Decision} [{rec.Risk}] {rec.Action}: {rec.Outcome}");
            });

            WindowsDesktopOperator.HoldStateChanged += (held, reason) => Dispatcher.Invoke(() =>
            {
                PanelHoldBanner.Visibility = held ? Visibility.Visible : Visibility.Collapsed;
                if (held) TxtHoldBannerReason.Text = reason;
            });
        }

        private void SyncInitialUiFromConfig()
        {
            ChkRemoteControl.IsChecked = _config.AllowRemoteControl;
            ChkFileTransfer.IsChecked = _config.AllowFileTransfer;
            ChkScreenStream.IsChecked = _config.AllowScreenStream;
            ChkVoiceFeedback.IsChecked = _config.VoiceFeedbackEnabled;

            ComboVisualizerTheme.SelectedIndex = _config.VisualizerTheme switch
            {
                VisualizerThemePreset.OrangeHolographic => 0,
                VisualizerThemePreset.CyanPulse => 1,
                VisualizerThemePreset.EmeraldCore => 2,
                _ => 3
            };
            MainVisualizer.ThemePreset = _config.VisualizerTheme;
            BtnThemeToggle.Content = _config.IsDarkTheme ? "🌙" : "☀";
            InputOverrideOAuthClientId.Text = _config.GoogleOAuthClientId;
            InputHubRelayUrl.Text = _config.HubRelayWsUrl;
            if (!string.IsNullOrWhiteSpace(_config.HubRelayWsUrl))
            {
                _hubClient.Start(_config.HubRelayWsUrl, _config);
            }

            TxtCurrentPcName.Text = string.IsNullOrWhiteSpace(_config.AliasName) ? _config.DeviceName : _config.AliasName;
            TxtCurrentPcPermissions.Text =
                $"{(_config.AllowRemoteControl ? "Remote Control ✓" : "Remote Control Off")} · " +
                $"{(_config.AllowFileTransfer ? "File Transfer ✓" : "File Transfer Off")} · " +
                $"{(_config.AllowScreenStream ? "Screen Stream ✓" : "Screen Stream Off")}";

            RefreshVaultKeysLabel();
            RefreshPowerPillVisual();
            RefreshPhonesUi(_multiPhone.GetPhonesSnapshot());
            UpdateNavHighlights();
        }

        private void AttachSwiftMotionEffects()
        {
            SwiftMotion.AttachCardLift(CardQuickPhones);
            SwiftMotion.AttachCardLift(CardQuickWake);
            SwiftMotion.AttachCardLift(CardQuickStudio);
            SwiftMotion.AttachCardLift(CardQuickPcDiag);
            SwiftMotion.AttachButtonBounce(BtnNewChat);
            SwiftMotion.AttachButtonBounce(BtnSignInGoogle);
        }

        private async Task InitializeSessionAndDiscoveryAsync()
        {
            SetConnectionPhase(ConnectionPhase.Discovering, "Checking saved Google session...");
            var restored = await _auth.RestoreSessionAsync();
            if (restored.Ok)
            {
                Dispatcher.Invoke(() =>
                {
                    AuthGateOverlay.Visibility = Visibility.Collapsed;
                    TxtAuthErrorBanner.Visibility = Visibility.Collapsed;
                    UpdateAuthVisuals(restored.Session);
                    SwiftMotion.AnimatePopIn(HomeAvatar);
                });
                await SyncAfterAuthAsync();
            }
            else
            {
                Dispatcher.Invoke(() =>
                {
                    AuthGateOverlay.Visibility = Visibility.Visible;
                    SetConnectionPhase(ConnectionPhase.SignedOut, "Sign in with Google");
                    SwiftMotion.AnimatePopIn(AuthAvatar);
                });
            }

            await RefreshLocalAiAndFleetAsync();
        }

        private async Task RefreshLocalAiAndFleetAsync()
        {
            var (internetOnline, ollamaModel) = await _assistant.RefreshConnectivityAsync();
            Dispatcher.Invoke(() =>
            {
                var aiText = !string.IsNullOrWhiteSpace(ollamaModel)
                    ? $" · Local Ollama ({ollamaModel})"
                    : (internetOnline ? " · Online · Cloud Relay Ready" : " · Offline Mode (Local Engine Active)");
                TxtOllamaStatus.Text = aiText;
            });

            await _multiPhone.RefreshAllPhonesAsync();
        }

        private async Task SyncAfterAuthAsync()
        {
            var lanIp = LanBridgeServer.ResolveLocalLanIp();
            var port = _bridge.BoundPort > 0 ? _bridge.BoundPort : _config.LanPort;
            var profile = await _firestoreClient.FetchUserProfileAsync(_config);
            if (profile.Ok)
            {
                Dispatcher.Invoke(() => UpdateAuthVisuals(_auth.CurrentSession));
            }

            var hb = await _firestoreClient.RegisterOrHeartbeatPcDeviceAsync(
                _config,
                lanIp,
                port,
                _multiPhone.GetAndroidPhonesSnapshot().Count);

            var cloudDevices = await _firestoreClient.FetchAccountDevicesAsync(_config);
            _multiPhone.MergeAccountDevices(cloudDevices);
            await _multiPhone.RefreshAllPhonesAsync();

            Dispatcher.Invoke(() =>
            {
                TxtCloudDiagnostics.Text = hb.Ok
                    ? $"Cloud Sync: {hb.Message} · {cloudDevices.Count} remote device(s) synced"
                    : $"Cloud Sync Notice: {hb.Message}";
                var totalConnected = _multiPhone.GetPhonesSnapshot().Count(p => p.IsOnline || p.IsCloudOnline);
                SetConnectionPhase(
                    hb.Ok ? ConnectionPhase.Connected : ConnectionPhase.Reconnecting,
                    hb.Ok ? $"Synced · {totalConnected} Online" : "Reconnecting...");
            });

            _cloudSyncTimer.Stop();
            _cloudSyncTimer.Start();
        }

        private async Task RunCloudSyncTickAsync()
        {
            if (!_firestoreClient.IsSignedIn) return;
            _syncTickCount++;

            await _firestoreClient.PollAndExecuteIncomingPcCommandsAsync(_config);

            if (_syncTickCount % 3 == 0)
            {
                var cloudDevices = await _firestoreClient.FetchAccountDevicesAsync(_config);
                _multiPhone.MergeAccountDevices(cloudDevices);
                await _multiPhone.RefreshAllPhonesAsync();
            }

            if (_syncTickCount % 5 == 0)
            {
                var lanIp = LanBridgeServer.ResolveLocalLanIp();
                await _firestoreClient.RegisterOrHeartbeatPcDeviceAsync(
                    _config,
                    lanIp,
                    _bridge.BoundPort,
                    _multiPhone.GetAndroidPhonesSnapshot().Count);
            }
        }

        private void UpdateAuthVisuals(GoogleAuthSession session)
        {
            if (session.IsValid)
            {
                var display = string.IsNullOrWhiteSpace(session.DisplayName) ? session.Email : session.DisplayName;
                var initials = BuildInitials(display);
                TxtDrawerAccountSub.Text = !string.IsNullOrWhiteSpace(session.Username)
                    ? $"@{session.Username}"
                    : session.Email;
                TxtHomeGreeting.Text = $"Swift is ready, {display.Split(' ').FirstOrDefault()}";
                TxtHomeStatusSubtitle.Text = $"Signed in as {session.Email} · Account-synced across your devices";
                TxtProfileName.Text = display;
                TxtProfileEmail.Text = session.Email;
                TxtProfileUsername.Text = string.IsNullOrWhiteSpace(session.Username)
                    ? $"UID: {session.Uid}"
                    : $"Username: @{session.Username} · UID: {session.Uid}";
                BtnProfileAuthAction.Content = "Sign Out";
                BtnDrawerSignOut.Content = "↪  Sign Out";
                TxtCurrentPcStatus.Text = _firestoreClient.IsThisPcRevoked
                    ? "Access Revoked · Blocked from remote execution"
                    : $"Auto-registered · LAN {LanBridgeServer.ResolveLocalLanIp()}:{_bridge.BoundPort}";
                UpdateTopAvatarInitials(initials);
            }
            else
            {
                TxtDrawerAccountSub.Text = "Offline Local Mode";
                TxtHomeGreeting.Text = "Swift is ready";
                TxtHomeStatusSubtitle.Text = "Offline Mode · Local PC & manual LAN controls available";
                TxtProfileName.Text = "Guest (Offline Mode)";
                TxtProfileEmail.Text = "Not signed in with Google";
                TxtProfileUsername.Text = "Sign in to sync phones automatically across networks";
                BtnProfileAuthAction.Content = "Sign In with Google";
                BtnDrawerSignOut.Content = "↪  Sign In with Google";
                UpdateTopAvatarInitials("SW");
            }
        }

        private void UpdateTopAvatarInitials(string initials)
        {
            BtnTopProfile.ApplyTemplate();
            if (BtnTopProfile.Template?.FindName("TxtAvatarInitials", BtnTopProfile) is TextBlock tb)
            {
                tb.Text = initials;
            }
        }

        private static string BuildInitials(string name)
        {
            var parts = (name ?? string.Empty).Split(' ', StringSplitOptions.RemoveEmptyEntries);
            if (parts.Length >= 2) return $"{char.ToUpperInvariant(parts[0][0])}{char.ToUpperInvariant(parts[1][0])}";
            if (parts.Length == 1 && parts[0].Length >= 2) return parts[0][..2].ToUpperInvariant();
            if (parts.Length == 1 && parts[0].Length == 1) return parts[0].ToUpperInvariant();
            return "SW";
        }

        private void RefreshPhonesUi(IReadOnlyList<PairedPhoneDevice> phones)
        {
            ListPairedPhones.ItemsSource = phones;
            EmptyDevicesCard.Visibility = phones.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
            var onlineCount = phones.Count(p => !p.IsRevoked && !p.IsDisconnected && (p.IsOnline || p.IsCloudOnline));
            TxtPhoneCountSummary.Text = phones.Count == 0
                ? "Account-Synced Devices (0)"
                : $"Account-Synced Devices ({phones.Count} total · {onlineCount} active)";

            if (_firestoreClient.IsSignedIn)
            {
                SetConnectionPhase(
                    _firestoreClient.IsThisPcRevoked ? ConnectionPhase.Error : ConnectionPhase.Connected,
                    _firestoreClient.IsThisPcRevoked ? "PC Revoked" : $"Synced · {onlineCount}/{phones.Count} Active");
            }
        }

        private void SetConnectionPhase(ConnectionPhase phase, string label)
        {
            _connectionPhase = phase;
            TxtConnectivityBadge.Text = label;

            var (bgHex, borderHex) = phase switch
            {
                ConnectionPhase.Connected => ("#102822", "#22C55E"),
                ConnectionPhase.SigningIn or ConnectionPhase.Discovering or ConnectionPhase.Reconnecting => ("#102336", "#38BDF8"),
                ConnectionPhase.Error => ("#2E1215", "#EF4444"),
                _ => ("#1F2026", "#5E606A")
            };
            BadgeConnectivity.Background = new SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(bgHex));
            BadgeConnectivity.BorderBrush = new SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(borderHex));

            _floatingHud?.SyncState(MainVisualizer.VisualState, _config.VisualizerTheme, $"SWIFT HUD · {label}");
        }

        private void SetAssistantVisualState(AssistantVisualState state)
        {
            HomeAvatar.VisualState = state;
            AssistantAvatar.VisualState = state;
            MainVisualizer.VisualState = state;
            VoiceWaveform.VisualState = state;
            AuthAvatar.VisualState = state;
            TxtAssistantState.Text = state.ToString().ToUpperInvariant();
            _floatingHud?.SyncState(state, _config.VisualizerTheme, $"SWIFT HUD · {state}");
        }

        private void SwitchPage(string tag)
        {
            _activePageTag = tag;
            PageHome.Visibility = tag == "Home" ? Visibility.Visible : Visibility.Collapsed;
            PageAssistant.Visibility = tag == "Assistant" ? Visibility.Visible : Visibility.Collapsed;
            PageDevices.Visibility = tag == "Devices" ? Visibility.Visible : Visibility.Collapsed;
            PageLibrary.Visibility = tag == "Library" ? Visibility.Visible : Visibility.Collapsed;
            PageStudio.Visibility = tag == "Studio" ? Visibility.Visible : Visibility.Collapsed;
            PageProfile.Visibility = tag == "Profile" ? Visibility.Visible : Visibility.Collapsed;
            PageDiagnostics.Visibility = tag == "Diagnostics" ? Visibility.Visible : Visibility.Collapsed;

            TxtPageTitle.Text = tag switch
            {
                "Devices" => "My SWIFT Devices",
                "Diagnostics" => "Diagnostics & Logs",
                _ => tag
            };

            FrameworkElement activeEl = tag switch
            {
                "Assistant" => PageAssistant,
                "Devices" => PageDevices,
                "Library" => PageLibrary,
                "Studio" => PageStudio,
                "Profile" => PageProfile,
                "Diagnostics" => PageDiagnostics,
                _ => PageHome
            };
            SwiftMotion.AnimatePageTransition(activeEl);
            UpdateNavHighlights();
        }

        private void UpdateNavHighlights()
        {
            var navButtons = new[]
            {
                (BtnNavHome, "Home"),
                (BtnNavAssistant, "Assistant"),
                (BtnNavDevices, "Devices"),
                (BtnNavLibrary, "Library"),
                (BtnNavStudio, "Studio"),
                (BtnNavProfile, "Profile"),
                (BtnNavDiagnostics, "Diagnostics")
            };

            foreach (var (btn, tag) in navButtons)
            {
                if (tag == _activePageTag)
                {
                    btn.Background = (System.Windows.Media.Brush)FindResource("SwiftElevatedBrush");
                    btn.Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(56, 189, 248));
                }
                else
                {
                    btn.ClearValue(BackgroundProperty);
                    btn.ClearValue(ForegroundProperty);
                }
            }
        }

        private async Task ExecutePromptAsync(string rawCommand)
        {
            var text = (rawCommand ?? string.Empty).Trim();
            if (string.IsNullOrWhiteSpace(text)) return;

            SwitchPage("Assistant");
            AppendChatMessage(new ChatMessageEntry
            {
                Sender = "you",
                SourceLabel = "Desktop Input",
                Text = text
            });

            SetAssistantVisualState(AssistantVisualState.Processing);
            var res = await _assistant.ProcessCommandAsync(text);

            if (res.PendingApproval != null)
            {
                _pendingApproval = res.PendingApproval;
                TxtTier3Prompt.Text = $"{res.PendingApproval.ActionSummary} — {res.PendingApproval.SafetyReason}";
                PanelTier3Approval.Visibility = Visibility.Visible;
                SwiftMotion.AnimatePopIn(PanelTier3Approval);
            }

            if (res.CapturedPhoneImageBytes != null && res.CapturedPhoneImageBytes.Length > 0)
            {
                DisplayImagePreview(res.CapturedPhoneImageBytes, "Phone screenshot preview");
            }

            AppendChatMessage(new ChatMessageEntry
            {
                Sender = "swift",
                SourceLabel = res.Succeeded ? "Executed" : "Assistant Notice",
                IsError = !res.Succeeded,
                Text = res.ResponseText
            });

            SetAssistantVisualState(res.VisualStateHint);
            _assistant.SpeakIfEnabled(res.ResponseText);
            _ = Task.Run(async () =>
            {
                await Task.Delay(2600);
                Dispatcher.Invoke(() =>
                {
                    if (MainVisualizer.VisualState == res.VisualStateHint)
                    {
                        SetAssistantVisualState(AssistantVisualState.Idle);
                    }
                });
            });
        }

        private void DisplayImagePreview(byte[] jpegOrPngBytes, string label)
        {
            try
            {
                using var ms = new MemoryStream(jpegOrPngBytes);
                var bmp = new BitmapImage();
                bmp.BeginInit();
                bmp.CacheOption = BitmapCacheOption.OnLoad;
                bmp.StreamSource = ms;
                bmp.EndInit();
                bmp.Freeze();
                ImgScreenPreview.Source = bmp;
                TxtPreviewOverlay.Visibility = Visibility.Collapsed;
                AppendLog("MEDIA", $"Updated Studio preview ({label}, {jpegOrPngBytes.Length / 1024} KB).");
            }
            catch (Exception ex)
            {
                AppendLog("WARN", $"Failed to render preview image: {ex.Message}");
            }
        }

        private void AppendChatMessage(ChatMessageEntry entry)
        {
            _chatMessages.Add(entry);
            while (_chatMessages.Count > 120)
            {
                _chatMessages.RemoveAt(0);
            }
            ListChatMessages.ScrollIntoView(entry);
        }

        private void AppendLog(string category, string message)
        {
            Dispatcher.Invoke(() =>
            {
                var line = $"[{DateTime.Now:HH:mm:ss}] [{category}] {message}";
                ListLogs.Items.Insert(0, line);
                while (ListLogs.Items.Count > 250)
                {
                    ListLogs.Items.RemoveAt(ListLogs.Items.Count - 1);
                }
            });
        }

        private void ShowNotificationBanner(string text)
        {
            TxtNotificationBanner.Text = text;
            NotificationBanner.Visibility = Visibility.Visible;
            SwiftMotion.AnimateBannerSlideDown(NotificationBanner);
        }

        private void RefreshVaultKeysLabel()
        {
            var keys = _secretStore.ListMaskedKeys();
            TxtVaultKeys.Text = keys.Count == 0
                ? "Stored DPAPI keys: none"
                : "Stored DPAPI keys: " + string.Join(" · ", keys.Select(kv => $"{kv.Key}={kv.Value}"));
        }

        // =================================================================
        // NAVIGATION, DRAWER, HEADER & AUTH EVENT HANDLERS
        // =================================================================

        private void OnNewChatClick(object sender, RoutedEventArgs e)
        {
            _chatMessages.Clear();
            AppendChatMessage(new ChatMessageEntry
            {
                Sender = "swift",
                SourceLabel = "New Session",
                Text = "Started a fresh SWIFT desktop session. Type a command or control any synced device."
            });
            SwitchPage("Assistant");
        }

        private void OnNavClick(object sender, RoutedEventArgs e)
        {
            if (sender is FrameworkElement fe && fe.Tag is string tag && !string.IsNullOrWhiteSpace(tag))
            {
                SwitchPage(tag);
            }
        }

        private async void OnSignOutClick(object sender, RoutedEventArgs e)
        {
            if (!_auth.CurrentSession.IsValid)
            {
                AuthGateOverlay.Visibility = Visibility.Visible;
                SwiftMotion.AnimatePopIn(AuthAvatar);
                return;
            }
            _cloudSyncTimer.Stop();
            await _firestoreClient.MarkPcOfflineAsync(_config);
            _auth.SignOut();
            TxtAuthErrorBanner.Visibility = Visibility.Collapsed;
            AuthGateOverlay.Visibility = Visibility.Visible;
            SetConnectionPhase(ConnectionPhase.SignedOut, "Signed Out");
            SwiftMotion.AnimatePopIn(AuthAvatar);
        }

        private void OnToggleDrawerClick(object sender, RoutedEventArgs e)
        {
            _isDrawerExpanded = !_isDrawerExpanded;
            DrawerColumn.Width = _isDrawerExpanded ? new GridLength(252) : new GridLength(0);
            DrawerContainer.Visibility = _isDrawerExpanded ? Visibility.Visible : Visibility.Collapsed;
        }

        private void OnTogglePowerClick(object sender, RoutedEventArgs e)
        {
            ToggleVoicePower();
        }

        private void OnHomePowerPillClick(object sender, MouseButtonEventArgs e)
        {
            ToggleVoicePower();
        }

        private void ToggleVoicePower()
        {
            _voicePowerEnabled = !_voicePowerEnabled;
            _config.VoiceFeedbackEnabled = _voicePowerEnabled;
            ChkVoiceFeedback.IsChecked = _voicePowerEnabled;
            CompanionConfigStore.Save(_config);
            BtnPowerToggle.Content = _voicePowerEnabled ? "Voice ON" : "Voice OFF";
            RefreshPowerPillVisual();
            ShowNotificationBanner(_voicePowerEnabled ? "SWIFT is ON · Voice readback enabled." : "SWIFT is OFF · Assistant paused.");
        }

        private void RefreshPowerPillVisual()
        {
            _voicePowerEnabled = _config.VoiceFeedbackEnabled;
            BtnPowerToggle.Content = _voicePowerEnabled ? "Voice ON" : "Voice OFF";
            var accentHex = _voicePowerEnabled ? "#22C55E" : "#EF4444";
            var bgHex = _voicePowerEnabled ? "#102822" : "#2E1215";
            var accentBrush = new SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(accentHex));
            BadgeHomePowerPill.Background = new SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(bgHex));
            BadgeHomePowerPill.BorderBrush = accentBrush;
            DotHomePower.Fill = accentBrush;
            TxtHomePowerPill.Foreground = accentBrush;
            TxtHomePowerPill.Text = _voicePowerEnabled ? "SWIFT IS ON · LISTENING" : "SWIFT IS OFF · PAUSED";
        }

        private void OnToggleFloatingHudClick(object sender, RoutedEventArgs e)
        {
            if (_floatingHud == null)
            {
                _floatingHud = new FloatingHudWindow(
                    cmd => Dispatcher.InvokeAsync(() => ExecutePromptAsync(cmd)).Task.Unwrap(),
                    () => _ = ExecutePromptAsync("wake all phones"),
                    () => Dispatcher.Invoke(() =>
                    {
                        Show();
                        WindowState = WindowState.Normal;
                        Activate();
                    }));
                _floatingHud.Closed += (_, _) => _floatingHud = null;
            }

            if (_floatingHud.IsVisible)
            {
                _floatingHud.Hide();
                BtnToggleFloatingHud.Content = "Top HUD";
            }
            else
            {
                _floatingHud.Show();
                _floatingHud.SyncState(MainVisualizer.VisualState, _config.VisualizerTheme, $"SWIFT HUD · {TxtConnectivityBadge.Text}");
                BtnToggleFloatingHud.Content = "Hide HUD";
            }
        }

        private void OnToggleThemeClick(object sender, RoutedEventArgs e)
        {
            _config.IsDarkTheme = !_config.IsDarkTheme;
            App.ApplySwiftTheme(_config.IsDarkTheme);
            CompanionConfigStore.Save(_config);
            BtnThemeToggle.Content = _config.IsDarkTheme ? "🌙" : "☀";
        }

        private void OnDismissBannerClick(object sender, RoutedEventArgs e)
        {
            NotificationBanner.Visibility = Visibility.Collapsed;
        }

        private async void OnRestoreCurrentPcClick(object sender, RoutedEventArgs e)
        {
            var ok = await _firestoreClient.SetDeviceRevokedInCloudAsync(_config, _config.DeviceId, false);
            if (ok)
            {
                PcRevokedBanner.Visibility = Visibility.Collapsed;
                await SyncAfterAuthAsync();
                ShowNotificationBanner("Restored Windows PC access cleanly.");
            }
            else
            {
                ShowNotificationBanner("Could not restore PC access — verify internet & Google Sign-In.");
            }
        }

        private async void OnSyncDevicesNowClick(object sender, RoutedEventArgs e)
        {
            SetConnectionPhase(ConnectionPhase.Discovering, "Syncing fleet...");
            if (_firestoreClient.IsSignedIn)
            {
                await SyncAfterAuthAsync();
            }
            else
            {
                await _multiPhone.RefreshAllPhonesAsync();
            }
            ShowNotificationBanner("Device sync & LAN telemetry refresh completed.");
        }

        private async void OnGoogleSignInClick(object sender, RoutedEventArgs e)
        {
            BtnSignInGoogle.IsEnabled = false;
            TxtSignInBtnLabel.Text = "Opening Browser...";
            TxtAuthErrorBanner.Visibility = Visibility.Collapsed;
            SetConnectionPhase(ConnectionPhase.SigningIn, "Waiting for Google...");

            try
            {
                var res = await _auth.SignInWithGoogleBrowserAsync();
                if (res.Ok)
                {
                    AuthGateOverlay.Visibility = Visibility.Collapsed;
                    UpdateAuthVisuals(res.Session);
                    await SyncAfterAuthAsync();
                    ShowNotificationBanner($"Signed in as {res.Session.Email}");
                }
                else
                {
                    TxtAuthErrorBanner.Text = res.Message;
                    TxtAuthErrorBanner.Visibility = Visibility.Visible;
                    SetConnectionPhase(ConnectionPhase.SignedOut, "Sign-In Cancelled");
                }
            }
            catch (Exception ex)
            {
                TxtAuthErrorBanner.Text = ex.Message;
                TxtAuthErrorBanner.Visibility = Visibility.Visible;
                SetConnectionPhase(ConnectionPhase.Error, "Auth Error");
            }
            finally
            {
                BtnSignInGoogle.IsEnabled = true;
                TxtSignInBtnLabel.Text = "Sign in with Google";
            }
        }

        private void OnContinueOfflineClick(object sender, RoutedEventArgs e)
        {
            AuthGateOverlay.Visibility = Visibility.Collapsed;
            UpdateAuthVisuals(new GoogleAuthSession());
            SetConnectionPhase(ConnectionPhase.Offline, "Offline · Local PC");
            ShowNotificationBanner("Running in Offline Local Mode. Sign in from Profile anytime to sync phones.");
        }

        private void OnSaveOAuthClientAndRetryClick(object sender, RoutedEventArgs e)
        {
            var customId = InputOverrideOAuthClientId.Text?.Trim() ?? string.Empty;
            if (!string.IsNullOrWhiteSpace(customId))
            {
                _config.GoogleOAuthClientId = customId;
                CompanionConfigStore.Save(_config);
            }
            OnGoogleSignInClick(sender, e);
        }

        // =================================================================
        // HOME & ASSISTANT INTERACTIONS
        // =================================================================

        private void OnQuickCardDevicesClick(object sender, MouseButtonEventArgs e) =>
            _ = ExecutePromptAsync("check battery on all phones");

        private void OnQuickCardWakeClick(object sender, MouseButtonEventArgs e) =>
            _ = ExecutePromptAsync("wake all phones");

        private void OnQuickCardStudioClick(object sender, MouseButtonEventArgs e) =>
            SwitchPage("Studio");

        private void OnQuickCardPcStatusClick(object sender, MouseButtonEventArgs e) =>
            _ = ExecutePromptAsync("pc status");

        private async void OnHomeInputKeyDown(object sender, System.Windows.Input.KeyEventArgs e)
        {
            if (e.Key == Key.Enter)
            {
                e.Handled = true;
                var cmd = InputHomePrompt.Text.Trim();
                InputHomePrompt.Text = string.Empty;
                await ExecutePromptAsync(cmd);
            }
        }

        private async void OnHomeRunClick(object sender, RoutedEventArgs e)
        {
            var cmd = InputHomePrompt.Text.Trim();
            InputHomePrompt.Text = string.Empty;
            await ExecutePromptAsync(cmd);
        }

        private async void OnAssistantInputKeyDown(object sender, System.Windows.Input.KeyEventArgs e)
        {
            if (e.Key == Key.Enter)
            {
                e.Handled = true;
                var cmd = InputAssistantPrompt.Text.Trim();
                InputAssistantPrompt.Text = string.Empty;
                await ExecutePromptAsync(cmd);
            }
        }

        private async void OnAssistantRunClick(object sender, RoutedEventArgs e)
        {
            var cmd = InputAssistantPrompt.Text.Trim();
            InputAssistantPrompt.Text = string.Empty;
            await ExecutePromptAsync(cmd);
        }

        private void OnChipBatteryAllClick(object sender, RoutedEventArgs e) =>
            _ = ExecutePromptAsync("check battery on all phones");

        private void OnChipWakeAllClick(object sender, RoutedEventArgs e) =>
            _ = ExecutePromptAsync("wake all phones");

        private void OnChipPcDiagClick(object sender, RoutedEventArgs e) =>
            _ = ExecutePromptAsync("pc status");

        private void OnChipOpenSteamClick(object sender, RoutedEventArgs e) =>
            _ = ExecutePromptAsync("open steam");

        private void OnTakeoverDesktopClick(object sender, RoutedEventArgs e)
        {
            WindowsDesktopOperator.StartTakeoverHold("You took manual desktop control — click Done · Resume SWIFT when ready.");
            ShowNotificationBanner("Desktop automation paused under manual Takeover Hold.");
        }

        private void OnReleaseDesktopHoldClick(object sender, RoutedEventArgs e)
        {
            WindowsDesktopOperator.ReleaseHold();
            ShowNotificationBanner("Manual Hold finished — SWIFT desktop automation resumed.");
        }

        private async void OnApproveTier3Click(object sender, RoutedEventArgs e)
        {
            var approval = _pendingApproval;
            _pendingApproval = null;
            PanelTier3Approval.Visibility = Visibility.Collapsed;
            if (approval == null) return;

            WindowsSentinelGate.GrantOnce(approval.OriginalCommand, "*");
            var outcome = await approval.ExecuteAsync();
            WindowsSentinelGate.RecordAudit(approval.OriginalCommand, approval.ActionSummary, WindowsSentinelRisk.Critical, WindowsSentinelDecision.Allow, outcome);
            AppendChatMessage(new ChatMessageEntry
            {
                Sender = "swift",
                SourceLabel = "Approved Tier-3 Action",
                Text = outcome
            });
            _assistant.SpeakIfEnabled(outcome);
        }

        private void OnCancelTier3Click(object sender, RoutedEventArgs e)
        {
            var cancelled = _pendingApproval;
            _pendingApproval = null;
            PanelTier3Approval.Visibility = Visibility.Collapsed;
            if (cancelled != null)
            {
                WindowsSentinelGate.RecordAudit(cancelled.OriginalCommand, cancelled.ActionSummary, WindowsSentinelRisk.Critical, WindowsSentinelDecision.Deny, "Cancelled by user.");
            }
            AppendChatMessage(new ChatMessageEntry
            {
                Sender = "swift",
                SourceLabel = "Cancelled",
                Text = "Sensitive action cancelled before execution."
            });
        }

        // =================================================================
        // MY SWIFT DEVICES & MULTI-PHONE HANDLERS
        // =================================================================

        private void OnRenameCurrentPcClick(object sender, RoutedEventArgs e)
        {
            _renamingCurrentPc = true;
            _renamingDeviceId = _config.DeviceId;
            TxtRenameModalTitle.Text = "Rename This Windows PC";
            InputRenameModal.Text = TxtCurrentPcName.Text;
            RenameModalOverlay.Visibility = Visibility.Visible;
            InputRenameModal.Focus();
            InputRenameModal.SelectAll();
        }

        private async void OnRefreshPhonesClick(object sender, RoutedEventArgs e)
        {
            if (_firestoreClient.IsSignedIn)
            {
                var cloud = await _firestoreClient.FetchAccountDevicesAsync(_config);
                _multiPhone.MergeAccountDevices(cloud);
            }
            await _multiPhone.RefreshAllPhonesAsync();
            ShowNotificationBanner("Refreshed telemetry across all synced devices.");
        }

        private async void OnDeviceToggleConnectClick(object sender, RoutedEventArgs e)
        {
            if (sender is FrameworkElement fe && fe.Tag is string deviceId)
            {
                var target = _multiPhone.GetPhonesSnapshot().FirstOrDefault(p => p.DeviceId == deviceId);
                if (target == null) return;

                if (target.IsOnline || target.IsCloudOnline)
                {
                    _multiPhone.DisconnectDevice(deviceId);
                    ShowNotificationBanner($"Disconnected {target.DisplayLabel}.");
                }
                else
                {
                    var res = await _multiPhone.ConnectDeviceAsync(deviceId);
                    ShowNotificationBanner(res.Message);
                }
            }
        }

        private void OnDeviceRenameClick(object sender, RoutedEventArgs e)
        {
            if (sender is FrameworkElement fe && fe.Tag is string deviceId)
            {
                var target = _multiPhone.GetPhonesSnapshot().FirstOrDefault(p => p.DeviceId == deviceId);
                if (target == null) return;
                _renamingCurrentPc = false;
                _renamingDeviceId = deviceId;
                TxtRenameModalTitle.Text = $"Rename {target.DisplayLabel}";
                InputRenameModal.Text = target.DisplayLabel;
                RenameModalOverlay.Visibility = Visibility.Visible;
                InputRenameModal.Focus();
                InputRenameModal.SelectAll();
            }
        }

        private void OnDeviceDetailsClick(object sender, RoutedEventArgs e)
        {
            if (sender is FrameworkElement fe && fe.Tag is string deviceId)
            {
                var d = _multiPhone.GetPhonesSnapshot().FirstOrDefault(p => p.DeviceId == deviceId);
                if (d == null) return;
                TxtDetailsModalTitle.Text = $"{d.DisplayLabel} ({d.Platform.ToUpperInvariant()})";
                TxtDetailsModalBody.Text =
                    $"Device ID: {d.DeviceId}\n" +
                    $"Model Name: {d.DeviceName}\n" +
                    $"OS: {(string.IsNullOrWhiteSpace(d.OsVersion) ? "Android" : d.OsVersion)}\n" +
                    $"Status: {d.SemanticStateText}\n" +
                    $"LAN Endpoint: {(string.IsNullOrWhiteSpace(d.IpAddress) ? "Cloud Relay Only" : $"{d.IpAddress}:{d.Port}")}\n" +
                    $"Battery: {(d.BatteryPercent >= 0 ? $"{d.BatteryPercent}%{(d.IsCharging ? " (Charging)" : "")}" : "Unknown")}\n" +
                    $"Last Active: {d.LastActiveText}\n" +
                    $"Permissions: {(string.IsNullOrWhiteSpace(d.PermissionsSummary) ? "Standard SWIFT agent" : d.PermissionsSummary)}\n" +
                    $"Last Result: {d.LastCommandStatus}";
                DetailsModalOverlay.Visibility = Visibility.Visible;
                SwiftMotion.AnimatePopIn(DetailsModalOverlay);
            }
        }

        private async void OnDeviceRevokeToggleClick(object sender, RoutedEventArgs e)
        {
            if (sender is FrameworkElement fe && fe.Tag is string deviceId)
            {
                var target = _multiPhone.GetPhonesSnapshot().FirstOrDefault(p => p.DeviceId == deviceId);
                if (target == null) return;
                var nextRevoke = !target.IsRevoked;
                await _multiPhone.RevokeDeviceAsync(deviceId, nextRevoke);
                ShowNotificationBanner(nextRevoke
                    ? $"Revoked access for {target.DisplayLabel}."
                    : $"Restored access for {target.DisplayLabel}.");
            }
        }

        private void OnPhoneRowRemoveClick(object sender, RoutedEventArgs e)
        {
            if (sender is FrameworkElement fe && fe.Tag is string deviceId)
            {
                _multiPhone.RemovePhone(deviceId);
                ShowNotificationBanner("Removed device from synced fleet.");
            }
        }

        private async void OnPhoneRowWakeClick(object sender, RoutedEventArgs e)
        {
            if (sender is FrameworkElement fe && fe.Tag is string deviceId)
            {
                var summary = await _multiPhone.SendCommandToPhonesAsync(deviceId, "wake_screen", "PC Quick Wake");
                ShowNotificationBanner(summary.ToReadableReport());
            }
        }

        private async void OnPhoneRowBatteryClick(object sender, RoutedEventArgs e)
        {
            if (sender is FrameworkElement fe && fe.Tag is string deviceId)
            {
                var summary = await _multiPhone.SendCommandToPhonesAsync(deviceId, "battery", "");
                ShowNotificationBanner(summary.ToReadableReport());
            }
        }

        private async void OnPhoneRowScreenshotClick(object sender, RoutedEventArgs e)
        {
            if (sender is FrameworkElement fe && fe.Tag is string deviceId)
            {
                var res = await _multiPhone.FetchScreenshotAsync(deviceId);
                if (res.Ok && res.ImageBytes != null)
                {
                    DisplayImagePreview(res.ImageBytes, deviceId);
                    SwitchPage("Studio");
                }
                ShowNotificationBanner(res.Message);
            }
        }

        private async void OnPushFileToSingleDeviceClick(object sender, RoutedEventArgs e)
        {
            if (sender is FrameworkElement fe && fe.Tag is string deviceId)
            {
                await PickAndPushFileAsync(deviceId);
            }
        }

        private async void OnLaunchAppOnTargetsClick(object sender, RoutedEventArgs e)
        {
            var selector = InputTargetSelector.Text?.Trim();
            var app = InputRemoteAppName.Text?.Trim();
            if (string.IsNullOrWhiteSpace(app)) return;
            var summary = await _multiPhone.SendCommandToPhonesAsync(selector, "open_app", app);
            ShowNotificationBanner(summary.ToReadableReport());
        }

        private async void OnMuteAllPhonesClick(object sender, RoutedEventArgs e)
        {
            var summary = await _multiPhone.SendCommandToPhonesAsync("all phones", "mute", "");
            ShowNotificationBanner(summary.ToReadableReport());
        }

        private async void OnPushFileToPhonesClick(object sender, RoutedEventArgs e)
        {
            await PickAndPushFileAsync(InputTargetSelector.Text?.Trim());
        }

        private async Task PickAndPushFileAsync(string? selector)
        {
            var dlg = new Microsoft.Win32.OpenFileDialog
            {
                Title = "Select file to push to Android device(s) (SHA-256 Verified)"
            };
            if (dlg.ShowDialog() == true)
            {
                var summary = await _multiPhone.SendFileToPhonesAsync(selector, dlg.FileName);
                ShowNotificationBanner(summary.ToReadableReport());
            }
        }

        private void OnOpenDownloadsClick(object sender, RoutedEventArgs e)
        {
            try
            {
                Process.Start(new ProcessStartInfo
                {
                    FileName = _bridge.DownloadDirectory,
                    UseShellExecute = true
                });
            }
            catch (Exception ex)
            {
                ShowNotificationBanner($"Unable to open SWIFT_Received: {ex.Message}");
            }
        }

        // =================================================================
        // STUDIO & WALLPAPER HANDLERS
        // =================================================================

        private void OnVisualizerThemeChanged(object sender, SelectionChangedEventArgs e)
        {
            if (!_isUiReady) return;
            _config.VisualizerTheme = ComboVisualizerTheme.SelectedIndex switch
            {
                0 => VisualizerThemePreset.OrangeHolographic,
                1 => VisualizerThemePreset.CyanPulse,
                2 => VisualizerThemePreset.EmeraldCore,
                _ => VisualizerThemePreset.VioletArc
            };
            MainVisualizer.ThemePreset = _config.VisualizerTheme;
            CompanionConfigStore.Save(_config);
            _floatingHud?.SyncState(MainVisualizer.VisualState, _config.VisualizerTheme, $"SWIFT HUD · {TxtConnectivityBadge.Text}");
        }

        private void OnToggleScreenPreviewClick(object sender, RoutedEventArgs e)
        {
            if (!_config.AllowScreenStream)
            {
                ShowNotificationBanner("Enable 'Allow Screen Capture' in Profile before starting live preview.");
                return;
            }
            if (_screenStreamer.IsCapturing)
            {
                _screenStreamer.Stop();
                BtnScreenPreview.Content = "Start Local PC Preview";
                TxtPreviewOverlay.Visibility = Visibility.Visible;
            }
            else
            {
                _screenStreamer.Start(fps: 6);
                BtnScreenPreview.Content = "Stop PC Preview";
            }
        }

        private void OnPresetCyanClick(object sender, RoutedEventArgs e) =>
            ApplyWallpaperPreset(WallpaperPreset.JarvisCyberHorizon);

        private void OnPresetAmberClick(object sender, RoutedEventArgs e) =>
            ApplyWallpaperPreset(WallpaperPreset.UltronAmberGrid);

        private void OnPresetEmeraldClick(object sender, RoutedEventArgs e) =>
            ApplyWallpaperPreset(WallpaperPreset.EmeraldOrbital);

        private void OnPresetVioletClick(object sender, RoutedEventArgs e) =>
            ApplyWallpaperPreset(WallpaperPreset.MidnightVioletCore);

        private void ApplyWallpaperPreset(WallpaperPreset preset)
        {
            var res = _wallpaperService.ApplyPreset(preset);
            ShowNotificationBanner(res.Message);
        }

        private void OnBrowseWallpaperClick(object sender, RoutedEventArgs e)
        {
            var dlg = new Microsoft.Win32.OpenFileDialog
            {
                Title = "Select Desktop Wallpaper Image",
                Filter = "Images (*.png;*.jpg;*.jpeg;*.bmp)|*.png;*.jpg;*.jpeg;*.bmp"
            };
            if (dlg.ShowDialog() == true)
            {
                var res = _wallpaperService.ApplyWallpaperFile(dlg.FileName);
                ShowNotificationBanner(res.Message);
            }
        }

        private void OnRestoreWallpaperClick(object sender, RoutedEventArgs e)
        {
            var res = _wallpaperService.RestoreOriginalWallpaper();
            ShowNotificationBanner(res.Message);
        }

        // =================================================================
        // PROFILE, PERMISSIONS, VAULT & DIAGNOSTICS HANDLERS
        // =================================================================

        private void OnPermChanged(object sender, RoutedEventArgs e)
        {
            if (!_isUiReady) return;
            _config.AllowRemoteControl = ChkRemoteControl.IsChecked == true;
            _config.AllowFileTransfer = ChkFileTransfer.IsChecked == true;
            _config.AllowScreenStream = ChkScreenStream.IsChecked == true;
            CompanionConfigStore.Save(_config);
            TxtCurrentPcPermissions.Text =
                $"{(_config.AllowRemoteControl ? "Remote Control ✓" : "Remote Control Off")} · " +
                $"{(_config.AllowFileTransfer ? "File Transfer ✓" : "File Transfer Off")} · " +
                $"{(_config.AllowScreenStream ? "Screen Stream ✓" : "Screen Stream Off")}";
            if (_firestoreClient.IsSignedIn)
            {
                _ = _firestoreClient.RegisterOrHeartbeatPcDeviceAsync(
                    _config,
                    LanBridgeServer.ResolveLocalLanIp(),
                    _bridge.BoundPort,
                    _multiPhone.GetAndroidPhonesSnapshot().Count);
            }
        }

        private void OnVoiceFeedbackChanged(object sender, RoutedEventArgs e)
        {
            if (!_isUiReady) return;
            _config.VoiceFeedbackEnabled = ChkVoiceFeedback.IsChecked == true;
            CompanionConfigStore.Save(_config);
            RefreshPowerPillVisual();
        }

        private void OnSaveVaultSecretClick(object sender, RoutedEventArgs e)
        {
            var keyName = (ComboVaultProvider.SelectedItem as ComboBoxItem)?.Content?.ToString() ?? "GEMINI_API_KEY";
            var secret = InputVaultSecret.Password;
            _secretStore.SetSecret(keyName, secret);
            InputVaultSecret.Password = string.Empty;
            RefreshVaultKeysLabel();
            ShowNotificationBanner(string.IsNullOrWhiteSpace(secret)
                ? $"Cleared encrypted DPAPI key '{keyName}'."
                : $"Encrypted '{keyName}' safely via Windows DPAPI.");
        }

        private void OnGeneratePairingCodeClick(object sender, RoutedEventArgs e)
        {
            var code = _bridge.GenerateNewSixDigitCode();
            TxtPairingCode.Text = $"Manual Fallback Code: {code} (valid 5m)";
            ShowNotificationBanner($"Generated manual LAN fallback code: {code}");
        }

        private void OnRestartBridgeClick(object sender, RoutedEventArgs e)
        {
            _bridge.Stop();
            _bridge.Start();
            TxtLanAddress.Text = $"LAN Bridge: {LanBridgeServer.ResolveLocalLanIp()}:{_bridge.BoundPort} (0.0.0.0:{_bridge.BoundPort})";
            ShowNotificationBanner("Restarted socket-based LAN Bridge.");
        }

        private async void OnAddPhoneClick(object sender, RoutedEventArgs e)
        {
            var (cleanIp, cleanPort) = MultiPhoneManager.ParseHostAndPort(
                InputPhoneIp.Text,
                int.TryParse(InputPhonePort.Text?.Trim(), out var p) ? p : 57421);
            var alias = InputPhoneAlias.Text?.Trim();
            var res = await _multiPhone.PairOrUpdatePhoneAsync(cleanIp, cleanPort, alias);
            if (res.Ok)
            {
                InputPhoneIp.Text = string.Empty;
                InputPhoneAlias.Text = string.Empty;
            }
            ShowNotificationBanner(res.Message);
        }

        private void OnConnectHubRelayClick(object sender, RoutedEventArgs e)
        {
            var url = InputHubRelayUrl.Text?.Trim() ?? string.Empty;
            _config.HubRelayWsUrl = url;
            CompanionConfigStore.Save(_config);
            if (string.IsNullOrWhiteSpace(url))
            {
                _hubClient.Stop();
                ShowNotificationBanner("Cleared Hub Relay URL.");
                return;
            }
            _hubClient.Start(url, _config);
            ShowNotificationBanner("Connecting to SWIFT Hub Relay...");
        }

        private void OnDisconnectHubRelayClick(object sender, RoutedEventArgs e)
        {
            _config.HubRelayWsUrl = string.Empty;
            InputHubRelayUrl.Text = string.Empty;
            CompanionConfigStore.Save(_config);
            _hubClient.Stop();
            ShowNotificationBanner("Hub Relay disconnected.");
        }

        private void OnSteamBigPictureClick(object sender, RoutedEventArgs e) =>
            _ = ExecutePromptAsync("steam big picture");

        // =================================================================
        // MODALS & LIFECYCLE SHUTDOWN
        // =================================================================

        private void OnRenameModalKeyDown(object sender, System.Windows.Input.KeyEventArgs e)
        {
            if (e.Key == Key.Enter)
            {
                e.Handled = true;
                OnConfirmRenameModalClick(sender, e);
            }
            else if (e.Key == Key.Escape)
            {
                RenameModalOverlay.Visibility = Visibility.Collapsed;
            }
        }

        private void OnCloseRenameModalClick(object sender, RoutedEventArgs e)
        {
            RenameModalOverlay.Visibility = Visibility.Collapsed;
        }

        private async void OnConfirmRenameModalClick(object sender, RoutedEventArgs e)
        {
            var nextName = InputRenameModal.Text?.Trim() ?? string.Empty;
            RenameModalOverlay.Visibility = Visibility.Collapsed;
            if (string.IsNullOrWhiteSpace(nextName)) return;

            if (_renamingCurrentPc)
            {
                _config.AliasName = nextName;
                CompanionConfigStore.Save(_config);
                TxtCurrentPcName.Text = nextName;
                if (_firestoreClient.IsSignedIn)
                {
                    await _firestoreClient.RenameDeviceInCloudAsync(_config, _config.DeviceId, nextName);
                }
                ShowNotificationBanner($"Renamed this Windows PC to '{nextName}'.");
            }
            else if (!string.IsNullOrWhiteSpace(_renamingDeviceId))
            {
                _multiPhone.RenamePhoneAlias(_renamingDeviceId, nextName);
                ShowNotificationBanner($"Renamed device to '{nextName}'.");
            }
        }

        private void OnCloseDetailsModalClick(object sender, RoutedEventArgs e)
        {
            DetailsModalOverlay.Visibility = Visibility.Collapsed;
        }

        protected override void OnClosed(EventArgs e)
        {
            _cloudSyncTimer.Stop();
            if (_firestoreClient.IsSignedIn)
            {
                try
                {
                    Task.Run(() => _firestoreClient.MarkPcOfflineAsync(_config)).Wait(1200);
                }
                catch { }
            }
            _screenStreamer.Dispose();
            _floatingHud?.Close();
            _hubClient.Dispose();
            _bridge.Dispose();
            _multiPhone.Dispose();
            _assistant.Dispose();
            _firestoreClient.Dispose();
            _auth.Dispose();
            base.OnClosed(e);
        }
    }
}
