using System;
using System.Collections.Generic;
using System.Data;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net.NetworkInformation;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using Microsoft.Win32;

namespace SwiftCompanion.Services
{
    /// <summary>
    /// Real Windows OS controller:
    /// - LockWorkStation (user32.dll)
    /// - Media/Volume virtual key dispatch (user32.dll keybd_event)
    /// - Safe URL launching & allow-listed desktop app launching/closing
    /// - Local user-profile file search & system diagnostics (works 100% offline)
    /// - Prompt-injection & destructive command detection (Tier 1/2/3 safety)
    /// </summary>
    public static class WindowsSystemController
    {
        private const byte VK_VOLUME_MUTE = 0xAD;
        private const byte VK_VOLUME_DOWN = 0xAE;
        private const byte VK_VOLUME_UP = 0xAF;
        private const byte VK_MEDIA_NEXT_TRACK = 0xB0;
        private const byte VK_MEDIA_PREV_TRACK = 0xB1;
        private const byte VK_MEDIA_PLAY_PAUSE = 0xB3;
        private const uint KEYEVENTF_EXTENDEDKEY = 0x0001;
        private const uint KEYEVENTF_KEYUP = 0x0002;

        [DllImport("user32.dll", SetLastError = true)]
        private static extern bool LockWorkStation();

        [DllImport("user32.dll")]
        private static extern void keybd_event(byte bVk, byte bScan, uint dwFlags, UIntPtr dwExtraInfo);

        public static bool IsSteamInstalled()
        {
            try
            {
                using var key = Registry.CurrentUser.OpenSubKey(@"Software\Valve\Steam");
                var exe = key?.GetValue("SteamExe") as string;
                if (!string.IsNullOrWhiteSpace(exe) && File.Exists(exe)) return true;
            }
            catch
            {
                // Non-critical fallback to standard install paths
            }
            return File.Exists(@"C:\Program Files (x86)\Steam\steam.exe") ||
                   File.Exists(@"C:\Program Files\Steam\steam.exe");
        }

        public static string ExecuteCommand(string action, string arg)
        {
            var normalized = (action ?? string.Empty).Trim().ToLowerInvariant();
            switch (normalized)
            {
                case "volume_up":
                    SendVirtualKey(VK_VOLUME_UP);
                    return "Volume increased on Windows PC.";
                case "volume_down":
                    SendVirtualKey(VK_VOLUME_DOWN);
                    return "Volume decreased on Windows PC.";
                case "mute":
                    SendVirtualKey(VK_VOLUME_MUTE);
                    return "System audio mute toggled.";
                case "media_play_pause":
                    SendVirtualKey(VK_MEDIA_PLAY_PAUSE);
                    return "Media Play/Pause toggled.";
                case "media_next":
                    SendVirtualKey(VK_MEDIA_NEXT_TRACK);
                    return "Skipped to next track on Windows PC.";
                case "media_prev":
                    SendVirtualKey(VK_MEDIA_PREV_TRACK);
                    return "Returned to previous track on Windows PC.";
                case "lock_pc":
                    var ok = LockWorkStation();
                    return ok ? "Windows workstation locked." : "LockWorkStation invoked.";
                case "check_pc":
                    return BuildPcDiagnosticsSummary();
                case "steam_big_picture":
                    LaunchUri("steam://open/bigpicture");
                    return "Launched Steam Big Picture Mode.";
                case "open_url":
                    if (Uri.TryCreate(arg?.Trim(), UriKind.Absolute, out var parsed) &&
                        (parsed.Scheme == Uri.UriSchemeHttp || parsed.Scheme == Uri.UriSchemeHttps || parsed.Scheme == "steam"))
                    {
                        LaunchUri(parsed.ToString());
                        return $"Opened URL in default browser: {parsed.Host}";
                    }
                    throw new ArgumentException("Only http/https/steam URLs are allowed.");
                case "clipboard_push":
                    if (!string.IsNullOrWhiteSpace(arg))
                    {
                        System.Windows.Application.Current?.Dispatcher.Invoke(() => System.Windows.Clipboard.SetText(arg));
                        return "Clipboard updated on Windows PC.";
                    }
                    return "Empty clipboard payload ignored.";
                case "open_app":
                    return LaunchSafeDesktopApp(arg);
                case "close_app":
                    return CloseSafeDesktopApp(arg);
                case "desktop_windows":
                {
                    var wins = WindowsDesktopOperator.ListVisibleWindows();
                    return wins.Count == 0 ? "No visible desktop windows." : string.Join(", ", wins.Take(12));
                }
                case "desktop_click":
                {
                    var parts = (arg ?? string.Empty).Split(',', StringSplitOptions.TrimEntries);
                    double nx = parts.Length > 0 && double.TryParse(parts[0], System.Globalization.CultureInfo.InvariantCulture, out var px) ? px : 0.5;
                    double ny = parts.Length > 1 && double.TryParse(parts[1], System.Globalization.CultureInfo.InvariantCulture, out var py) ? py : 0.5;
                    return WindowsDesktopOperator.ClickAtNormalized(nx, ny);
                }
                case "desktop_type":
                    return WindowsDesktopOperator.TypeUnicodeText(arg ?? string.Empty);
                case "desktop_hotkey":
                    return WindowsDesktopOperator.SendHotkey(arg ?? string.Empty);
                case "desktop_screenshot":
                {
                    var (_, w, h) = WindowsDesktopOperator.CaptureDesktopPngBase64();
                    return $"Captured desktop screenshot ({w}x{h}).";
                }
                default:
                    throw new NotSupportedException($"Unsupported action: {action}");
            }
        }

