using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using SwiftCompanion.Models;

namespace SwiftCompanion.Services
{
    /// <summary>
    /// Hybrid Multi-Device Manager for Windows PC Companion:
    /// - Merges account-synced Android phones & PCs from Firestore with fast LAN probes (port 57421)
    /// - Prevents ip:port:port duplication via ParseHostAndPort
    /// - Enforces per-device Disconnect and Revoke controls
    /// - Dispatches commands over LAN first with automatic Cloud Command Relay fallback for cross-network control
    /// </summary>
    public sealed class MultiPhoneManager : IDisposable
    {
        private readonly string _storagePath;
        private readonly HttpClient _http = new() { Timeout = TimeSpan.FromSeconds(2.8) };
        private readonly object _lock = new();
        private List<PairedPhoneDevice> _phones = new();
        private FirestoreSyncClient? _cloudClient;
        private CompanionConfig? _config;

        public event Action<IReadOnlyList<PairedPhoneDevice>>? PhonesUpdated;
        public event Action<string, string>? LogEmitted;

        public MultiPhoneManager(string? customDirectory = null)
        {
            var dir = customDirectory ?? Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "SWIFTCompanion");
            Directory.CreateDirectory(dir);
            _storagePath = Path.Combine(dir, "paired_phones.json");
            LoadFromDisk();
        }

        public void AttachCloudSync(FirestoreSyncClient cloudClient, CompanionConfig config)
        {
            _cloudClient = cloudClient;
            _config = config;
        }

        public static (string Host, int Port) ParseHostAndPort(string? rawInput, int fallbackPort = 57421)
        {
            var cleaned = (rawInput ?? string.Empty).Trim();
            if (cleaned.StartsWith("http://", StringComparison.OrdinalIgnoreCase)) cleaned = cleaned[7..];
            if (cleaned.StartsWith("https://", StringComparison.OrdinalIgnoreCase)) cleaned = cleaned[8..];
            var slash = cleaned.IndexOf('/');
            if (slash >= 0) cleaned = cleaned[..slash];
            cleaned = cleaned.Trim();

            var clampedFallback = Math.Clamp(fallbackPort, 1, 65535);
            if (string.IsNullOrWhiteSpace(cleaned)) return (string.Empty, clampedFallback);

            if (cleaned.StartsWith("["))
            {
                var close = cleaned.IndexOf(']');
                if (close > 1)
                {
                    var host = cleaned[1..close].Trim();
                    var tail = cleaned[(close + 1)..].TrimStart(':');
                    var seg = tail.Split(':')[0];
                    var port = int.TryParse(seg, out var p) && p is >= 1 and <= 65535 ? p : clampedFallback;
                    return (host, port);
                }
            }

            var parts = cleaned.Split(':', StringSplitOptions.RemoveEmptyEntries);
            if (parts.Length == 1) return (parts[0].Trim(), clampedFallback);

            var cleanHost = parts[0].Trim();
            foreach (var seg in parts.Skip(1))
            {
                if (int.TryParse(seg.Trim(), out var p) && p is >= 1 and <= 65535)
                {
                    return (cleanHost, p);
                }
            }
            return (cleanHost, clampedFallback);
        }

        public IReadOnlyList<PairedPhoneDevice> GetPhonesSnapshot()
        {
            lock (_lock)
            {
                return _phones.OrderBy(p => p.SlotIndex).ToList();
            }
        }

        public IReadOnlyList<PairedPhoneDevice> GetAndroidPhonesSnapshot()
        {
            lock (_lock)
            {
                return _phones
                    .Where(p => string.Equals(p.Platform, "android", StringComparison.OrdinalIgnoreCase))
                    .OrderBy(p => p.SlotIndex)
                    .ToList();
            }
        }

