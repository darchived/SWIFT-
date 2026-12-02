using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using SwiftCompanion.Models;

namespace SwiftCompanion.Services
{
    /// <summary>
    /// Socket-based LAN HTTP/1.1 Bridge listening on IPAddress.Any:57420 (eliminating HttpListener URLACL/loopback restrictions).
    /// Endpoints:
    /// - GET  /swift/ping
    /// - POST /swift/pair
    /// - POST /swift/phone/register
    /// - GET  /swift/devices
    /// - POST /swift/command
    /// - POST /swift/transfer/chunk (256 KB chunks + SHA-256 verification -> %USERPROFILE%\Downloads\SWIFT_Received)
    /// </summary>
    public sealed class LanBridgeServer : IDisposable
    {
        private readonly CompanionConfig _config;
        private readonly MultiPhoneManager? _multiPhone;
        private readonly ConcurrentDictionary<string, MemoryStream> _pendingTransfers = new();
        private TcpListener? _tcpListener;
        private CancellationTokenSource? _cts;
        private string _activePairingCode = string.Empty;
        private DateTime _pairingExpiryUtc = DateTime.MinValue;

        public event Action<string, string>? LogEmitted;
        public event Action<string, string>? PairedDeviceConnected;
        public event Action<ReceivedFileEntry>? FileReceived;

        public bool IsRunning { get; private set; }
        public int BoundPort { get; private set; }
        public string BoundScopeLabel { get; private set; } = "0.0.0.0";
        public string DownloadDirectory { get; }

        public LanBridgeServer(CompanionConfig config, MultiPhoneManager? multiPhone = null)
        {
            _config = config;
            _multiPhone = multiPhone;
            BoundPort = config.LanPort > 0 ? config.LanPort : 57420;
            DownloadDirectory = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
                "Downloads",
                "SWIFT_Received");
            Directory.CreateDirectory(DownloadDirectory);
        }

        public string GenerateNewSixDigitCode()
        {
            var code = RandomNumberGenerator.GetInt32(100_000, 1_000_000).ToString();
            _activePairingCode = code;
            _pairingExpiryUtc = DateTime.UtcNow.AddMinutes(5);
            LogEmitted?.Invoke("PAIR", $"Generated single-use 5-min manual LAN pairing code: {code}");
            return code;
        }

        public bool ValidateAndConsumeCode(string candidate)
        {
            if (string.IsNullOrWhiteSpace(_activePairingCode)) return false;
            if (DateTime.UtcNow > _pairingExpiryUtc) return false;
            if (!string.Equals(_activePairingCode, candidate?.Trim(), StringComparison.Ordinal)) return false;
            _activePairingCode = string.Empty;
            return true;
        }

        public void Start()
        {
            if (IsRunning) return;
            _cts = new CancellationTokenSource();
            var targetPort = _config.LanPort > 0 ? _config.LanPort : 57420;

            try
            {
                _tcpListener = new TcpListener(IPAddress.Any, targetPort);
                _tcpListener.Start();
                BoundPort = ((IPEndPoint)_tcpListener.LocalEndpoint).Port;
                BoundScopeLabel = $"0.0.0.0:{BoundPort}";
            }
            catch (SocketException ex)
            {
                LogEmitted?.Invoke("WARN", $"Port {targetPort} busy ({ex.SocketErrorCode}); binding ephemeral LAN port.");
                _tcpListener = new TcpListener(IPAddress.Any, 0);
                _tcpListener.Start();
                BoundPort = ((IPEndPoint)_tcpListener.LocalEndpoint).Port;
                BoundScopeLabel = $"0.0.0.0:{BoundPort}";
            }

            IsRunning = true;
            var lanIp = ResolveLocalLanIp();
            LogEmitted?.Invoke("NET", $"SWIFT LAN Bridge listening cleanly on all interfaces ({BoundScopeLabel}, LAN IP {lanIp}:{BoundPort}) — no URLACL required.");
            _ = Task.Run(() => AcceptLoopAsync(_cts.Token));
        }

        public void Stop()
        {
            IsRunning = false;
            try { _cts?.Cancel(); } catch { }
            try { _tcpListener?.Stop(); } catch { }
            _tcpListener = null;
            LogEmitted?.Invoke("NET", "SWIFT LAN Bridge stopped.");
        }

        private async Task AcceptLoopAsync(CancellationToken ct)
        {
            var listener = _tcpListener;
            while (!ct.IsCancellationRequested && listener != null && IsRunning)
            {
                try
                {
                    var client = await listener.AcceptTcpClientAsync(ct);
                    _ = Task.Run(() => HandleClientAsync(client, ct), ct);
                }
                catch (OperationCanceledException)
                {
                    break;
                }
                catch when (!IsRunning || ct.IsCancellationRequested)
                {
                    break;
                }
                catch (Exception ex)
                {
                    LogEmitted?.Invoke("WARN", $"LAN socket accept notice: {ex.Message}");
                }
            }
        }