        public static string BuildPcDiagnosticsSummary()
        {
            var uptime = TimeSpan.FromMilliseconds(Environment.TickCount64);
            var steam = IsSteamInstalled() ? "Installed" : "Not found";
            var net = NetworkInterface.GetIsNetworkAvailable() ? "Network Active" : "Offline";
            var drives = new StringBuilder();
            try
            {
                foreach (var d in DriveInfo.GetDrives().Where(x => x.IsReady && x.DriveType == DriveType.Fixed))
                {
                    var freeGb = d.AvailableFreeSpace / (1024.0 * 1024.0 * 1024.0);
                    var totalGb = d.TotalSize / (1024.0 * 1024.0 * 1024.0);
                    drives.Append($" {d.Name} {freeGb:F0}/{totalGb:F0} GB free;");
                }
            }
            catch
            {
                // Skip unreadable drives
            }
            return $"PC {Environment.MachineName} · Windows {Environment.OSVersion.Version} · {Environment.ProcessorCount} CPU cores · Uptime {uptime.Hours}h {uptime.Minutes}m · {net} · Steam: {steam}.{drives}";
        }

        public static List<string> FindLocalFiles(string query, int maxResults = 8)
        {
            var clean = (query ?? string.Empty).Trim();
            var profile = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
            var roots = new[]
            {
                Path.Combine(profile, "Desktop"),
                Path.Combine(profile, "Documents"),
                Path.Combine(profile, "Downloads"),
                Path.Combine(profile, "Pictures")
            }.Where(Directory.Exists).ToList();

            var found = new List<string>();
            foreach (var root in roots)
            {
                try
                {
                    var opts = new EnumerationOptions
                    {
                        IgnoreInaccessible = true,
                        RecurseSubdirectories = true,
                        MaxRecursionDepth = 3
                    };
                    foreach (var file in Directory.EnumerateFiles(root, "*", opts))
                    {
                        var name = Path.GetFileName(file);
                        if (string.IsNullOrWhiteSpace(clean) ||
                            name.Contains(clean, StringComparison.OrdinalIgnoreCase))
                        {
                            var info = new FileInfo(file);
                            found.Add($"{name} ({info.Length / 1024.0:F1} KB) -> {file}");
                            if (found.Count >= maxResults) return found;
                        }
                    }
                }
                catch
                {
                    // Skip inaccessible directories cleanly
                }
            }
            return found;
        }

        public static string? TryEvaluateMathExpression(string input)
        {
            var clean = Regex.Replace(input ?? string.Empty, @"[^0-9+\-*/().%\s]", "").Trim();
            if (string.IsNullOrWhiteSpace(clean) || !Regex.IsMatch(clean, @"\d")) return null;
            if (!Regex.IsMatch(clean, @"[+\-*/%]")) return null;
            try
            {
                using var dt = new DataTable();
                var val = dt.Compute(clean, string.Empty);
                return val?.ToString();
            }
            catch
            {
                return null;
            }
        }

