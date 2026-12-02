using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Linq;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using SwiftCompanion.Models;

namespace SwiftCompanion.Services
{
    /// <summary>
    /// Full Firestore REST v1 client backed by GoogleDesktopAuthService:
    /// - Automatically registers & heartbeats Windows PC under /users/{uid}/devices/{deviceId}
    /// - Fetches user profile & all account-synced Android + Windows devices
    /// - Enforces device revocation, rename, restore, and removal in Firestore
    /// - Dispatches real cross-network commands via /users/{uid}/deviceCommands/{commandId}
    /// - Polls incoming cloud commands targeted at this Windows PC and writes real execution outcomes
    /// </summary>
    public sealed class FirestoreSyncClient : IDisposable
    {
        private readonly HttpClient _http = new() { Timeout = TimeSpan.FromSeconds(12) };
        private readonly GoogleDesktopAuthService _auth;
        private readonly ConcurrentDictionary<string, byte> _seenCommandIds = new();

        public bool IsSignedIn => _auth.CurrentSession.IsValid;
        public string UserId => _auth.CurrentSession.Uid;
        public bool IsThisPcRevoked { get; private set; }
        public string LastSyncMessage { get; private set; } = "Not synced";

        public event Action<string, string>? LogEmitted;
        public event Action<bool>? ThisPcRevocationChanged;

        public FirestoreSyncClient(GoogleDesktopAuthService auth)
        {
            _auth = auth;
        }

        private static string SafeUtcIso() =>
            DateTime.UtcNow.AddSeconds(-1).ToString("yyyy-MM-ddTHH:mm:ssZ");

        private string DocsBaseUrl(CompanionConfig config) =>
            $"https://firestore.googleapis.com/v1/projects/{config.FirebaseProjectId}/databases/{config.FirestoreDatabaseId}/documents";

        public async Task<(bool Ok, string Username, string DisplayName)> FetchUserProfileAsync(CompanionConfig config)
        {
            var tokenOk = await _auth.EnsureFreshIdTokenAsync();
            if (!tokenOk.Ok || string.IsNullOrWhiteSpace(UserId)) return (false, string.Empty, string.Empty);

            try
            {
                var url = $"{DocsBaseUrl(config)}/users/{UserId}";
                using var req = new HttpRequestMessage(HttpMethod.Get, url);
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _auth.CurrentSession.IdToken);
                var resp = await _http.SendAsync(req);
                if (!resp.IsSuccessStatusCode) return (false, string.Empty, string.Empty);

                using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync());
                if (!doc.RootElement.TryGetProperty("fields", out var fields)) return (false, string.Empty, string.Empty);