        public void MergeAccountDevices(IReadOnlyList<PairedPhoneDevice> cloudDevices)
        {
            lock (_lock)
            {
                foreach (var cloud in cloudDevices)
                {
                    var existing = _phones.FirstOrDefault(p =>
                        string.Equals(p.DeviceId, cloud.DeviceId, StringComparison.OrdinalIgnoreCase));
                    if (existing == null)
                    {
                        cloud.SlotIndex = _phones.Count == 0 ? 1 : _phones.Max(x => x.SlotIndex) + 1;
                        _phones.Add(cloud);
                    }
                    else
                    {
                        existing.DeviceName = string.IsNullOrWhiteSpace(cloud.DeviceName) ? existing.DeviceName : cloud.DeviceName;
                        if (!string.IsNullOrWhiteSpace(cloud.AliasName)) existing.AliasName = cloud.AliasName;
                        existing.Platform = cloud.Platform;
                        existing.OsVersion = cloud.OsVersion;
                        if (!string.IsNullOrWhiteSpace(cloud.IpAddress))
                        {
                            existing.IpAddress = cloud.IpAddress;
                            existing.Port = cloud.Port;
                        }
                        existing.BatteryPercent = cloud.BatteryPercent >= 0 ? cloud.BatteryPercent : existing.BatteryPercent;
                        existing.IsScreenOn = cloud.IsScreenOn;
                        existing.IsDeviceLocked = cloud.IsDeviceLocked;
                        existing.CapabilitiesCsv = cloud.CapabilitiesCsv;
                        existing.PermissionsSummary = cloud.PermissionsSummary;
                        existing.IsRevoked = cloud.IsRevoked;
                        existing.IsCloudOnline = cloud.IsCloudOnline && !existing.IsDisconnected && !cloud.IsRevoked;
                        existing.AccountSynced = true;
                        existing.LastSeenUtc = cloud.LastSeenUtc;
                        if (existing.IsRevoked)
                        {
                            existing.IsOnline = false;
                            existing.IsCloudOnline = false;
                            existing.TransportLabel = "Revoked";
                        }
                        else if (existing.IsDisconnected)
                        {
                            existing.IsOnline = false;
                            existing.IsCloudOnline = false;
                            existing.TransportLabel = "Disconnected";
                        }
                        else if (!existing.IsOnline && existing.IsCloudOnline)
                        {
                            existing.TransportLabel = "Connected · Cloud Relay";
                        }
                    }
                }
                SaveToDiskLocked();
            }
            PhonesUpdated?.Invoke(GetPhonesSnapshot());
        }