        private async Task HandleClientAsync(TcpClient client, CancellationToken ct)
        {
            using (client)
            {
                client.ReceiveTimeout = 15000;
                client.SendTimeout = 15000;
                using var stream = client.GetStream();

                var remoteIp = (client.Client.RemoteEndPoint as IPEndPoint)?.Address?.ToString() ?? string.Empty;
                try
                {
                    var req = await ReadHttpRequestAsync(stream, ct);
                    if (req == null)
                    {
                        await WriteJsonResponseAsync(stream, 400, new { ok = false, message = "Malformed HTTP request" });
                        return;
                    }

                    var path = req.Path.TrimEnd('/').ToLowerInvariant();
                    if (path.EndsWith("/swift/ping") && req.Method == "GET")
                    {
                        await WriteJsonResponseAsync(stream, 200, new
                        {
                            ok = true,
                            deviceId = _config.DeviceId,
                            deviceName = _config.DeviceName,
                            aliasName = _config.AliasName,
                            platform = "windows",
                            osVersion = $"Windows {Environment.OSVersion.Version}",
                            appVersion = "3.3.0",
                            lanPort = BoundPort,
                            pairedPhones = _multiPhone?.GetPhonesSnapshot().Count ?? 0,
                            steamDetected = WindowsSystemController.IsSteamInstalled()
                        });
                        return;
                    }

                    if (path.EndsWith("/swift/devices") && req.Method == "GET")
                    {
                        await WriteJsonResponseAsync(stream, 200, new
                        {
                            ok = true,
                            phones = _multiPhone?.GetPhonesSnapshot() ?? Array.Empty<PairedPhoneDevice>()
                        });
                        return;
                    }

                    if (path.EndsWith("/swift/phone/register") && req.Method == "POST")
                    {
                        var bodyStr = Encoding.UTF8.GetString(req.Body);
                        var reg = JsonSerializer.Deserialize<RegisterPhonePayload>(bodyStr) ?? new RegisterPhonePayload();
                        _multiPhone?.RegisterIncomingPhone(reg, remoteIp);
                        LogEmitted?.Invoke("PHONE", $"Registered phone agent: {reg.AliasName} ({(!string.IsNullOrWhiteSpace(reg.IpAddress) ? reg.IpAddress : remoteIp)}:{reg.Port})");
                        await WriteJsonResponseAsync(stream, 200, new { ok = true, message = "Registered phone with PC Companion." });
                        return;
                    }

                    if (path.EndsWith("/swift/pair") && req.Method == "POST")
                    {
                        var bodyStr = Encoding.UTF8.GetString(req.Body);
                        var pairReq = JsonSerializer.Deserialize<PairRequestPayload>(bodyStr) ?? new PairRequestPayload();
                        if (!ValidateAndConsumeCode(pairReq.Code))
                        {
                            await WriteJsonResponseAsync(stream, 403, new { ok = false, message = "Invalid or expired pairing code." });
                            return;
                        }
                        if (!string.IsNullOrWhiteSpace(pairReq.UserId) && string.IsNullOrWhiteSpace(_config.PairedUserId))
                        {
                            _config.PairedUserId = pairReq.UserId;
                        }
                        if (!string.IsNullOrWhiteSpace(pairReq.LocalIp) && !string.IsNullOrWhiteSpace(pairReq.DeviceId))
                        {
                            _multiPhone?.RegisterIncomingPhone(new RegisterPhonePayload
                            {
                                DeviceId = pairReq.DeviceId,
                                DeviceName = pairReq.DeviceName,
                                AliasName = pairReq.AliasName,
                                IpAddress = pairReq.LocalIp,
                                Port = pairReq.PhonePort > 0 ? pairReq.PhonePort : 57421
                            }, remoteIp);
                        }
                        PairedDeviceConnected?.Invoke(pairReq.DeviceName, pairReq.UserId);
                        LogEmitted?.Invoke("PAIR", $"Paired with Android device: {pairReq.DeviceName}");
                        await WriteJsonResponseAsync(stream, 200, new
                        {
                            ok = true,
                            deviceId = _config.DeviceId,
                            deviceName = _config.DeviceName,
                            aliasName = _config.AliasName,
                            platform = "windows",
                            osVersion = $"Windows {Environment.OSVersion.Version}",
                            appVersion = "3.3.0",
                            steamDetected = WindowsSystemController.IsSteamInstalled()
                        });
                        return;
                    }

                    if (path.EndsWith("/swift/command") && req.Method == "POST")
                    {
                        if (!_config.AllowRemoteControl)
                        {
                            await WriteJsonResponseAsync(stream, 403, new { ok = false, message = "Remote control disabled on Windows PC." });
                            return;
                        }
                        var bodyStr = Encoding.UTF8.GetString(req.Body);
                        var cmd = JsonSerializer.Deserialize<CommandRequestPayload>(bodyStr) ?? new CommandRequestPayload();
                        var resultMsg = WindowsSystemController.ExecuteCommand(cmd.Action, cmd.Arg);
                        LogEmitted?.Invoke("CMD", $"{cmd.Action} ({cmd.Arg}) -> {resultMsg}");
                        await WriteJsonResponseAsync(stream, 200, new { ok = true, message = resultMsg });
                        return;
                    }

                    if (path.EndsWith("/swift/transfer/chunk") && req.Method == "POST")
                    {
                        if (!_config.AllowFileTransfer)
                        {
                            await WriteJsonResponseAsync(stream, 403, new { ok = false, message = "File transfers disabled on Windows PC." });
                            return;
                        }
                        await HandleFileChunkAsync(stream, req);
                        return;
                    }

                    await WriteJsonResponseAsync(stream, 404, new { ok = false, message = "Unknown SWIFT endpoint" });
                }
                catch (Exception ex)
                {
                    LogEmitted?.Invoke("ERR", $"LAN request failed ({remoteIp}): {ex.Message}");
                    try { await WriteJsonResponseAsync(stream, 500, new { ok = false, message = ex.Message }); } catch { }
                }
            }
        }

