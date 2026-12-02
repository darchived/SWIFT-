using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Threading.Tasks;

namespace SwiftCompanion.Models
{
    public enum AssistantVisualState
    {
        Idle,
        Listening,
        Processing,
        Speaking,
        Error
    }

    public enum VisualizerThemePreset
    {
        OrangeHolographic,
        CyanPulse,
        EmeraldCore,
        VioletArc
    }

    public enum ConnectionPhase
    {
        SignedOut,
        SigningIn,
        Discovering,
        Connected,
        Reconnecting,
        Offline,
        Error
    }

    public enum SafetyTier
    {
        Tier1Safe,
        Tier2Reversible,
        Tier3ConfirmationRequired
    }

    public sealed class CompanionConfig
    {
        public string DeviceId { get; set; } = $"pc_{SanitizeId(Environment.MachineName)}";
        public string DeviceName { get; set; } = Environment.MachineName;
        public string AliasName { get; set; } = $"{Environment.MachineName} PC";
        public int LanPort { get; set; } = 57420;
        public string PairedUserId { get; set; } = string.Empty;
        public string PairedEmail { get; set; } = string.Empty;
        public string FirebaseProjectId { get; set; } = "gen-lang-client-0853499895";
        public string FirestoreDatabaseId { get; set; } = "ai-studio-android-swift-2009653f-8641-4331-ad23-1551e7f673ab";
        public string FirebaseWebApiKey { get; set; } = "AIzaSyBtanmcnBwHdZqLfhJ0ZBlxdcjHzU5l9MY";
        public string GoogleOAuthClientId { get; set; } = "207530468302-a5hr7mn2p2fuljnglj024ljk1o8daf4l.apps.googleusercontent.com";
        public bool IsDarkTheme { get; set; } = true;
        public bool AllowRemoteControl { get; set; } = true;
        public bool AllowFileTransfer { get; set; } = true;
        public bool AllowScreenStream { get; set; } = true;
        public VisualizerThemePreset VisualizerTheme { get; set; } = VisualizerThemePreset.CyanPulse;
        public bool VoiceFeedbackEnabled { get; set; } = true;
        public string HubRelayWsUrl { get; set; } = string.Empty;

        private static string SanitizeId(string raw)
        {
            var sb = new StringBuilder();
            foreach (var c in (raw ?? "winpc").ToLowerInvariant())
            {
                if (char.IsLetterOrDigit(c) || c == '_' || c == '-') sb.Append(c);
            }
            return sb.Length > 0 ? sb.ToString() : "winpc";
        }
    }

    public static class CompanionConfigStore
    {
        private static string ConfigPath
        {
            get
            {
                var dir = Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                    "SWIFTCompanion");
                Directory.CreateDirectory(dir);
                return Path.Combine(dir, "config.json");
            }
        }

        public static CompanionConfig Load()
        {
            try
            {
                if (File.Exists(ConfigPath))
                {
                    var loaded = JsonSerializer.Deserialize<CompanionConfig>(File.ReadAllText(ConfigPath));
                    if (loaded != null)
                    {
                        if (string.IsNullOrWhiteSpace(loaded.FirebaseProjectId))
                            loaded.FirebaseProjectId = "gen-lang-client-0853499895";
                        if (string.IsNullOrWhiteSpace(loaded.FirestoreDatabaseId))
                            loaded.FirestoreDatabaseId = "ai-studio-android-swift-2009653f-8641-4331-ad23-1551e7f673ab";
                        if (string.IsNullOrWhiteSpace(loaded.FirebaseWebApiKey))
                            loaded.FirebaseWebApiKey = "AIzaSyBtanmcnBwHdZqLfhJ0ZBlxdcjHzU5l9MY";
                        if (string.IsNullOrWhiteSpace(loaded.GoogleOAuthClientId))
                            loaded.GoogleOAuthClientId = "207530468302-a5hr7mn2p2fuljnglj024ljk1o8daf4l.apps.googleusercontent.com";
                        if (loaded.LanPort <= 0 || loaded.LanPort > 65535)
                            loaded.LanPort = 57420;
                        return loaded;
                    }
                }
            }
            catch
            {
                // Return fresh defaults cleanly
            }
            return new CompanionConfig();
        }