        public async Task<(bool Ok, string Message, PairedPhoneDevice? Phone)> PairOrUpdatePhoneAsync(
            string ipAddress,
            int port = 57421,
            string? aliasOverride = null)
        {
            var (cleanIp, cleanPort) = ParseHostAndPort(ipAddress, port);
            if (string.IsNullOrWhiteSpace(cleanIp))
            {
                return (false, "Enter the target LAN IP address.", null);
            }
            var sw = Stopwatch.StartNew();
            try
            {
                var url = $"http://{cleanIp}:{cleanPort}/swift/phone/status";
                var resp = await _http.GetAsync(url);
                var body = await resp.Content.ReadAsStringAsync();
                sw.Stop();
                if (!resp.IsSuccessStatusCode)
                {
                    return (false, $"Phone returned HTTP {(int)resp.StatusCode} at {cleanIp}:{cleanPort}", null);
                }

                var status = JsonSerializer.Deserialize<PhoneStatusResponseDto>(body);
                if (status == null || !status.Ok || string.IsNullOrWhiteSpace(status.DeviceId))
                {
                    return (false, $"Unexpected response from {cleanIp}:{cleanPort}: not a valid SWIFT Phone Agent.", null);
                }

                PairedPhoneDevice saved;
                lock (_lock)
                {
                    var existing = _phones.FirstOrDefault(p =>
                        string.Equals(p.DeviceId, status.DeviceId, StringComparison.OrdinalIgnoreCase) ||
                        (p.IpAddress == cleanIp && p.Port == cleanPort));

                    var slot = existing?.SlotIndex ?? (_phones.Count == 0 ? 1 : _phones.Max(p => p.SlotIndex) + 1);
                    var chosenAlias = !string.IsNullOrWhiteSpace(aliasOverride)
                        ? aliasOverride.Trim()
                        : (!string.IsNullOrWhiteSpace(existing?.AliasName)
                            ? existing!.AliasName
                            : (!string.IsNullOrWhiteSpace(status.AliasName) ? status.AliasName : $"Phone {slot}"));

                    saved = existing ?? new PairedPhoneDevice { SlotIndex = slot, DeviceId = status.DeviceId };
                    saved.DeviceId = status.DeviceId;
                    saved.DeviceName = status.DeviceName;
                    saved.AliasName = chosenAlias;
                    saved.Platform = "android";
                    saved.IpAddress = cleanIp;
                    saved.Port = cleanPort;
                    saved.AppVersion = status.AppVersion;
                    saved.BatteryPercent = status.BatteryPercent;
                    saved.IsCharging = status.IsCharging;
                    saved.IsScreenOn = status.IsScreenOn;
                    saved.IsDeviceLocked = status.IsDeviceLocked;
                    saved.IsKeyguardSecure = status.IsKeyguardSecure;
                    saved.PendingUnlockTasks = status.PendingUnlockTasks;
                    saved.AccessibilityEnabled = status.AccessibilityEnabled;
                    saved.NotificationAccessEnabled = status.NotificationAccessEnabled;
                    saved.CapabilitiesCsv = status.CapabilitiesCsv;
                    saved.IsOnline = true;
                    saved.IsDisconnected = false;
                    saved.TransportLabel = $"Connected · LAN ({sw.ElapsedMilliseconds}ms)";
                    saved.LatencyMs = sw.ElapsedMilliseconds;
                    saved.LastSeenUtc = DateTime.UtcNow;
                    saved.LastCommandStatus = "Connected";

                    if (existing == null) _phones.Add(saved);
                    SaveToDiskLocked();
                }

                LogEmitted?.Invoke("PHONE", $"Connected #{saved.SlotIndex} '{saved.DisplayLabel}' ({saved.IpAddress}:{saved.Port})");
                PhonesUpdated?.Invoke(GetPhonesSnapshot());
                return (true, $"Connected #{saved.SlotIndex} {saved.DisplayLabel} ({cleanIp}:{cleanPort})", saved);
            }
            catch (Exception ex)
            {
                return (false, $"Could not reach SWIFT Phone Agent at {cleanIp}:{cleanPort}: {ex.Message}", null);
            }
        }

        public void RegisterIncomingPhone(RegisterPhonePayload payload, string remoteIp)
        {
            var (cleanIp, cleanPort) = ParseHostAndPort(!string.IsNullOrWhiteSpace(payload.IpAddress) ? payload.IpAddress : remoteIp, payload.Port > 0 ? payload.Port : 57421);
            if (string.IsNullOrWhiteSpace(cleanIp) || string.IsNullOrWhiteSpace(payload.DeviceId)) return;

            lock (_lock)
            {
                var existing = _phones.FirstOrDefault(p => string.Equals(p.DeviceId, payload.DeviceId, StringComparison.OrdinalIgnoreCase));
                var slot = existing?.SlotIndex ?? (_phones.Count == 0 ? 1 : _phones.Max(p => p.SlotIndex) + 1);
                var entry = existing ?? new PairedPhoneDevice { SlotIndex = slot, DeviceId = payload.DeviceId };
                entry.DeviceName = string.IsNullOrWhiteSpace(payload.DeviceName) ? entry.DeviceName : payload.DeviceName;
                if (!string.IsNullOrWhiteSpace(payload.AliasName)) entry.AliasName = payload.AliasName;
                else if (string.IsNullOrWhiteSpace(entry.AliasName)) entry.AliasName = $"Phone {slot}";
                entry.Platform = "android";
                entry.IpAddress = cleanIp;
                entry.Port = cleanPort;
                entry.IsOnline = !entry.IsRevoked && !entry.IsDisconnected;
                entry.TransportLabel = entry.IsOnline ? "Connected · LAN" : entry.SemanticStateText;
                entry.LastSeenUtc = DateTime.UtcNow;
                if (existing == null) _phones.Add(entry);
                SaveToDiskLocked();
            }
            PhonesUpdated?.Invoke(GetPhonesSnapshot());
        }