        private async Task HandleFileChunkAsync(NetworkStream stream, ParsedHttpRequest req)
        {
            req.Headers.TryGetValue("x-swift-transfer-id", out var transferId);
            if (string.IsNullOrWhiteSpace(transferId)) transferId = Guid.NewGuid().ToString();
            req.Headers.TryGetValue("x-swift-file-name", out var rawName);
            var safeFileName = Path.GetFileName(string.IsNullOrWhiteSpace(rawName) ? $"swift_{DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()}.bin" : rawName);
            req.Headers.TryGetValue("x-swift-chunk-index", out var chunkIdxStr);
            req.Headers.TryGetValue("x-swift-total-chunks", out var totalChunksStr);
            req.Headers.TryGetValue("x-swift-expected-sha256", out var expectedShaRaw);

            var chunkIndex = int.TryParse(chunkIdxStr, out var idx) ? idx : 0;
            var totalChunks = int.TryParse(totalChunksStr, out var tot) ? Math.Max(1, tot) : 1;
            var expectedSha = (expectedShaRaw ?? string.Empty).Trim().ToLowerInvariant();

            var ms = _pendingTransfers.GetOrAdd(transferId, _ => new MemoryStream());
            lock (ms)
            {
                ms.Write(req.Body, 0, req.Body.Length);
            }

            if (chunkIndex < totalChunks - 1)
            {
                await WriteJsonResponseAsync(stream, 200, new { ok = true, receivedChunk = chunkIndex });
                return;
            }

            if (_pendingTransfers.TryRemove(transferId, out var completedStream))
            {
                var bytes = completedStream.ToArray();
                completedStream.Dispose();

                var actualSha = Convert.ToHexString(SHA256.HashData(bytes)).ToLowerInvariant();
                var verified = string.IsNullOrEmpty(expectedSha) || string.Equals(actualSha, expectedSha, StringComparison.OrdinalIgnoreCase);
                if (!verified)
                {
                    await WriteJsonResponseAsync(stream, 422, new { ok = false, message = "SHA-256 verification failed" });
                    LogEmitted?.Invoke("FILE", $"Rejected corrupted file {safeFileName} (SHA mismatch)");
                    return;
                }

                var outPath = Path.Combine(DownloadDirectory, safeFileName);
                await File.WriteAllBytesAsync(outPath, bytes);
                var entry = new ReceivedFileEntry
                {
                    TransferId = transferId,
                    FileName = safeFileName,
                    SavedPath = outPath,
                    SizeBytes = bytes.LongLength,
                    Sha256Verified = verified
                };
                FileReceived?.Invoke(entry);
                LogEmitted?.Invoke("FILE", $"Saved {safeFileName} ({bytes.LongLength} bytes, SHA-256 OK)");
                await WriteJsonResponseAsync(stream, 200, new { ok = true, savedPath = outPath, sha256 = actualSha });
            }
        }