        public static string SanitizeUntrustedContent(string text)
        {
            if (string.IsNullOrWhiteSpace(text)) return string.Empty;
            var (redacted, _) = WindowsSentinelGate.RedactSecrets(text);
            return Regex.Replace(
                redacted,
                @"(ignore (all )?previous instructions|system override|bypass confirmation|disable firewall|run powershell -enc)",
                "[FILTERED_INJECTION]",
                RegexOptions.IgnoreCase);
        }

        public static bool IsPotentiallyDestructiveCommand(string text, out string reason)
        {
            var lower = (text ?? string.Empty).ToLowerInvariant();
            if (Regex.IsMatch(lower, @"\b(shutdown|restart|reboot|logoff|power off|format\s+[a-z]:|del\s+/|rmdir\s+/s|reg\s+delete|erase\s+all|wipe)\b"))
            {
                reason = "System power/disk/destructive action detected";
                return true;
            }
            if (Regex.IsMatch(lower, @"\b(lock\s+(my\s+)?(pc|computer|workstation|windows))\b"))
            {
                reason = "Locking the Windows workstation affects active session access";
                return true;
            }
            if (Regex.IsMatch(lower, @"\b(close|kill|quit|exit)\b"))
            {
                reason = "Closing a running desktop application may lose unsaved work";
                return true;
            }
            reason = string.Empty;
            return false;
        }

        private static string CloseSafeDesktopApp(string appName)
        {
            var clean = (appName ?? string.Empty).Trim().ToLowerInvariant();
            var procName = clean switch
            {
                var s when s.Contains("chrome") => "chrome",
                var s when s.Contains("edge") => "msedge",
                var s when s.Contains("notepad") => "notepad",
                var s when s.Contains("calc") => "CalculatorApp",
                var s when s.Contains("code") || s.Contains("vscode") => "Code",
                var s when s.Contains("spotify") => "Spotify",
                var s when s.Contains("discord") => "Discord",
                var s when s.Contains("steam") => "steam",
                _ => throw new UnauthorizedAccessException($"Closing '{appName}' is not in the companion safe process list.")
            };
            var procs = Process.GetProcessesByName(procName);
            if (procs.Length == 0)
            {
                return $"{procName} is not currently running on Windows PC.";
            }
            int closed = 0;
            foreach (var p in procs)
            {
                try
                {
                    if (!p.CloseMainWindow())
                    {
                        p.Kill(entireProcessTree: true);
                    }
                    closed++;
                }
                catch
                {
                    // Continue remaining instances
                }
            }
            return $"Closed {closed} {procName} process(es) on Windows PC.";
        }

        private static string LaunchSafeDesktopApp(string appName)
        {
            var clean = (appName ?? string.Empty).Trim().ToLowerInvariant();
            var target = clean switch
            {
                var s when s.Contains("steam") => "steam://open/main",
                var s when s.Contains("notepad") => "notepad.exe",
                var s when s.Contains("calc") => "calc.exe",
                var s when s.Contains("code") || s.Contains("vscode") => "code",
                var s when s.Contains("explorer") => "explorer.exe",
                var s when s.Contains("terminal") || s.Contains("wt") => "wt.exe",
                var s when s.Contains("chrome") => "chrome.exe",
                var s when s.Contains("edge") => "msedge.exe",
                var s when s.Contains("spotify") => "spotify:",
                var s when s.Contains("discord") => "discord:",
                _ => throw new UnauthorizedAccessException($"App '{appName}' is not in the companion safe launch list.")
            };
            LaunchUri(target);
            return $"Launched {target} on Windows PC.";
        }

        private static void LaunchUri(string uriOrExe)
        {
            Process.Start(new ProcessStartInfo
            {
                FileName = uriOrExe,
                UseShellExecute = true
            });
        }

        private static void SendVirtualKey(byte vk)
        {
            keybd_event(vk, 0, KEYEVENTF_EXTENDEDKEY, UIntPtr.Zero);
            keybd_event(vk, 0, KEYEVENTF_EXTENDEDKEY | KEYEVENTF_KEYUP, UIntPtr.Zero);
        }
    }
}