        public async Task<(bool Ok, string Message)> ConnectDeviceAsync(string deviceId)
        {
            PairedPhoneDevice? target;
            lock (_lock)
            {
                target = _phones.FirstOrDefault(p => string.Equals(p.DeviceId, deviceId, StringComparison.OrdinalIgnoreCase));
                if (target == null) return (false, "Device not found.");
                if (target.IsRevoked) return (false, $"{target.DisplayLabel} is revoked. Restore access first.");
                target.IsDisconnected = false;
            }
            await RefreshAllPhonesAsync();
            var updated = GetPhonesSnapshot().FirstOrDefault(p => p.DeviceId == deviceId);
            return (updated != null && (updated.IsOnline || updated.IsCloudOnline),
                updated != null ? $"{updated.DisplayLabel}: {updated.SemanticStateText}" : "Connected");
        }

        public void DisconnectDevice(string deviceId)
        {
            lock (_lock)
            {
                var target = _phones.FirstOrDefault(p => string.Equals(p.DeviceId, deviceId, StringComparison.OrdinalIgnoreCase));
                if (target != null)
                {
                    target.IsDisconnected = true;
                    target.IsOnline = false;
                    target.IsCloudOnline = false;
                    target.TransportLabel = "Disconnected";
                    SaveToDiskLocked();
                }
            }
            PhonesUpdated?.Invoke(GetPhonesSnapshot());
        }

        public async Task RevokeDeviceAsync(string deviceId, bool revoke)
        {
            lock (_lock)
            {
                var target = _phones.FirstOrDefault(p => string.Equals(p.DeviceId, deviceId, StringComparison.OrdinalIgnoreCase));
                if (target != null)
                {
                    target.IsRevoked = revoke;
                    if (revoke)
                    {
                        target.IsOnline = false;
                        target.IsCloudOnline = false;
                        target.TransportLabel = "Revoked";
                    }
                    else
                    {
                        target.IsDisconnected = false;
                        target.TransportLabel = "Connecting...";
                    }
                    SaveToDiskLocked();
                }
            }
            if (_cloudClient != null && _config != null && _cloudClient.IsSignedIn)
            {
                await _cloudClient.SetDeviceRevokedInCloudAsync(_config, deviceId, revoke);
            }
            PhonesUpdated?.Invoke(GetPhonesSnapshot());
        }

        public void RemovePhone(string deviceId)
        {
            lock (_lock)
            {
                _phones.RemoveAll(p => string.Equals(p.DeviceId, deviceId, StringComparison.OrdinalIgnoreCase));
                int idx = 1;
                foreach (var p in _phones.OrderBy(x => x.SlotIndex)) p.SlotIndex = idx++;
                SaveToDiskLocked();
            }
            if (_cloudClient != null && _config != null && _cloudClient.IsSignedIn)
            {
                _ = _cloudClient.RemoveDeviceInCloudAsync(_config, deviceId);
            }
            PhonesUpdated?.Invoke(GetPhonesSnapshot());
        }

        public void RenamePhoneAlias(string deviceId, string newAlias)
        {
            if (string.IsNullOrWhiteSpace(newAlias)) return;
            lock (_lock)
            {
                var p = _phones.FirstOrDefault(x => string.Equals(x.DeviceId, deviceId, StringComparison.OrdinalIgnoreCase));
                if (p != null)
                {
                    p.AliasName = newAlias.Trim();
                    SaveToDiskLocked();
                }
            }
            if (_cloudClient != null && _config != null && _cloudClient.IsSignedIn)
            {
                _ = _cloudClient.RenameDeviceInCloudAsync(_config, deviceId, newAlias.Trim());
            }
            PhonesUpdated?.Invoke(GetPhonesSnapshot());
        }