        private sealed class ParsedHttpRequest
        {
            public string Method { get; init; } = "GET";
            public string Path { get; init; } = "/";
            public Dictionary<string, string> Headers { get; init; } = new(StringComparer.OrdinalIgnoreCase);
            public byte[] Body { get; init; } = Array.Empty<byte>();
        }

        private static async Task<ParsedHttpRequest?> ReadHttpRequestAsync(NetworkStream stream, CancellationToken ct)
        {
            var headerBuf = new List<byte>(2048);
            var single = new byte[1];
            int matchState = 0;

            while (headerBuf.Count < 65536)
            {
                var read = await stream.ReadAsync(single.AsMemory(0, 1), ct);
                if (read <= 0) break;
                var b = single[0];
                headerBuf.Add(b);

                if (b == '\r') matchState = (matchState == 0 || matchState == 2) ? matchState + 1 : 1;
                else if (b == '\n')
                {
                    matchState = (matchState == 1 || matchState == 3) ? matchState + 1 : 0;
                    if (matchState == 4) break;
                }
                else matchState = 0;
            }

            if (headerBuf.Count == 0) return null;
            var headerText = Encoding.ASCII.GetString(headerBuf.ToArray());
            var lines = headerText.Split(new[] { "\r\n" }, StringSplitOptions.RemoveEmptyEntries);
            if (lines.Length == 0) return null;

            var reqParts = lines[0].Split(' ');
            if (reqParts.Length < 2) return null;

            var method = reqParts[0].Trim().ToUpperInvariant();
            var rawTarget = reqParts[1].Trim();
            var qIdx = rawTarget.IndexOf('?');
            var path = qIdx >= 0 ? rawTarget[..qIdx] : rawTarget;

            var headers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            for (int i = 1; i < lines.Length; i++)
            {
                var colon = lines[i].IndexOf(':');
                if (colon > 0)
                {
                    headers[lines[i][..colon].Trim()] = lines[i][(colon + 1)..].Trim();
                }
            }

            int contentLength = 0;
            if (headers.TryGetValue("Content-Length", out var clStr))
            {
                int.TryParse(clStr, out contentLength);
            }
            contentLength = Math.Clamp(contentLength, 0, 16 * 1024 * 1024);

            var body = new byte[contentLength];
            int offset = 0;
            while (offset < contentLength)
            {
                var r = await stream.ReadAsync(body.AsMemory(offset, contentLength - offset), ct);
                if (r <= 0) break;
                offset += r;
            }

            if (offset < contentLength)
            {
                Array.Resize(ref body, offset);
            }

            return new ParsedHttpRequest
            {
                Method = method,
                Path = path,
                Headers = headers,
                Body = body
            };
        }

        private static async Task WriteJsonResponseAsync(NetworkStream stream, int statusCode, object obj)
        {
            var reason = statusCode switch
            {
                200 => "OK",
                400 => "Bad Request",
                403 => "Forbidden",
                404 => "Not Found",
                422 => "Unprocessable Entity",
                _ => "Internal Server Error"
            };
            var jsonBytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(obj));
            var head = Encoding.ASCII.GetBytes(
                $"HTTP/1.1 {statusCode} {reason}\r\n" +
                "Content-Type: application/json; charset=utf-8\r\n" +
                $"Content-Length: {jsonBytes.Length}\r\n" +
                "Connection: close\r\n\r\n");
            await stream.WriteAsync(head);
            await stream.WriteAsync(jsonBytes);
            await stream.FlushAsync();
        }

        public static string ResolveLocalLanIp()
        {
            try
            {
                foreach (var ni in NetworkInterface.GetAllNetworkInterfaces()
                             .Where(n => n.OperationalStatus == OperationalStatus.Up &&
                                         n.NetworkInterfaceType != NetworkInterfaceType.Loopback &&
                                         n.NetworkInterfaceType != NetworkInterfaceType.Tunnel)
                             .OrderBy(n => n.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 || n.NetworkInterfaceType == NetworkInterfaceType.Ethernet ? 0 : 1))
                {
                    foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(ua.Address))
                        {
                            var ip = ua.Address.ToString();
                            if (!ip.StartsWith("169.254.", StringComparison.Ordinal))
                                return ip;
                        }
                    }
                }
            }
            catch { }

            try
            {
                using var socket = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, 0);
                socket.Connect("8.8.8.8", 65530);
                if (socket.LocalEndPoint is IPEndPoint endPoint)
                {
                    return endPoint.Address.ToString();
                }
            }
            catch { }
            return "127.0.0.1";
        }

        public void Dispose()
        {
            Stop();
            foreach (var ms in _pendingTransfers.Values) ms.Dispose();
            _pendingTransfers.Clear();
        }
    }
}
