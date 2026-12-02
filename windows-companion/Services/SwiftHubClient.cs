using System;
using System.Collections.Generic;
using System.Net.WebSockets;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using SwiftCompanion.Models;

namespace SwiftCompanion.Services
{
    /// <summary>
    /// Outbound WebSocket /v1/hub Relay Client for SWIFT Windows Companion
    /// (compatible with Python swift-relay & Android SwiftHubProtocol).
    /// </summary>
    public sealed class SwiftHubClient : IDisposable
    {
        private ClientWebSocket? _ws;
        private CancellationTokenSource? _cts;
        private string _relayUrl = string.Empty;
        private string _deviceId = string.Empty;
        private string _deviceName = string.Empty;
        private bool _stayConnected;

        public bool IsConnected => _ws?.State == WebSocketState.Open;

        public event Action<string, string>? LogEmitted;
        public event Action<string>? StateChanged;
        public event Action<string, string, WindowsSentinelRisk>? ApprovalNeeded;

        public void Start(string relayWsUrl, CompanionConfig config)
        {
            var clean = (relayWsUrl ?? string.Empty).Trim();
            if (string.IsNullOrWhiteSpace(clean)) return;
            if (!clean.StartsWith("wss://", StringComparison.OrdinalIgnoreCase) &&
                !clean.StartsWith("ws://localhost", StringComparison.OrdinalIgnoreCase) &&
                !clean.StartsWith("ws://127.0.0.1", StringComparison.OrdinalIgnoreCase))
            {
                LogEmitted?.Invoke("HUB", "Rejected non-TLS remote hub URL (use wss:// or localhost).");
                return;
            }

            Stop();
            _relayUrl = clean;
            _deviceId = config.DeviceId;
            _deviceName = string.IsNullOrWhiteSpace(config.AliasName) ? config.DeviceName : config.AliasName;
            _stayConnected = true;
            _cts = new CancellationTokenSource();
            _ = RunLoopAsync(_cts.Token);
        }

        public void Stop()
        {
            _stayConnected = false;
            try { _cts?.Cancel(); } catch { }
            try { _ws?.Dispose(); } catch { }
            _ws = null;
            StateChanged?.Invoke("Disconnected");
        }

        private async Task RunLoopAsync(CancellationToken ct)
        {
            int attempt = 0;
            while (_stayConnected && !ct.IsCancellationRequested)
            {
                try
                {
                    StateChanged?.Invoke(attempt == 0 ? "Connecting..." : "Reconnecting...");
                    using var ws = new ClientWebSocket();
                    _ws = ws;
                    await ws.ConnectAsync(new Uri(_relayUrl), ct);

                    var hello = JsonSerializer.Serialize(new
                    {
                        type = "hello",
                        device = new
                        {
                            id = _deviceId,
                            name = _deviceName,
                            kind = "desktop",
                            os = $"Windows {Environment.OSVersion.Version}",
                            version = "3.4.0",
                            actions = new[]
                            {
                                "check_pc", "open_app", "open_url", "volume_up", "volume_down", "mute",
                                "media_play_pause", "steam_big_picture", "desktop_windows", "desktop_screenshot"
                            }
                        }
                    });
                    await SendTextAsync(ws, hello, ct);
                    attempt = 0;
                    StateChanged?.Invoke("Hub Relay Connected");
                    LogEmitted?.Invoke("HUB", $"Connected to SWIFT Hub Relay: {_relayUrl}");

                    var buffer = new byte[64 * 1024];
                    while (ws.State == WebSocketState.Open && !ct.IsCancellationRequested)
                    {
                        var sb = new StringBuilder();
                        WebSocketReceiveResult result;
                        do
                        {
                            result = await ws.ReceiveAsync(new ArraySegment<byte>(buffer), ct);
                            if (result.MessageType == WebSocketMessageType.Close) break;
                            sb.Append(Encoding.UTF8.GetString(buffer, 0, result.Count));
                        } while (!result.EndOfMessage);

                        if (result.MessageType == WebSocketMessageType.Close) break;
                        await HandleFrameAsync(ws, sb.ToString(), ct);
                    }
                }
                catch (OperationCanceledException)
                {
                    break;
                }
                catch (Exception ex)
                {
                    LogEmitted?.Invoke("HUB", $"Hub notice: {ex.Message}");
                }

                if (!_stayConnected || ct.IsCancellationRequested) break;
                int delayMs = Math.Min(30_000, 1_000 << Math.Min(attempt++, 5));
                StateChanged?.Invoke("Reconnecting...");
                try { await Task.Delay(delayMs, ct); } catch { break; }
            }
        }

        private async Task HandleFrameAsync(ClientWebSocket ws, string rawJson, CancellationToken ct)
        {
            if (string.IsNullOrWhiteSpace(rawJson)) return;
            try
            {
                using var doc = JsonDocument.Parse(rawJson);
                var root = doc.RootElement;
                var type = root.TryGetProperty("type", out var tEl) ? tEl.GetString() : string.Empty;
                if (type == "call")
                {
                    var callId = root.TryGetProperty("id", out var idEl) ? idEl.GetString() ?? "" : "";
                    var action = root.TryGetProperty("action", out var aEl) ? aEl.GetString() ?? "" : "";
                    var arg = string.Empty;
                    if (root.TryGetProperty("args", out var argsEl) && argsEl.ValueKind == JsonValueKind.Object)
                    {
                        if (argsEl.TryGetProperty("arg", out var argVal)) arg = argVal.GetString() ?? "";
                        else if (argsEl.TryGetProperty("target", out var tgtVal)) arg = tgtVal.GetString() ?? "";
                    }

                    var guard = WindowsSentinelGate.Evaluate(action, arg);
                    if (guard.Decision != WindowsSentinelDecision.Allow)
                    {
                        WindowsSentinelGate.RecordAudit(action, arg, guard.Risk, guard.Decision, guard.Reason);
                        ApprovalNeeded?.Invoke(action, arg, guard.Risk);
                        var denied = JsonSerializer.Serialize(new { type = "result", id = callId, ok = false, message = guard.Reason });
                        await SendTextAsync(ws, denied, ct);
                        return;
                    }

                    try
                    {
                        var output = WindowsSystemController.ExecuteCommand(action, arg);
                        WindowsSentinelGate.RecordAudit(action, arg, guard.Risk, WindowsSentinelDecision.Allow, output);
                        var okFrame = JsonSerializer.Serialize(new { type = "result", id = callId, ok = true, body = new { message = output } });
                        await SendTextAsync(ws, okFrame, ct);
                    }
                    catch (Exception ex)
                    {
                        WindowsSentinelGate.RecordAudit(action, arg, guard.Risk, WindowsSentinelDecision.Deny, ex.Message);
                        var errFrame = JsonSerializer.Serialize(new { type = "result", id = callId, ok = false, message = ex.Message });
                        await SendTextAsync(ws, errFrame, ct);
                    }
                }
            }
            catch (Exception ex)
            {
                LogEmitted?.Invoke("HUB", $"Frame parse error: {ex.Message}");
            }
        }

        private static Task SendTextAsync(WebSocket ws, string text, CancellationToken ct)
        {
            var bytes = Encoding.UTF8.GetBytes(text);
            return ws.SendAsync(new ArraySegment<byte>(bytes), WebSocketMessageType.Text, true, ct);
        }

        public void Dispose() => Stop();
    }
}