        public async Task RefreshAllPhonesAsync()
        {
            var list = GetPhonesSnapshot();
            if (list.Count == 0) return;

            await Task.WhenAll(list.Select(async dev =>
            {
                if (dev.IsRevoked)
                {
                    lock (_lock) { dev.IsOnline = false; dev.IsCloudOnline = false; dev.TransportLabel = "Revoked"; }
                    return;
                }
                if (dev.IsDisconnected)
                {
                    lock (_lock) { dev.IsOnline = false; dev.IsCloudOnline = false; dev.TransportLabel = "Disconnected"; }
                    return;
                }

                var isPhone = string.Equals(dev.Platform, "android", StringComparison.OrdinalIgnoreCase);
                if (!string.IsNullOrWhiteSpace(dev.IpAddress))
                {
                    var sw = Stopwatch.StartNew();
                    try
                    {
                        var endpoint = isPhone
                            ? $"http://{dev.IpAddress}:{dev.Port}/swift/phone/status"
                            : $"http://{dev.IpAddress}:{dev.Port}/swift/ping";
                        var resp = await _http.GetAsync(endpoint);
                        sw.Stop();
                        if (resp.IsSuccessStatusCode)
                        {
                            var json = await resp.Content.ReadAsStringAsync();
                            if (isPhone)
                            {
                                var dto = JsonSerializer.Deserialize<PhoneStatusResponseDto>(json);
                                if (dto != null && dto.Ok)
                                {
                                    lock (_lock)
                                    {
                                        dev.DeviceName = string.IsNullOrWhiteSpace(dto.DeviceName) ? dev.DeviceName : dto.DeviceName;
                                        dev.AppVersion = dto.AppVersion;
                                        dev.BatteryPercent = dto.BatteryPercent;
                                        dev.IsCharging = dto.IsCharging;
                                        dev.IsScreenOn = dto.IsScreenOn;
                                        dev.IsDeviceLocked = dto.IsDeviceLocked;
                                        dev.IsKeyguardSecure = dto.IsKeyguardSecure;
                                        dev.PendingUnlockTasks = dto.PendingUnlockTasks;
                                        dev.AccessibilityEnabled = dto.AccessibilityEnabled;
                                        dev.NotificationAccessEnabled = dto.NotificationAccessEnabled;
                                        dev.CapabilitiesCsv = dto.CapabilitiesCsv;
                                        dev.IsOnline = true;
                                        dev.LatencyMs = sw.ElapsedMilliseconds;
                                        dev.TransportLabel = $"Connected · LAN ({sw.ElapsedMilliseconds}ms)";
                                        dev.LastSeenUtc = DateTime.UtcNow;
                                    }
                                    return;
                                }
                            }
                            else
                            {
                                lock (_lock)
                                {
                                    dev.IsOnline = true;
                                    dev.LatencyMs = sw.ElapsedMilliseconds;
                                    dev.TransportLabel = $"Connected · LAN ({sw.ElapsedMilliseconds}ms)";
                                    dev.LastSeenUtc = DateTime.UtcNow;
                                }
                                return;
                            }
                        }
                    }
                    catch { }
                }

                lock (_lock)
                {
                    dev.IsOnline = dev.IsCloudOnline;
                    dev.TransportLabel = dev.IsCloudOnline ? "Connected · Cloud Relay" : "Offline";
                }
            }));

            lock (_lock) { SaveToDiskLocked(); }
            PhonesUpdated?.Invoke(GetPhonesSnapshot());
        }