        public static void Save(CompanionConfig config)
        {
            try
            {
                var json = JsonSerializer.Serialize(config, new JsonSerializerOptions { WriteIndented = true });
                File.WriteAllText(ConfigPath, json);
            }
            catch
            {
                // Ignore non-fatal disk write error
            }
        }
    }

    public sealed class GoogleAuthSession
    {
        public string Uid { get; set; } = string.Empty;
        public string Email { get; set; } = string.Empty;
        public string DisplayName { get; set; } = string.Empty;
        public string Username { get; set; } = string.Empty;
        public string IdToken { get; set; } = string.Empty;
        public string RefreshToken { get; set; } = string.Empty;
        public DateTime ExpiresAtUtc { get; set; } = DateTime.MinValue;

        [JsonIgnore]
        public bool IsValid => !string.IsNullOrWhiteSpace(Uid) && !string.IsNullOrWhiteSpace(IdToken);

        [JsonIgnore]
        public bool NeedsRefresh => string.IsNullOrWhiteSpace(IdToken) || DateTime.UtcNow.AddMinutes(4) >= ExpiresAtUtc;
    }

    public sealed class ChatMessageEntry
    {
        public string Id { get; set; } = Guid.NewGuid().ToString("N")[..8];
        public string Sender { get; set; } = "swift"; // "user" or "swift"
        public string Text { get; set; } = string.Empty;
        public string SourceLabel { get; set; } = string.Empty;
        public string TimestampText { get; set; } = DateTime.Now.ToString("HH:mm");
        public bool IsError { get; set; }
    }

    public sealed class CloudCommandItem
    {
        public string CommandId { get; set; } = string.Empty;
        public string TargetDeviceId { get; set; } = string.Empty;
        public string SourceDeviceId { get; set; } = string.Empty;
        public string Action { get; set; } = string.Empty;
        public string Arg { get; set; } = string.Empty;
        public string Status { get; set; } = "PENDING";
        public long ExpiresAtMs { get; set; }
        public string ResultMessage { get; set; } = string.Empty;
        public string ResultPayloadJson { get; set; } = string.Empty;
    }

    public sealed class PairRequestPayload
    {
        [JsonPropertyName("code")] public string Code { get; set; } = string.Empty;
        [JsonPropertyName("userId")] public string UserId { get; set; } = string.Empty;
        [JsonPropertyName("deviceId")] public string DeviceId { get; set; } = string.Empty;
        [JsonPropertyName("deviceName")] public string DeviceName { get; set; } = string.Empty;
        [JsonPropertyName("aliasName")] public string AliasName { get; set; } = string.Empty;
        [JsonPropertyName("localIp")] public string LocalIp { get; set; } = string.Empty;
        [JsonPropertyName("phonePort")] public int PhonePort { get; set; } = 57421;
        [JsonPropertyName("batteryPercent")] public int BatteryPercent { get; set; } = -1;
        [JsonPropertyName("isScreenOn")] public bool IsScreenOn { get; set; } = true;
        [JsonPropertyName("isDeviceLocked")] public bool IsDeviceLocked { get; set; }
        [JsonPropertyName("platform")] public string Platform { get; set; } = "android";
        [JsonPropertyName("appVersion")] public string AppVersion { get; set; } = "3.4.0";
    }

    public sealed class RegisterPhonePayload
    {
        [JsonPropertyName("deviceId")] public string DeviceId { get; set; } = string.Empty;
        [JsonPropertyName("deviceName")] public string DeviceName { get; set; } = string.Empty;
        [JsonPropertyName("aliasName")] public string AliasName { get; set; } = string.Empty;
        [JsonPropertyName("ip")] public string IpAddress { get; set; } = string.Empty;
        [JsonPropertyName("port")] public int Port { get; set; } = 57421;
    }

    public sealed class CommandRequestPayload
    {
        [JsonPropertyName("action")] public string Action { get; set; } = string.Empty;
        [JsonPropertyName("arg")] public string Arg { get; set; } = string.Empty;
        [JsonPropertyName("timestamp")] public long Timestamp { get; set; }
    }

    public sealed class ReceivedFileEntry
    {
        public string TransferId { get; set; } = string.Empty;
        public string FileName { get; set; } = string.Empty;
        public string SavedPath { get; set; } = string.Empty;
        public long SizeBytes { get; set; }
        public bool Sha256Verified { get; set; }
        public DateTime ReceivedAt { get; set; } = DateTime.Now;
    }

    public sealed class CompanionLogEntry
    {
        public string Timestamp { get; set; } = DateTime.Now.ToString("HH:mm:ss");
        public string Category { get; set; } = "INFO";
        public string Message { get; set; } = string.Empty;
    }

    public sealed class PairedPhoneDevice
    {
        public int SlotIndex { get; set; } = 1;
        public string DeviceId { get; set; } = string.Empty;
        public string DeviceName { get; set; } = string.Empty;
        public string AliasName { get; set; } = string.Empty;
        public string Platform { get; set; } = "android";
        public string OsVersion { get; set; } = string.Empty;
        public string IpAddress { get; set; } = string.Empty;
        public int Port { get; set; } = 57421;
        public string AppVersion { get; set; } = "3.4.0";
        public int BatteryPercent { get; set; } = -1;
        public bool IsCharging { get; set; }
        public bool IsScreenOn { get; set; } = true;
        public bool IsDeviceLocked { get; set; }
        public bool IsKeyguardSecure { get; set; }
        public int PendingUnlockTasks { get; set; }
        public bool AccessibilityEnabled { get; set; }
        public bool NotificationAccessEnabled { get; set; }
        public string CapabilitiesCsv { get; set; } = string.Empty;
        public string PermissionsSummary { get; set; } = string.Empty;
        public bool IsOnline { get; set; }
        public bool IsCloudOnline { get; set; }
        public bool IsRevoked { get; set; }
        public bool IsDisconnected { get; set; }
        public bool AccountSynced { get; set; }
        public string TransportLabel { get; set; } = "Offline";
        public long LatencyMs { get; set; }
        public DateTime LastSeenUtc { get; set; } = DateTime.UtcNow;
        public string LastCommandStatus { get; set; } = "Ready";

        [JsonIgnore]
        public string DisplayLabel =>
            !string.IsNullOrWhiteSpace(AliasName) ? AliasName :
            !string.IsNullOrWhiteSpace(DeviceName) ? DeviceName :
            $"Device {SlotIndex}";

        [JsonIgnore]
        public string SemanticStateText =>
            IsRevoked ? "Revoked" :
            IsDisconnected ? "Disconnected" :
            IsOnline ? TransportLabel :
            IsCloudOnline ? "Cloud Relay Ready" :
            "Offline";

        [JsonIgnore]
        public string ActionConnectButtonText => IsOnline || IsCloudOnline ? "Disconnect" : "Connect";

        [JsonIgnore]
        public string ActionRevokeButtonText => IsRevoked ? "Restore" : "Revoke";

        [JsonIgnore]
        public string LastActiveText
        {
            get
            {
                if (LastSeenUtc == DateTime.MinValue) return "Never";
                var span = DateTime.UtcNow - LastSeenUtc;
                if (span.TotalSeconds < 60) return "Just now";
                if (span.TotalMinutes < 60) return $"{(int)span.TotalMinutes}m ago";
                if (span.TotalHours < 24) return $"{(int)span.TotalHours}h ago";
                return $"{(int)span.TotalDays}d ago";
            }
        }

        [JsonIgnore]
        public string StatusSummary
        {
            get
            {
                var batText = BatteryPercent >= 0 ? $"Bat {BatteryPercent}%{(IsCharging ? "+" : "")}" : "Battery --";
                var lockText = IsRevoked
                    ? "Access Revoked"
                    : IsDisconnected
                        ? "Manually Disconnected"
                        : (!IsOnline && !IsCloudOnline)
                            ? "Offline"
                            : (IsDeviceLocked ? "Locked" : "Unlocked");
                var queueText = PendingUnlockTasks > 0 ? $" · {PendingUnlockTasks} queued" : string.Empty;
                var osText = string.IsNullOrWhiteSpace(OsVersion) ? "Android" : OsVersion;
                return $"{SemanticStateText} · {osText} · {batText} · {lockText} · Active {LastActiveText}{queueText}";
            }
        }
    }

    public sealed class PhoneStatusResponseDto
    {
        [JsonPropertyName("ok")] public bool Ok { get; set; }
        [JsonPropertyName("deviceId")] public string DeviceId { get; set; } = string.Empty;
        [JsonPropertyName("deviceName")] public string DeviceName { get; set; } = string.Empty;
        [JsonPropertyName("aliasName")] public string AliasName { get; set; } = string.Empty;
        [JsonPropertyName("appVersion")] public string AppVersion { get; set; } = string.Empty;
        [JsonPropertyName("phonePort")] public int PhonePort { get; set; } = 57421;
        [JsonPropertyName("batteryPercent")] public int BatteryPercent { get; set; } = -1;
        [JsonPropertyName("isCharging")] public bool IsCharging { get; set; }
        [JsonPropertyName("isScreenOn")] public bool IsScreenOn { get; set; }
        [JsonPropertyName("isDeviceLocked")] public bool IsDeviceLocked { get; set; }
        [JsonPropertyName("isKeyguardSecure")] public bool IsKeyguardSecure { get; set; }
        [JsonPropertyName("pendingUnlockTasks")] public int PendingUnlockTasks { get; set; }
        [JsonPropertyName("accessibilityEnabled")] public bool AccessibilityEnabled { get; set; }
        [JsonPropertyName("notificationAccessEnabled")] public bool NotificationAccessEnabled { get; set; }
        [JsonPropertyName("capabilitiesCsv")] public string CapabilitiesCsv { get; set; } = string.Empty;
    }

    public sealed class PhoneCommandResponseDto
    {
        [JsonPropertyName("ok")] public bool Ok { get; set; }
        [JsonPropertyName("locked")] public bool Locked { get; set; }
        [JsonPropertyName("requiresUnlock")] public bool RequiresUnlock { get; set; }
        [JsonPropertyName("queuedForResume")] public bool QueuedForResume { get; set; }
        [JsonPropertyName("message")] public string Message { get; set; } = string.Empty;
        [JsonPropertyName("imageBase64")] public string ImageBase64 { get; set; } = string.Empty;
        [JsonPropertyName("savedPath")] public string SavedPath { get; set; } = string.Empty;
    }

    public sealed class PhoneCommandOutcome
    {
        public string DeviceId { get; set; } = string.Empty;
        public string DeviceLabel { get; set; } = string.Empty;
        public bool Ok { get; set; }
        public bool IsLocked { get; set; }
        public bool QueuedForResume { get; set; }
        public bool IsOffline { get; set; }
        public string Message { get; set; } = string.Empty;
        public string ImageBase64 { get; set; } = string.Empty;
    }

    public sealed class MultiPhoneDispatchSummary
    {
        public string Action { get; set; } = string.Empty;
        public int TotalTargeted { get; set; }
        public int SucceededCount { get; set; }
        public int LockedCount { get; set; }
        public int FailedCount { get; set; }
        public List<PhoneCommandOutcome> Outcomes { get; set; } = new();

        public string ToReadableReport()
        {
            if (Outcomes.Count == 0) return "No matching paired Android phones found.";
            var sb = new StringBuilder();
            sb.Append($"Multi-Phone '{Action}': {SucceededCount}/{TotalTargeted} succeeded");
            if (LockedCount > 0) sb.Append($", {LockedCount} locked (woke screen & queued)");
            if (FailedCount > 0) sb.Append($", {FailedCount} offline/failed");
            sb.AppendLine(".");
            for (int i = 0; i < Outcomes.Count; i++)
            {
                var o = Outcomes[i];
                var badge = o.Ok ? "OK" : (o.IsLocked ? "LOCKED" : (o.IsOffline ? "OFFLINE" : "ERR"));
                sb.AppendLine($"{i + 1}. [{badge} | {o.DeviceLabel}] {o.Message}");
            }
            return sb.ToString().TrimEnd();
        }
    }

    public sealed class PendingTier3Approval
    {
        public string Id { get; set; } = Guid.NewGuid().ToString("N")[..8];
        public string OriginalCommand { get; set; } = string.Empty;
        public string ActionSummary { get; set; } = string.Empty;
        public string SafetyReason { get; set; } = string.Empty;
        public Func<Task<string>> ExecuteAsync { get; set; } = () => Task.FromResult("Cancelled");
    }

    public sealed class LocalCommandResult
    {
        public bool Handled { get; set; }
        public bool Succeeded { get; set; }
        public string ResponseText { get; set; } = string.Empty;
        public AssistantVisualState VisualStateHint { get; set; } = AssistantVisualState.Idle;
        public PendingTier3Approval? PendingApproval { get; set; }
        public byte[]? CapturedPhoneImageBytes { get; set; }
    }
}