                var username = ReadStringField(fields, "username");
                var displayName = ReadStringField(fields, "displayName");
                if (!string.IsNullOrWhiteSpace(username)) _auth.CurrentSession.Username = username;
                if (!string.IsNullOrWhiteSpace(displayName)) _auth.CurrentSession.DisplayName = displayName;
                return (true, username, displayName);
            }
            catch
            {
                return (false, string.Empty, string.Empty);
            }
        }

        public async Task<(bool Ok, string Message)> RegisterOrHeartbeatPcDeviceAsync(
            CompanionConfig config,
            string localLanIp,
            int lanPort,
            int pairedPhonesCount = 0)
        {
            var tokenOk = await _auth.EnsureFreshIdTokenAsync();
            if (!tokenOk.Ok || string.IsNullOrWhiteSpace(UserId))
            {
                return (false, tokenOk.Message);
            }

            try
            {
                // Preserve any remote revocation flag before heartbeating
                var existing = await FetchSingleDeviceAsync(config, config.DeviceId);
                var revoked = existing?.IsRevoked == true;
                if (revoked != IsThisPcRevoked)
                {
                    IsThisPcRevoked = revoked;
                    ThisPcRevocationChanged?.Invoke(revoked);
                }

                var nowIso = SafeUtcIso();
                var permsSummary = BuildPcPermissionsSummary(config);
                var signalMetaJson = JsonSerializer.Serialize(new
                {
                    allowRemoteControl = config.AllowRemoteControl,
                    allowFileTransfer = config.AllowFileTransfer,
                    allowScreenStream = config.AllowScreenStream,
                    steamDetected = WindowsSystemController.IsSteamInstalled(),
                    pairedPhonesCount,
                    aliasName = config.AliasName
                });

                var maskFields = new List<string>
                {
                    "userId", "deviceName", "aliasName", "platform", "osVersion",
                    "transportMode", "lanEndpoint", "appVersion", "capabilitiesCsv",
                    "permissionsSummary", "isOnline", "isRevoked", "lastSignalPayload",
                    "lastSeenAt", "updatedAt"
                };

                var fieldsMap = new Dictionary<string, object>
                {
                    ["userId"] = new { stringValue = UserId },
                    ["deviceName"] = new { stringValue = Truncate(config.DeviceName, 100) },
                    ["aliasName"] = new { stringValue = Truncate(string.IsNullOrWhiteSpace(config.AliasName) ? config.DeviceName : config.AliasName, 100) },
                    ["platform"] = new { stringValue = "WINDOWS" },
                    ["osVersion"] = new { stringValue = Truncate($"Windows {Environment.OSVersion.Version}", 80) },
                    ["transportMode"] = new { stringValue = revoked ? "OFFLINE" : (string.IsNullOrWhiteSpace(localLanIp) || localLanIp == "127.0.0.1" ? "FIRESTORE_RELAYED" : "LAN_DIRECT") },
                    ["lanEndpoint"] = new { stringValue = $"{localLanIp}:{lanPort}" },
                    ["appVersion"] = new { stringValue = "3.4.0" },
                    ["capabilitiesCsv"] = new { stringValue = "remote_control,file_transfer,screen_preview,multi_phone,offline_assistant,wallpaper" },
                    ["permissionsSummary"] = new { stringValue = permsSummary },
                    ["isOnline"] = new { booleanValue = !revoked },
                    ["isRevoked"] = new { booleanValue = revoked },
                    ["lastSignalPayload"] = new { stringValue = signalMetaJson },
                    ["lastSeenAt"] = new { timestampValue = nowIso },
                    ["updatedAt"] = new { timestampValue = nowIso }
                };

                if (existing == null)
                {
                    fieldsMap["registeredAt"] = new { timestampValue = nowIso };
                    maskFields.Add("registeredAt");
                }

                var url = BuildPatchUrl($"{DocsBaseUrl(config)}/users/{UserId}/devices/{config.DeviceId}", maskFields);
                var body = JsonSerializer.Serialize(new { fields = fieldsMap });

                using var req = new HttpRequestMessage(HttpMethod.Patch, url)
                {
                    Content = new StringContent(body, Encoding.UTF8, "application/json")
                };
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _auth.CurrentSession.IdToken);

                var res = await _http.SendAsync(req);
                if (!res.IsSuccessStatusCode)
                {
                    var err = await res.Content.ReadAsStringAsync();
                    LastSyncMessage = $"Firestore sync error ({(int)res.StatusCode})";
                    return (false, $"{LastSyncMessage}: {Truncate(err, 220)}");
                }

                LastSyncMessage = revoked
                    ? "PC Access Revoked by another device"
                    : $"Account Synced · {localLanIp}:{lanPort}";
                return (true, LastSyncMessage);
            }
            catch (Exception ex)
            {
                LastSyncMessage = $"Sync error: {ex.Message}";
                return (false, LastSyncMessage);
            }
        }

        public async Task MarkPcOfflineAsync(CompanionConfig config)
        {
            if (!IsSignedIn || string.IsNullOrWhiteSpace(config.FirebaseProjectId)) return;
            try
            {
                var tokenOk = await _auth.EnsureFreshIdTokenAsync();
                if (!tokenOk.Ok) return;
                var mask = new[] { "isOnline", "transportMode", "updatedAt" };
                var url = BuildPatchUrl($"{DocsBaseUrl(config)}/users/{UserId}/devices/{config.DeviceId}", mask);
                var body = JsonSerializer.Serialize(new
                {
                    fields = new
                    {
                        isOnline = new { booleanValue = false },
                        transportMode = new { stringValue = "OFFLINE" },
                        updatedAt = new { timestampValue = SafeUtcIso() }
                    }
                });
                using var req = new HttpRequestMessage(HttpMethod.Patch, url)
                {
                    Content = new StringContent(body, Encoding.UTF8, "application/json")
                };
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _auth.CurrentSession.IdToken);
                await _http.SendAsync(req);
            }
            catch
            {
                // Best-effort offline mark during exit
            }
        }

        public async Task<List<PairedPhoneDevice>> FetchAccountDevicesAsync(CompanionConfig config)
        {
            var result = new List<PairedPhoneDevice>();
            var tokenOk = await _auth.EnsureFreshIdTokenAsync();
            if (!tokenOk.Ok || string.IsNullOrWhiteSpace(UserId)) return result;

            try
            {
                var url = $"{DocsBaseUrl(config)}/users/{UserId}/devices?pageSize=50";
                using var req = new HttpRequestMessage(HttpMethod.Get, url);
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _auth.CurrentSession.IdToken);
                var resp = await _http.SendAsync(req);
                if (!resp.IsSuccessStatusCode) return result;

                using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync());
                if (!doc.RootElement.TryGetProperty("documents", out var docsArray) || docsArray.ValueKind != JsonValueKind.Array)
                {
                    return result;
                }

                int idx = 1;
                foreach (var d in docsArray.EnumerateArray())
                {
                    var parsed = ParseDeviceDocument(d, idx);
                    if (parsed == null) continue;
                    if (string.Equals(parsed.DeviceId, config.DeviceId, StringComparison.OrdinalIgnoreCase))
                    {
                        if (parsed.IsRevoked != IsThisPcRevoked)
                        {
                            IsThisPcRevoked = parsed.IsRevoked;
                            ThisPcRevocationChanged?.Invoke(parsed.IsRevoked);
                        }
                        continue;
                    }
                    result.Add(parsed);
                    idx++;
                }
            }
            catch (Exception ex)
            {
                LogEmitted?.Invoke("WARN", $"Cloud device fetch notice: {ex.Message}");
            }
            return result;
        }

        public async Task<bool> RenameDeviceInCloudAsync(CompanionConfig config, string deviceId, string newAlias)
        {
            var tokenOk = await _auth.EnsureFreshIdTokenAsync();
            if (!tokenOk.Ok || string.IsNullOrWhiteSpace(newAlias)) return false;

            try
            {
                var mask = new[] { "aliasName", "updatedAt" };
                var url = BuildPatchUrl($"{DocsBaseUrl(config)}/users/{UserId}/devices/{deviceId}", mask);
                var body = JsonSerializer.Serialize(new
                {
                    fields = new
                    {
                        aliasName = new { stringValue = Truncate(newAlias.Trim(), 100) },
                        updatedAt = new { timestampValue = SafeUtcIso() }
                    }
                });
                using var req = new HttpRequestMessage(HttpMethod.Patch, url)
                {
                    Content = new StringContent(body, Encoding.UTF8, "application/json")
                };
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _auth.CurrentSession.IdToken);
                var res = await _http.SendAsync(req);
                return res.IsSuccessStatusCode;
            }
            catch
            {
                return false;
            }
        }

        public async Task<bool> SetDeviceRevokedInCloudAsync(CompanionConfig config, string deviceId, bool revoke)
        {
            var tokenOk = await _auth.EnsureFreshIdTokenAsync();
            if (!tokenOk.Ok) return false;

            try
            {
                var mask = revoke
                    ? new[] { "isRevoked", "isOnline", "transportMode", "updatedAt" }
                    : new[] { "isRevoked", "updatedAt" };
                var url = BuildPatchUrl($"{DocsBaseUrl(config)}/users/{UserId}/devices/{deviceId}", mask);
                object fieldsObj = revoke
                    ? new
                    {
                        isRevoked = new { booleanValue = true },
                        isOnline = new { booleanValue = false },
                        transportMode = new { stringValue = "OFFLINE" },
                        updatedAt = new { timestampValue = SafeUtcIso() }
                    }
                    : new
                    {
                        isRevoked = new { booleanValue = false },
                        updatedAt = new { timestampValue = SafeUtcIso() }
                    };

                var body = JsonSerializer.Serialize(new { fields = fieldsObj });
                using var req = new HttpRequestMessage(HttpMethod.Patch, url)
                {
                    Content = new StringContent(body, Encoding.UTF8, "application/json")
                };
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _auth.CurrentSession.IdToken);
                var res = await _http.SendAsync(req);
                if (res.IsSuccessStatusCode && string.Equals(deviceId, config.DeviceId, StringComparison.OrdinalIgnoreCase))
                {
                    IsThisPcRevoked = revoke;
                    ThisPcRevocationChanged?.Invoke(revoke);
                }
                return res.IsSuccessStatusCode;
            }
            catch
            {
                return false;
            }
        }

        public async Task<bool> RemoveDeviceInCloudAsync(CompanionConfig config, string deviceId)
        {
            var tokenOk = await _auth.EnsureFreshIdTokenAsync();
            if (!tokenOk.Ok) return false;

            try
            {
                var url = $"{DocsBaseUrl(config)}/users/{UserId}/devices/{deviceId}";
                using var req = new HttpRequestMessage(HttpMethod.Delete, url);
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _auth.CurrentSession.IdToken);
                var res = await _http.SendAsync(req);
                return res.IsSuccessStatusCode;
            }
            catch
            {
                return false;
            }
        }

        public async Task<PhoneCommandOutcome> SendCloudCommandAndWaitAsync(
            CompanionConfig config,
            PairedPhoneDevice target,
            string action,
            string arg = "",
            int timeoutSeconds = 9)
        {
            var tokenOk = await _auth.EnsureFreshIdTokenAsync();
            if (!tokenOk.Ok || string.IsNullOrWhiteSpace(UserId))
            {
                return new PhoneCommandOutcome
                {
                    DeviceId = target.DeviceId,
                    DeviceLabel = target.DisplayLabel,
                    Ok = false,
                    IsOffline = true,
                    Message = "Sign in with Google to use Cloud Relay."
                };
            }

            if (target.IsRevoked)
            {
                return new PhoneCommandOutcome
                {
                    DeviceId = target.DeviceId,
                    DeviceLabel = target.DisplayLabel,
                    Ok = false,
                    Message = $"{target.DisplayLabel} access is revoked."
                };
            }

            var cmdId = $"cmd_{Guid.NewGuid():N}";
            var cmdUrl = $"{DocsBaseUrl(config)}/users/{UserId}/deviceCommands?documentId={cmdId}";
            var docUrl = $"{DocsBaseUrl(config)}/users/{UserId}/deviceCommands/{cmdId}";
            var nowIso = SafeUtcIso();
            var expiresMs = DateTimeOffset.UtcNow.AddMinutes(3).ToUnixTimeMilliseconds();

            var body = JsonSerializer.Serialize(new
            {
                fields = new
                {
                    userId = new { stringValue = UserId },
                    targetDeviceId = new { stringValue = target.DeviceId },
                    targetDeviceName = new { stringValue = Truncate(target.DisplayLabel, 100) },
                    sourceDeviceId = new { stringValue = config.DeviceId },
                    sourceDeviceName = new { stringValue = Truncate(config.AliasName, 100) },
                    action = new { stringValue = Truncate(action, 80) },
                    arg = new { stringValue = Truncate(arg ?? string.Empty, 2000) },
                    status = new { stringValue = "PENDING" },
                    expiresAtMs = new { integerValue = expiresMs.ToString() },
                    createdAt = new { timestampValue = nowIso },
                    updatedAt = new { timestampValue = nowIso }
                }
            });

            try
            {
                using var createReq = new HttpRequestMessage(HttpMethod.Post, cmdUrl)
                {
                    Content = new StringContent(body, Encoding.UTF8, "application/json")
                };
                createReq.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _auth.CurrentSession.IdToken);
                var createResp = await _http.SendAsync(createReq);
                if (!createResp.IsSuccessStatusCode)
                {
                    return new PhoneCommandOutcome
                    {
                        DeviceId = target.DeviceId,
                        DeviceLabel = target.DisplayLabel,
                        Ok = false,
                        Message = $"Cloud command enqueue rejected (HTTP {(int)createResp.StatusCode})"
                    };
                }

                var deadline = DateTime.UtcNow.AddSeconds(timeoutSeconds);
                while (DateTime.UtcNow < deadline)
                {
                    await Task.Delay(450);
                    using var getReq = new HttpRequestMessage(HttpMethod.Get, docUrl);
                    getReq.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _auth.CurrentSession.IdToken);
                    var getResp = await _http.SendAsync(getReq);
                    if (!getResp.IsSuccessStatusCode) continue;

                    using var doc = JsonDocument.Parse(await getResp.Content.ReadAsStringAsync());
                    if (!doc.RootElement.TryGetProperty("fields", out var fields)) continue;
                    var status = ReadStringField(fields, "status");
                    if (status is "PENDING" or "RUNNING") continue;

                    var resultMessage = ReadStringField(fields, "resultMessage");
                    var payloadJson = ReadStringField(fields, "resultPayloadJson");
                    var imageB64 = string.Empty;
                    var queued = false;
                    var locked = status == "LOCKED_QUEUED";

                    if (!string.IsNullOrWhiteSpace(payloadJson))
                    {
                        try
                        {
                            using var pDoc = JsonDocument.Parse(payloadJson);
                            if (pDoc.RootElement.TryGetProperty("imageBase64", out var b64))
                                imageB64 = b64.GetString() ?? string.Empty;
                            if (pDoc.RootElement.TryGetProperty("queuedForResume", out var q))
                                queued = q.ValueKind == JsonValueKind.True;
                            if (pDoc.RootElement.TryGetProperty("locked", out var lk) && lk.ValueKind == JsonValueKind.True)
                                locked = true;
                        }
                        catch { }
                    }

                    return new PhoneCommandOutcome
                    {
                        DeviceId = target.DeviceId,
                        DeviceLabel = target.DisplayLabel,
                        Ok = status == "SUCCEEDED",
                        IsLocked = locked,
                        QueuedForResume = queued,
                        Message = string.IsNullOrWhiteSpace(resultMessage) ? $"{status} via Cloud Relay" : $"{resultMessage} (Cloud Relay)",
                        ImageBase64 = imageB64
                    };
                }

                return new PhoneCommandOutcome
                {
                    DeviceId = target.DeviceId,
                    DeviceLabel = target.DisplayLabel,
                    Ok = false,
                    IsOffline = true,
                    Message = $"Cloud Relay queued, waiting for {target.DisplayLabel} to come online."
                };
            }
            catch (Exception ex)
            {
                return new PhoneCommandOutcome
                {
                    DeviceId = target.DeviceId,
                    DeviceLabel = target.DisplayLabel,
                    Ok = false,
                    IsOffline = true,
                    Message = $"Cloud Relay error: {ex.Message}"
                };
            }
        }

        public async Task PollAndExecuteIncomingPcCommandsAsync(CompanionConfig config)
        {
            if (!IsSignedIn || string.IsNullOrWhiteSpace(UserId)) return;
            var tokenOk = await _auth.EnsureFreshIdTokenAsync();
            if (!tokenOk.Ok) return;

            try
            {
                var queryUrl = $"{DocsBaseUrl(config)}/users/{UserId}:runQuery";
                var structuredQuery = JsonSerializer.Serialize(new
                {
                    structuredQuery = new
                    {
                        from = new[] { new { collectionId = "deviceCommands" } },
                        where = new
                        {
                            fieldFilter = new
                            {
                                field = new { fieldPath = "targetDeviceId" },
                                op = "EQUAL",
                                value = new { stringValue = config.DeviceId }
                            }
                        },
                        limit = 15
                    }
                });

                using var req = new HttpRequestMessage(HttpMethod.Post, queryUrl)
                {
                    Content = new StringContent(structuredQuery, Encoding.UTF8, "application/json")
                };
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _auth.CurrentSession.IdToken);
                var resp = await _http.SendAsync(req);
                if (!resp.IsSuccessStatusCode) return;

                using var arrDoc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync());
                if (arrDoc.RootElement.ValueKind != JsonValueKind.Array) return;

                var nowMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                foreach (var row in arrDoc.RootElement.EnumerateArray())
                {
                    if (!row.TryGetProperty("document", out var docEl)) continue;
                    var fullName = docEl.TryGetProperty("name", out var nEl) ? nEl.GetString() ?? string.Empty : string.Empty;
                    var cmdId = fullName.Split('/').LastOrDefault() ?? string.Empty;
                    if (string.IsNullOrWhiteSpace(cmdId)) continue;
                    if (!docEl.TryGetProperty("fields", out var fields)) continue;

                    var status = ReadStringField(fields, "status");
                    if (!string.Equals(status, "PENDING", StringComparison.Ordinal)) continue;
                    var expiresMs = ReadInt64Field(fields, "expiresAtMs", long.MaxValue);
                    if (nowMs > expiresMs) continue;
                    if (!_seenCommandIds.TryAdd(cmdId, 1)) continue;

                    var action = ReadStringField(fields, "action");
                    var arg = ReadStringField(fields, "arg");
                    await ExecuteAndAckCloudCommandAsync(config, cmdId, action, arg);
                }
            }
            catch
            {
                // Transient poll failures will recover cleanly on next tick
            }
        }

        private async Task ExecuteAndAckCloudCommandAsync(CompanionConfig config, string cmdId, string action, string arg)
        {
            string status;
            string message;

            if (IsThisPcRevoked)
            {
                status = "REVOKED";
                message = "Remote access is currently revoked for this Windows PC.";
            }
            else if (!config.AllowRemoteControl)
            {
                status = "REJECTED";
                message = "Remote control is disabled in SWIFT Companion settings on this Windows PC.";
            }
            else
            {
                try
                {
                    message = WindowsSystemController.ExecuteCommand(action, arg);
                    status = "SUCCEEDED";
                    LogEmitted?.Invoke("CLOUD_CMD", $"{action} ({arg}) -> {message}");
                }
                catch (Exception ex)
                {
                    message = ex.Message;
                    status = "FAILED";
                    LogEmitted?.Invoke("WARN", $"Cloud command '{action}' failed: {ex.Message}");
                }
            }

            try
            {
                var mask = new[] { "status", "resultMessage", "updatedAt" };
                var url = BuildPatchUrl($"{DocsBaseUrl(config)}/users/{UserId}/deviceCommands/{cmdId}", mask);
                var body = JsonSerializer.Serialize(new
                {
                    fields = new
                    {
                        status = new { stringValue = status },
                        resultMessage = new { stringValue = Truncate(message, 1900) },
                        updatedAt = new { timestampValue = SafeUtcIso() }
                    }
                });
                using var patchReq = new HttpRequestMessage(HttpMethod.Patch, url)
                {
                    Content = new StringContent(body, Encoding.UTF8, "application/json")
                };
                patchReq.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _auth.CurrentSession.IdToken);
                await _http.SendAsync(patchReq);
            }
            catch { }
        }

        private async Task<PairedPhoneDevice?> FetchSingleDeviceAsync(CompanionConfig config, string deviceId)
        {
            try
            {
                var url = $"{DocsBaseUrl(config)}/users/{UserId}/devices/{deviceId}";
                using var req = new HttpRequestMessage(HttpMethod.Get, url);
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", _auth.CurrentSession.IdToken);
                var resp = await _http.SendAsync(req);
                if (!resp.IsSuccessStatusCode) return null;
                using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync());
                return ParseDeviceDocument(doc.RootElement, 0);
            }
            catch
            {
                return null;
            }
        }

        private static PairedPhoneDevice? ParseDeviceDocument(JsonElement docEl, int slotIndex)
        {
            var fullName = docEl.TryGetProperty("name", out var nEl) ? nEl.GetString() ?? string.Empty : string.Empty;
            var deviceId = fullName.Split('/').LastOrDefault() ?? string.Empty;
            if (string.IsNullOrWhiteSpace(deviceId) || !docEl.TryGetProperty("fields", out var fields)) return null;

            var endpoint = ReadStringField(fields, "lanEndpoint");
            var platformRaw = ReadStringField(fields, "platform").ToLowerInvariant();
            if (string.IsNullOrWhiteSpace(platformRaw)) platformRaw = "android";
            var fallbackPort = platformRaw == "android" ? 57421 : 57420;
            var (ip, port) = MultiPhoneManager.ParseHostAndPort(endpoint, fallbackPort);

            var revoked = ReadBoolField(fields, "isRevoked");
            var isOnlineField = ReadBoolField(fields, "isOnline");
            var lastSeen = ReadTimestampField(fields, "lastSeenAt") ?? ReadTimestampField(fields, "updatedAt") ?? DateTime.UtcNow;
            var cloudFresh = !revoked && isOnlineField && (DateTime.UtcNow - lastSeen).TotalSeconds < 120;

            var signalRaw = ReadStringField(fields, "lastSignalPayload");
            var sigAlias = string.Empty;
            bool isScreenOn = true;
            bool isLocked = false;
            if (!string.IsNullOrWhiteSpace(signalRaw))
            {
                try
                {
                    using var sDoc = JsonDocument.Parse(signalRaw);
                    if (sDoc.RootElement.TryGetProperty("aliasName", out var al)) sigAlias = al.GetString() ?? string.Empty;
                    if (sDoc.RootElement.TryGetProperty("isScreenOn", out var so)) isScreenOn = so.ValueKind != JsonValueKind.False;
                    if (sDoc.RootElement.TryGetProperty("isDeviceLocked", out var lk)) isLocked = lk.ValueKind == JsonValueKind.True;
                }
                catch { }
            }

            var devName = ReadStringField(fields, "deviceName");
            var alias = ReadStringField(fields, "aliasName");
            if (string.IsNullOrWhiteSpace(alias)) alias = sigAlias;

            return new PairedPhoneDevice
            {
                SlotIndex = slotIndex,
                DeviceId = deviceId,
                DeviceName = string.IsNullOrWhiteSpace(devName) ? (platformRaw == "android" ? "Android Phone" : "Windows PC") : devName,
                AliasName = alias,
                Platform = platformRaw,
                OsVersion = ReadStringField(fields, "osVersion"),
                IpAddress = ip,
                Port = port,
                AppVersion = ReadStringField(fields, "appVersion"),
                BatteryPercent = (int)ReadInt64Field(fields, "batteryPercent", -1),
                IsScreenOn = isScreenOn,
                IsDeviceLocked = isLocked,
                CapabilitiesCsv = ReadStringField(fields, "capabilitiesCsv"),
                PermissionsSummary = ReadStringField(fields, "permissionsSummary"),
                IsRevoked = revoked,
                IsCloudOnline = cloudFresh,
                IsOnline = cloudFresh,
                AccountSynced = true,
                TransportLabel = revoked ? "Revoked" : (cloudFresh ? "Connected · Cloud Relay" : "Offline"),
                LastSeenUtc = lastSeen
            };
        }

        private static string BuildPatchUrl(string baseDocUrl, IEnumerable<string> maskFields)
        {
            var qs = string.Join("&", maskFields.Select(f => $"updateMask.fieldPaths={Uri.EscapeDataString(f)}"));
            return $"{baseDocUrl}?{qs}";
        }

        private static string BuildPcPermissionsSummary(CompanionConfig c) =>
            string.Join(" · ", new[]
            {
                c.AllowRemoteControl ? "Remote Control ✓" : "Remote Control Off",
                c.AllowFileTransfer ? "File Transfer ✓" : "File Transfer Off",
                c.AllowScreenStream ? "Screen Stream ✓" : "Screen Stream Off"
            });

        private static string ReadStringField(JsonElement fields, string name) =>
            fields.TryGetProperty(name, out var f) && f.TryGetProperty("stringValue", out var v) ? v.GetString() ?? string.Empty : string.Empty;

        private static bool ReadBoolField(JsonElement fields, string name) =>
            fields.TryGetProperty(name, out var f) && f.TryGetProperty("booleanValue", out var v) && v.ValueKind == JsonValueKind.True;

        private static long ReadInt64Field(JsonElement fields, string name, long fallback)
        {
            if (fields.TryGetProperty(name, out var f) && f.TryGetProperty("integerValue", out var v))
            {
                if (v.ValueKind == JsonValueKind.String && long.TryParse(v.GetString(), out var parsed)) return parsed;
                if (v.ValueKind == JsonValueKind.Number && v.TryGetInt64(out var n)) return n;
            }
            return fallback;
        }

        private static DateTime? ReadTimestampField(JsonElement fields, string name)
        {
            if (fields.TryGetProperty(name, out var f) && f.TryGetProperty("timestampValue", out var v))
            {
                if (DateTime.TryParse(v.GetString(), out var dt)) return dt.ToUniversalTime();
            }
            return null;
        }

        private static string Truncate(string? s, int max)
        {
            if (string.IsNullOrEmpty(s)) return string.Empty;
            return s.Length <= max ? s : s[..max];
        }

        public void Dispose() => _http.Dispose();
    }
}