        public List<PairedPhoneDevice> ResolveTargetPhones(string? selector)
        {
            var list = GetAndroidPhonesSnapshot();
            if (list.Count == 0) list = GetPhonesSnapshot().ToList();
            if (list.Count == 0) return list.ToList();

            var q = (selector ?? string.Empty).Trim().ToLowerInvariant();
            if (string.IsNullOrWhiteSpace(q) ||
                q.Contains("all phone") ||
                q.Contains("all three") ||
                q.Contains("all 3") ||
                q.Contains("every phone") ||
                q == "all")
            {
                return list.ToList();
            }

            var matches = new List<PairedPhoneDevice>();
            void TrySlot(int slot)
            {
                var match = list.FirstOrDefault(p => p.SlotIndex == slot);
                if (match != null && !matches.Contains(match)) matches.Add(match);
            }

            if (Regex.IsMatch(q, @"\b(first|1st|phone\s*1|#1)\b") || q == "1") TrySlot(1);
            if (Regex.IsMatch(q, @"\b(second|2nd|phone\s*2|#2)\b") || q == "2") TrySlot(2);
            if (Regex.IsMatch(q, @"\b(third|3rd|phone\s*3|#3)\b") || q == "3") TrySlot(3);
            if (Regex.IsMatch(q, @"\b(fourth|4th|phone\s*4|#4)\b") || q == "4") TrySlot(4);
            if (matches.Count > 0) return matches;

            return list.Where(p =>
                p.AliasName.Contains(q, StringComparison.OrdinalIgnoreCase) ||
                p.DeviceName.Contains(q, StringComparison.OrdinalIgnoreCase) ||
                p.DeviceId.Equals(q, StringComparison.OrdinalIgnoreCase) ||
                p.IpAddress.Equals(q, StringComparison.OrdinalIgnoreCase)).ToList();
        }

        public async Task<MultiPhoneDispatchSummary> SendCommandToPhonesAsync(
            string? selector,
            string action,
            string arg = "")
        {
            var targets = ResolveTargetPhones(selector);
            if (targets.Count == 0)
            {
                return new MultiPhoneDispatchSummary
                {
                    Action = action,
                    TotalTargeted = 0,
                    Outcomes = new List<PhoneCommandOutcome>()
                };
            }

            var outcomes = await Task.WhenAll(targets.Select(async phone =>
            {
                if (phone.IsRevoked)
                {
                    return new PhoneCommandOutcome
                    {
                        DeviceId = phone.DeviceId,
                        DeviceLabel = phone.DisplayLabel,
                        Ok = false,
                        Message = $"{phone.DisplayLabel} access is revoked."
                    };
                }
                if (phone.IsDisconnected)
                {
                    return new PhoneCommandOutcome
                    {
                        DeviceId = phone.DeviceId,
                        DeviceLabel = phone.DisplayLabel,
                        Ok = false,
                        IsOffline = true,
                        Message = $"{phone.DisplayLabel} is disconnected. Click Connect to resume."
                    };
                }

                // 1. Try Fast LAN Direct if endpoint known
                if (!string.IsNullOrWhiteSpace(phone.IpAddress))
                {
                    try
                    {
                        var isPhone = string.Equals(phone.Platform, "android", StringComparison.OrdinalIgnoreCase);
                        var path = isPhone ? "/swift/phone/command" : "/swift/command";
                        var payload = JsonSerializer.Serialize(new
                        {
                            action,
                            arg,
                            timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
                        });
                        var content = new StringContent(payload, Encoding.UTF8, "application/json");
                        var resp = await _http.PostAsync($"http://{phone.IpAddress}:{phone.Port}{path}", content);
                        var raw = await resp.Content.ReadAsStringAsync();
                        var dto = JsonSerializer.Deserialize<PhoneCommandResponseDto>(raw);
                        var ok = dto?.Ok ?? resp.IsSuccessStatusCode;
                        var locked = dto?.Locked == true || dto?.RequiresUnlock == true;
                        var msg = dto?.Message ?? $"HTTP {(int)resp.StatusCode}";

                        lock (_lock)
                        {
                            phone.IsOnline = true;
                            phone.IsDeviceLocked = locked;
                            phone.TransportLabel = "Connected · LAN";
                            if (dto?.QueuedForResume == true) phone.PendingUnlockTasks++;
                            phone.LastSeenUtc = DateTime.UtcNow;
                            phone.LastCommandStatus = msg;
                        }

                        return new PhoneCommandOutcome
                        {
                            DeviceId = phone.DeviceId,
                            DeviceLabel = phone.DisplayLabel,
                            Ok = ok,
                            IsLocked = locked,
                            QueuedForResume = dto?.QueuedForResume ?? false,
                            Message = msg,
                            ImageBase64 = dto?.ImageBase64 ?? string.Empty
                        };
                    }
                    catch
                    {
                        // Fall through cleanly to Cloud Relay if signed in
                    }
                }

                // 2. Real Firestore Cloud Relay fallback when phones & PC are on different networks
                if (_cloudClient != null && _config != null && _cloudClient.IsSignedIn)
                {
                    var cloudOutcome = await _cloudClient.SendCloudCommandAndWaitAsync(_config, phone, action, arg);
                    lock (_lock)
                    {
                        phone.LastCommandStatus = cloudOutcome.Message;
                        if (cloudOutcome.Ok)
                        {
                            phone.IsOnline = true;
                            phone.IsCloudOnline = true;
                            phone.TransportLabel = "Connected · Cloud Relay";
                            phone.LastSeenUtc = DateTime.UtcNow;
                        }
                    }
                    return cloudOutcome;
                }

                lock (_lock)
                {
                    phone.IsOnline = false;
                    phone.TransportLabel = "Offline";
                    phone.LastCommandStatus = "Unreachable";
                }
                return new PhoneCommandOutcome
                {
                    DeviceId = phone.DeviceId,
                    DeviceLabel = phone.DisplayLabel,
                    Ok = false,
                    IsOffline = true,
                    Message = $"Unreachable over LAN ({phone.IpAddress}:{phone.Port}) and Cloud Relay is offline."
                };
            }));

            var summary = new MultiPhoneDispatchSummary
            {
                Action = string.IsNullOrWhiteSpace(arg) ? action : $"{action} ({arg})",
                TotalTargeted = targets.Count,
                SucceededCount = outcomes.Count(o => o.Ok),
                LockedCount = outcomes.Count(o => !o.Ok && o.IsLocked),
                FailedCount = outcomes.Count(o => !o.Ok && !o.IsLocked),
                Outcomes = outcomes.ToList()
            };

            LogEmitted?.Invoke("MULTI", summary.ToReadableReport().Replace(Environment.NewLine, " | "));
            PhonesUpdated?.Invoke(GetPhonesSnapshot());
            return summary;
        }

        public async Task<(bool Ok, string Message, byte[]? ImageBytes)> FetchScreenshotAsync(string selector)
        {
            var targets = ResolveTargetPhones(selector);
            if (targets.Count == 0)
            {
                return (false, "No matching paired Android phone found for screenshot capture.", null);
            }
            var target = targets.First();
            if (target.IsRevoked) return (false, $"{target.DisplayLabel} access is revoked.", null);
            if (target.IsDisconnected) return (false, $"{target.DisplayLabel} is disconnected.", null);

            if (!string.IsNullOrWhiteSpace(target.IpAddress))
            {
                try
                {
                    var resp = await _http.GetAsync($"http://{target.IpAddress}:{target.Port}/swift/phone/screenshot");
                    var json = await resp.Content.ReadAsStringAsync();
                    var dto = JsonSerializer.Deserialize<PhoneCommandResponseDto>(json);
                    if (dto != null && dto.Ok && !string.IsNullOrWhiteSpace(dto.ImageBase64))
                    {
                        var bytes = Convert.FromBase64String(dto.ImageBase64);
                        LogEmitted?.Invoke("SCREEN", $"Fetched screenshot from {target.DisplayLabel} ({bytes.Length / 1024} KB).");
                        return (true, dto.Message, bytes);
                    }
                    if (dto != null && !string.IsNullOrWhiteSpace(dto.Message))
                    {
                        return (false, dto.Message, null);
                    }
                }
                catch { }
            }

            if (_cloudClient != null && _config != null && _cloudClient.IsSignedIn)
            {
                var cloudRes = await _cloudClient.SendCloudCommandAndWaitAsync(_config, target, "take_screenshot", "");
                if (!string.IsNullOrWhiteSpace(cloudRes.ImageBase64))
                {
                    return (cloudRes.Ok, cloudRes.Message, Convert.FromBase64String(cloudRes.ImageBase64));
                }
                return (cloudRes.Ok, cloudRes.Message, null);
            }

            return (false, $"Screenshot failed from {target.DisplayLabel}: unreachable.", null);
        }

        public async Task<MultiPhoneDispatchSummary> SendFileToPhonesAsync(string? selector, string localFilePath)
        {
            if (!File.Exists(localFilePath))
            {
                return new MultiPhoneDispatchSummary
                {
                    Action = "transfer_file",
                    TotalTargeted = 0,
                    FailedCount = 1,
                    Outcomes = new List<PhoneCommandOutcome>
                    {
                        new() { DeviceLabel = "PC", Ok = false, Message = $"Source file missing: {localFilePath}" }
                    }
                };
            }

            var fileBytes = await File.ReadAllBytesAsync(localFilePath);
            var shaHex = Convert.ToHexString(SHA256.HashData(fileBytes)).ToLowerInvariant();
            var fileName = Path.GetFileName(localFilePath);
            var targets = ResolveTargetPhones(selector);

            var outcomes = await Task.WhenAll(targets.Select(async phone =>
            {
                if (phone.IsRevoked || phone.IsDisconnected)
                {
                    return new PhoneCommandOutcome
                    {
                        DeviceId = phone.DeviceId,
                        DeviceLabel = phone.DisplayLabel,
                        Ok = false,
                        Message = phone.IsRevoked ? "Access revoked" : "Device disconnected"
                    };
                }
                try
                {
                    using var req = new HttpRequestMessage(HttpMethod.Post, $"http://{phone.IpAddress}:{phone.Port}/swift/phone/transfer");
                    req.Headers.Add("X-Swift-File-Name", fileName);
                    req.Headers.Add("X-Swift-Expected-Sha256", shaHex);
                    req.Content = new ByteArrayContent(fileBytes);
                    var resp = await _http.SendAsync(req);
                    var raw = await resp.Content.ReadAsStringAsync();
                    var dto = JsonSerializer.Deserialize<PhoneCommandResponseDto>(raw);
                    var ok = dto?.Ok ?? resp.IsSuccessStatusCode;
                    return new PhoneCommandOutcome
                    {
                        DeviceId = phone.DeviceId,
                        DeviceLabel = phone.DisplayLabel,
                        Ok = ok,
                        Message = dto?.Message ?? $"Sent {fileName} ({fileBytes.Length / 1024} KB)"
                    };
                }
                catch (Exception ex)
                {
                    return new PhoneCommandOutcome
                    {
                        DeviceId = phone.DeviceId,
                        DeviceLabel = phone.DisplayLabel,
                        Ok = false,
                        IsOffline = true,
                        Message = $"LAN transfer failed (connect to same Wi-Fi): {ex.Message}"
                    };
                }
            }));

            var summary = new MultiPhoneDispatchSummary
            {
                Action = $"send_file ({fileName})",
                TotalTargeted = targets.Count,
                SucceededCount = outcomes.Count(o => o.Ok),
                LockedCount = 0,
                FailedCount = outcomes.Count(o => !o.Ok),
                Outcomes = outcomes.ToList()
            };
            LogEmitted?.Invoke("XFER", summary.ToReadableReport().Replace(Environment.NewLine, " | "));
            return summary;
        }

        private void LoadFromDisk()
        {
            try
            {
                if (!File.Exists(_storagePath)) return;
                var json = File.ReadAllText(_storagePath);
                var loaded = JsonSerializer.Deserialize<List<PairedPhoneDevice>>(json);
                if (loaded != null) _phones = loaded;
            }
            catch
            {
                _phones = new List<PairedPhoneDevice>();
            }
        }

        private void SaveToDiskLocked()
        {
            try
            {
                var json = JsonSerializer.Serialize(_phones, new JsonSerializerOptions { WriteIndented = true });
                File.WriteAllText(_storagePath, json);
            }
            catch { }
        }

        public void Dispose() => _http.Dispose();
    }
}
