using System;
using System.Collections.Generic;
using System.Linq;
using System.Net.Http;
using System.Net.NetworkInformation;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using SwiftCompanion.Models;

namespace SwiftCompanion.Services
{
    /// <summary>
    /// Video 1 + Video 2 + Video 3 Offline-Capable Windows Assistant Engine:
    /// - Genuine internet connectivity probe + local Ollama (127.0.0.1:11434) probe (zero fake cloud responses)
    /// - "Hey Swift" / "Hey Jarvis" wake phrase normalization & universal action verb recognition
    /// - Independent & simultaneous 3+ Android phone routing ("all phones", "second phone", "gaming phone")
    /// - Local Windows app/file/media/volume/wallpaper control
    /// - Tier 3 explicit confirmation queue for sensitive or destructive commands
    /// - Windows SAPI speech synthesis (late-bound COM, safe offline speech readback)
    /// </summary>
    public sealed class OfflineAssistantEngine : IDisposable
    {
        private readonly CompanionConfig _config;
        private readonly MultiPhoneManager _multiPhone;
        private readonly DesktopWallpaperService _wallpaper;
        private readonly DpapiSecretStore? _secretStore;
        private readonly HttpClient _probeHttp = new() { Timeout = TimeSpan.FromSeconds(2) };
        private readonly HttpClient _ollamaHttp = new() { Timeout = TimeSpan.FromSeconds(25) };

        public bool IsInternetOnline { get; private set; }
        public string? DetectedLocalOllamaModel { get; private set; }

        public event Action<string, string>? LogEmitted;

        public OfflineAssistantEngine(
            CompanionConfig config,
            MultiPhoneManager multiPhone,
            DesktopWallpaperService wallpaper,
            DpapiSecretStore? secretStore = null)
        {
            _config = config;
            _multiPhone = multiPhone;
            _wallpaper = wallpaper;
            _secretStore = secretStore;
        }

        public async Task<(bool InternetOnline, string? OllamaModel)> RefreshConnectivityAsync()
        {
            bool netUp = NetworkInterface.GetIsNetworkAvailable();
            if (netUp)
            {
                try
                {
                    using var req = new HttpRequestMessage(HttpMethod.Head, "https://www.gstatic.com/generate_204");
                    using var resp = await _probeHttp.SendAsync(req);
                    netUp = (int)resp.StatusCode < 500;
                }
                catch
                {
                    netUp = false;
                }
            }
            IsInternetOnline = netUp;

            string? ollamaModel = null;
            try
            {
                var resp = await _ollamaHttp.GetAsync("http://127.0.0.1:11434/api/tags");
                if (resp.IsSuccessStatusCode)
                {
                    var json = await resp.Content.ReadAsStringAsync();
                    using var doc = JsonDocument.Parse(json);
                    if (doc.RootElement.TryGetProperty("models", out var models) &&
                        models.ValueKind == JsonValueKind.Array &&
                        models.GetArrayLength() > 0)
                    {
                        ollamaModel = models[0].GetProperty("name").GetString();
                    }
                }
            }
            catch
            {
                ollamaModel = null;
            }
            DetectedLocalOllamaModel = ollamaModel;
            return (IsInternetOnline, DetectedLocalOllamaModel);
        }

        public string StripWakePrefix(string raw)
        {
            var clean = (raw ?? string.Empty).Trim();
            clean = Regex.Replace(
                clean,
                @"^(?:hey|hi|ok|okay|yo)?[\s,]*(?:swift|swifty|jarvis|ultron)[\s,!?:]*",
                "",
                RegexOptions.IgnoreCase).Trim();
            return clean;
        }

        public bool IsBareWakeWord(string raw)
        {
            return Regex.IsMatch(
                (raw ?? string.Empty).Trim(),
                @"^(?:hey|hi|ok|okay|yo)?[\s,]*(?:swift|swifty|jarvis|ultron)[\s,!?.]*$",
                RegexOptions.IgnoreCase);
        }

        public async Task<LocalCommandResult> ProcessCommandAsync(string rawInput)
        {
            var trimmed = (rawInput ?? string.Empty).Trim();
            if (string.IsNullOrWhiteSpace(trimmed))
            {
                return new LocalCommandResult
                {
                    Handled = true,
                    Succeeded = false,
                    VisualStateHint = AssistantVisualState.Idle,
                    ResponseText = "Type or speak a command — e.g. 'Hey Swift check battery on all phones', 'Open Steam', or 'Amber wallpaper'."
                };
            }

            if (IsBareWakeWord(trimmed))
            {
                return new LocalCommandResult
                {
                    Handled = true,
                    Succeeded = true,
                    VisualStateHint = AssistantVisualState.Speaking,
                    ResponseText = "SWIFT Companion online. Ready for Windows or multi-phone commands."
                };
            }

            var sanitized = WindowsSystemController.SanitizeUntrustedContent(trimmed);
            var clean = StripWakePrefix(sanitized);
            if (clean.StartsWith("[FILTERED_INJECTION]", StringComparison.OrdinalIgnoreCase))
            {
                return new LocalCommandResult
                {
                    Handled = true,
                    Succeeded = false,
                    VisualStateHint = AssistantVisualState.Error,
                    ResponseText = "Blocked suspicious prompt-injection instruction."
                };
            }

            // Tier-1 Read-only / safe checks
            var lower = clean.ToLowerInvariant();

            // 1. Multi-Phone Targeting Detection
            var phones = _multiPhone.GetPhonesSnapshot();
            bool mentionsPhoneTarget =
                Regex.IsMatch(lower, @"\b(all\s+(?:three|3\s+)?phones|every\s+phone|phones?|first\s+phone|second\s+phone|third\s+phone|fourth\s+phone|phone\s*[1-9]|#[1-9])\b") ||
                phones.Any(p =>
                    (!string.IsNullOrWhiteSpace(p.AliasName) && lower.Contains(p.AliasName.ToLowerInvariant())) ||
                    (!string.IsNullOrWhiteSpace(p.DeviceName) && lower.Contains(p.DeviceName.ToLowerInvariant())));

            if (mentionsPhoneTarget)
            {
                return await ExecutePhoneIntentAsync(clean, lower, phones);
            }

            // 2. Desktop Wallpaper Switching
            if (lower.Contains("wallpaper") || lower.Contains("background"))
            {
                if (lower.Contains("restore") || lower.Contains("original") || lower.Contains("reset"))
                {
                    var res = _wallpaper.RestoreOriginalWallpaper();
                    return new LocalCommandResult
                    {
                        Handled = true,
                        Succeeded = res.Ok,
                        VisualStateHint = res.Ok ? AssistantVisualState.Speaking : AssistantVisualState.Error,
                        ResponseText = res.Message
                    };
                }
                var preset = lower switch
                {
                    var s when s.Contains("cyan") || s.Contains("blue") || s.Contains("jarvis") => WallpaperPreset.JarvisCyberHorizon,
                    var s when s.Contains("emerald") || s.Contains("green") => WallpaperPreset.EmeraldOrbital,
                    var s when s.Contains("violet") || s.Contains("purple") => WallpaperPreset.MidnightVioletCore,
                    _ => WallpaperPreset.UltronAmberGrid
                };
                var applied = _wallpaper.ApplyPreset(preset);
                return new LocalCommandResult
                {
                    Handled = true,
                    Succeeded = applied.Ok,
                    VisualStateHint = applied.Ok ? AssistantVisualState.Speaking : AssistantVisualState.Error,
                    ResponseText = applied.Message
                };
            }

            // 3. Tier-3 Safety Check for Sensitive PC Actions
            if (WindowsSystemController.IsPotentiallyDestructiveCommand(lower, out var safetyReason))
            {
                var approval = CreateTier3Approval(clean, lower, safetyReason);
                if (approval != null)
                {
                    return new LocalCommandResult
                    {
                        Handled = true,
                        Succeeded = false,
                        VisualStateHint = AssistantVisualState.Idle,
                        PendingApproval = approval,
                        ResponseText = $"Confirmation required ({safetyReason}): Click 'Approve' to run '{approval.ActionSummary}'."
                    };
                }
            }

            // 4. Local Windows Diagnostics / Clock / Math
            if (Regex.IsMatch(lower, @"\b(time|clock)\b") && lower.Length < 40)
            {
                return new LocalCommandResult
                {
                    Handled = true,
                    Succeeded = true,
                    VisualStateHint = AssistantVisualState.Speaking,
                    ResponseText = $"Current PC time: {DateTime.Now:dddd, MMM d yyyy · h:mm:ss tt} (Offline clock)"
                };
            }

            var math = WindowsSystemController.TryEvaluateMathExpression(clean);
            if (math != null && Regex.IsMatch(lower, @"^(calculate|what\s+is|compute|solve)?[\s0-9+\-*/().%]+$"))
            {
                return new LocalCommandResult
                {
                    Handled = true,
                    Succeeded = true,
                    VisualStateHint = AssistantVisualState.Speaking,
                    ResponseText = $"Result: {math} (Offline calculator)"
                };
            }

            if (Regex.IsMatch(lower, @"\b(pc\s+status|system\s+info|check\s+pc|diagnostics|disk\s+space)\b"))
            {
                return new LocalCommandResult
                {
                    Handled = true,
                    Succeeded = true,
                    VisualStateHint = AssistantVisualState.Speaking,
                    ResponseText = WindowsSystemController.BuildPcDiagnosticsSummary()
                };
            }

            // 5. Local File Search (Offline)
            var fileMatch = Regex.Match(clean, @"^(?:find|search|locate)\s+(?:file|files\s+)?(.+)$", RegexOptions.IgnoreCase);
            if (fileMatch.Success)
            {
                var query = fileMatch.Groups[1].Value.Trim();
                var matches = WindowsSystemController.FindLocalFiles(query);
                return new LocalCommandResult
                {
                    Handled = true,
                    Succeeded = true,
                    VisualStateHint = AssistantVisualState.Speaking,
                    ResponseText = matches.Count == 0
                        ? $"No files matching '{query}' in Desktop, Documents, Downloads, or Pictures."
                        : $"Found {matches.Count} file(s) matching '{query}':\n" + string.Join("\n", matches)
                };
            }

            // 6. Windows Audio / Media / App Launch
            if (lower.Contains("volume up") || lower.Contains("louder"))
            {
                return OkLocal(WindowsSystemController.ExecuteCommand("volume_up", ""));
            }
            if (lower.Contains("volume down") || lower.Contains("quieter"))
            {
                return OkLocal(WindowsSystemController.ExecuteCommand("volume_down", ""));
            }
            if (lower.Contains("mute"))
            {
                return OkLocal(WindowsSystemController.ExecuteCommand("mute", ""));
            }
            if (lower.Contains("pause") || lower.Contains("play music") || lower.Contains("resume media"))
            {
                return OkLocal(WindowsSystemController.ExecuteCommand("media_play_pause", ""));
            }
            if (lower.Contains("next track") || lower.Contains("next song") || lower.Contains("skip"))
            {
                return OkLocal(WindowsSystemController.ExecuteCommand("media_next", ""));
            }
            if (lower.Contains("previous track") || lower.Contains("previous song"))
            {
                return OkLocal(WindowsSystemController.ExecuteCommand("media_prev", ""));
            }
            if (lower.Contains("big picture"))
            {
                return OkLocal(WindowsSystemController.ExecuteCommand("steam_big_picture", ""));
            }

            var openAppMatch = Regex.Match(clean, @"^(?:open|launch|start|run)\s+(.+)$", RegexOptions.IgnoreCase);
            if (openAppMatch.Success)
            {
                var target = openAppMatch.Groups[1].Value.Trim();
                try
                {
                    var msg = WindowsSystemController.ExecuteCommand("open_app", target);
                    return OkLocal(msg);
                }
                catch (Exception ex)
                {
                    return new LocalCommandResult
                    {
                        Handled = true,
                        Succeeded = false,
                        VisualStateHint = AssistantVisualState.Error,
                        ResponseText = ex.Message
                    };
                }
            }

            // 7. Genuine Local Ollama OR optional BYOK Gemini/OpenAI Fallback
            await RefreshConnectivityAsync();
            if (!string.IsNullOrWhiteSpace(DetectedLocalOllamaModel))
            {
                var ollamaAnswer = await QueryOllamaAsync(DetectedLocalOllamaModel!, clean);
                if (!string.IsNullOrWhiteSpace(ollamaAnswer))
                {
                    return new LocalCommandResult
                    {
                        Handled = true,
                        Succeeded = true,
                        VisualStateHint = AssistantVisualState.Speaking,
                        ResponseText = $"[Ollama · {DetectedLocalOllamaModel}]\n{ollamaAnswer}"
                    };
                }
            }

            if (IsInternetOnline && _secretStore != null)
            {
                var byokAnswer = await TryQueryByokCloudModelAsync(clean);
                if (!string.IsNullOrWhiteSpace(byokAnswer))
                {
                    return new LocalCommandResult
                    {
                        Handled = true,
                        Succeeded = true,
                        VisualStateHint = AssistantVisualState.Speaking,
                        ResponseText = byokAnswer
                    };
                }
            }

            var statusNote = IsInternetOnline
                ? "Online — add a Gemini/OpenAI key in Profile -> Security Vault or run local Ollama for general Q&A."
                : "Windows is offline and no local Ollama runtime was detected at 127.0.0.1:11434.";

            return new LocalCommandResult
            {
                Handled = true,
                Succeeded = false,
                VisualStateHint = AssistantVisualState.Idle,
                ResponseText = $"{statusNote} Offline commands ready now: open/close safe PC apps ('open steam/notepad/chrome/vscode'), search files ('find report'), control PC volume/media, change wallpaper, or control your synced Android phones ('check battery on all phones', 'wake all phones')."
            };
        }

        private async Task<LocalCommandResult> ExecutePhoneIntentAsync(
            string clean,
            string lower,
            IReadOnlyList<PairedPhoneDevice> phones)
        {
            if (phones.Count == 0)
            {
                return new LocalCommandResult
                {
                    Handled = true,
                    Succeeded = false,
                    VisualStateHint = AssistantVisualState.Error,
                    ResponseText = "No Android phones discovered yet. Sign into SWIFT on your Android phone(s) with the same Google account and they will appear automatically."
                };
            }

            string selector = ExtractPhoneSelector(lower, phones);

            if (lower.Contains("wake"))
            {
                var summary = await _multiPhone.SendCommandToPhonesAsync(selector, "wake_screen", "Windows Offline Assistant");
                return SummaryResult(summary);
            }
            if (lower.Contains("battery") || lower.Contains("status") || lower.Contains("check"))
            {
                var summary = await _multiPhone.SendCommandToPhonesAsync(selector, "battery", "");
                return SummaryResult(summary);
            }
            if (lower.Contains("screenshot"))
            {
                if (selector == "all" && phones.Count > 1)
                {
                    var summary = await _multiPhone.SendCommandToPhonesAsync("all", "take_screenshot", "");
                    var firstImg = summary.Outcomes.Select(o => o.ImageBase64).FirstOrDefault(b => !string.IsNullOrWhiteSpace(b));
                    byte[]? imgBytes = string.IsNullOrWhiteSpace(firstImg) ? null : Convert.FromBase64String(firstImg);
                    return new LocalCommandResult
                    {
                        Handled = true,
                        Succeeded = summary.SucceededCount > 0,
                        VisualStateHint = summary.SucceededCount > 0 ? AssistantVisualState.Speaking : AssistantVisualState.Error,
                        ResponseText = summary.ToReadableReport(),
                        CapturedPhoneImageBytes = imgBytes
                    };
                }
                var shot = await _multiPhone.FetchScreenshotAsync(selector);
                return new LocalCommandResult
                {
                    Handled = true,
                    Succeeded = shot.Ok,
                    VisualStateHint = shot.Ok ? AssistantVisualState.Speaking : AssistantVisualState.Error,
                    ResponseText = shot.Message,
                    CapturedPhoneImageBytes = shot.ImageBytes
                };
            }
            if (lower.Contains("mute"))
            {
                return SummaryResult(await _multiPhone.SendCommandToPhonesAsync(selector, "mute", ""));
            }
            if (lower.Contains("volume up"))
            {
                return SummaryResult(await _multiPhone.SendCommandToPhonesAsync(selector, "volume_up", ""));
            }
            if (lower.Contains("volume down"))
            {
                return SummaryResult(await _multiPhone.SendCommandToPhonesAsync(selector, "volume_down", ""));
            }
            if (lower.Contains("flashlight on") || lower.Contains("torch on"))
            {
                return SummaryResult(await _multiPhone.SendCommandToPhonesAsync(selector, "flashlight_on", ""));
            }
            if (lower.Contains("flashlight off") || lower.Contains("torch off"))
            {
                return SummaryResult(await _multiPhone.SendCommandToPhonesAsync(selector, "flashlight_off", ""));
            }

            var openOnPhoneMatch = Regex.Match(clean, @"(?:open|launch|start)\s+(.+?)\s+(?:on|in)\s+(.+)$", RegexOptions.IgnoreCase);
            if (openOnPhoneMatch.Success)
            {
                var appArg = openOnPhoneMatch.Groups[1].Value.Trim();
                var targetSel = ExtractPhoneSelector(openOnPhoneMatch.Groups[2].Value.ToLowerInvariant(), phones);
                return SummaryResult(await _multiPhone.SendCommandToPhonesAsync(targetSel, "open_app", appArg));
            }

            // Default: check status/battery on matching phones
            return SummaryResult(await _multiPhone.SendCommandToPhonesAsync(selector, "battery", ""));
        }

        private static string ExtractPhoneSelector(string lower, IReadOnlyList<PairedPhoneDevice> phones)
        {
            if (Regex.IsMatch(lower, @"\b(all\s+(?:three|3\s+)?phones|every\s+phone|all)\b")) return "all";
            var ord = Regex.Match(lower, @"\b(first|1st|second|2nd|third|3rd|fourth|4th|phone\s*[1-9]|#[1-9])\b");
            if (ord.Success) return ord.Value;
            var aliasMatch = phones.FirstOrDefault(p =>
                (!string.IsNullOrWhiteSpace(p.AliasName) && lower.Contains(p.AliasName.ToLowerInvariant())) ||
                (!string.IsNullOrWhiteSpace(p.DeviceName) && lower.Contains(p.DeviceName.ToLowerInvariant())));
            if (aliasMatch != null) return aliasMatch.DeviceId;
            return "all";
        }

        private PendingTier3Approval? CreateTier3Approval(string clean, string lower, string reason)
        {
            if (lower.Contains("lock"))
            {
                return new PendingTier3Approval
                {
                    OriginalCommand = clean,
                    ActionSummary = "Lock Windows Workstation",
                    SafetyReason = reason,
                    ExecuteAsync = () => Task.FromResult(WindowsSystemController.ExecuteCommand("lock_pc", ""))
                };
            }
            var closeMatch = Regex.Match(clean, @"^(?:close|kill|quit|exit)\s+(.+)$", RegexOptions.IgnoreCase);
            if (closeMatch.Success)
            {
                var appTarget = closeMatch.Groups[1].Value.Trim();
                return new PendingTier3Approval
                {
                    OriginalCommand = clean,
                    ActionSummary = $"Close PC Application ({appTarget})",
                    SafetyReason = reason,
                    ExecuteAsync = () => Task.FromResult(WindowsSystemController.ExecuteCommand("close_app", appTarget))
                };
            }
            return new PendingTier3Approval
            {
                OriginalCommand = clean,
                ActionSummary = $"Blocked Unsafe Power/Disk Action ({clean})",
                SafetyReason = reason,
                ExecuteAsync = () => Task.FromResult("Destructive disk/shutdown commands are intentionally disabled by SWIFT Windows Companion safety policy.")
            };
        }

        private async Task<string?> QueryOllamaAsync(string modelName, string prompt)
        {
            try
            {
                var payload = JsonSerializer.Serialize(new
                {
                    model = modelName,
                    prompt = $"You are SWIFT Offline Windows Assistant. Answer concisely.\nUser: {prompt}",
                    stream = false
                });
                var resp = await _ollamaHttp.PostAsync(
                    "http://127.0.0.1:11434/api/generate",
                    new StringContent(payload, Encoding.UTF8, "application/json"));
                if (!resp.IsSuccessStatusCode) return null;
                var json = await resp.Content.ReadAsStringAsync();
                using var doc = JsonDocument.Parse(json);
                return doc.RootElement.TryGetProperty("response", out var r) ? r.GetString()?.Trim() : null;
            }
            catch
            {
                return null;
            }
        }

        private async Task<string?> TryQueryByokCloudModelAsync(string prompt)
        {
            if (_secretStore == null) return null;
            var geminiKey = _secretStore.GetSecret("GEMINI_API_KEY");
            if (!string.IsNullOrWhiteSpace(geminiKey))
            {
                try
                {
                    var url = $"https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key={Uri.EscapeDataString(geminiKey)}";
                    var body = JsonSerializer.Serialize(new
                    {
                        contents = new[] { new { parts = new[] { new { text = $"You are SWIFT Windows Companion Assistant. Answer concisely.\n{prompt}" } } } }
                    });
                    var resp = await _ollamaHttp.PostAsync(url, new StringContent(body, Encoding.UTF8, "application/json"));
                    if (resp.IsSuccessStatusCode)
                    {
                        using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync());
                        if (doc.RootElement.TryGetProperty("candidates", out var cands) && cands.GetArrayLength() > 0)
                        {
                            var text = cands[0].GetProperty("content").GetProperty("parts")[0].GetProperty("text").GetString();
                            if (!string.IsNullOrWhiteSpace(text)) return text.Trim();
                        }
                    }
                }
                catch { }
            }

            var openaiKey = _secretStore.GetSecret("OPENAI_API_KEY");
            if (!string.IsNullOrWhiteSpace(openaiKey))
            {
                try
                {
                    using var req = new HttpRequestMessage(HttpMethod.Post, "https://api.openai.com/v1/chat/completions");
                    req.Headers.Authorization = new System.Net.Http.Headers.AuthenticationHeaderValue("Bearer", openaiKey);
                    req.Content = new StringContent(JsonSerializer.Serialize(new
                    {
                        model = "gpt-4o-mini",
                        messages = new[]
                        {
                            new { role = "system", content = "You are SWIFT Windows Companion Assistant. Reply concisely." },
                            new { role = "user", content = prompt }
                        }
                    }), Encoding.UTF8, "application/json");
                    var resp = await _ollamaHttp.SendAsync(req);
                    if (resp.IsSuccessStatusCode)
                    {
                        using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync());
                        var text = doc.RootElement.GetProperty("choices")[0].GetProperty("message").GetProperty("content").GetString();
                        if (!string.IsNullOrWhiteSpace(text)) return text.Trim();
                    }
                }
                catch { }
            }
            return null;
        }

        public void SpeakIfEnabled(string text)
        {
            if (!_config.VoiceFeedbackEnabled || string.IsNullOrWhiteSpace(text)) return;
            var shortText = text.Split('\n').FirstOrDefault()?.Trim() ?? text;
            if (shortText.Length > 220) shortText = shortText[..220];
            _ = Task.Run(() =>
            {
                try
                {
                    var sapiType = Type.GetTypeFromProgID("SAPI.SpVoice");
                    if (sapiType != null)
                    {
                        dynamic? voice = Activator.CreateInstance(sapiType);
                        voice?.Speak(shortText, 1); // 1 = SVSFlagsAsync
                    }
                }
                catch
                {
                    // SAPI optional
                }
            });
        }

        private static LocalCommandResult OkLocal(string message) => new()
        {
            Handled = true,
            Succeeded = true,
            VisualStateHint = AssistantVisualState.Speaking,
            ResponseText = message
        };

        private static LocalCommandResult SummaryResult(MultiPhoneDispatchSummary summary) => new()
        {
            Handled = true,
            Succeeded = summary.SucceededCount > 0,
            VisualStateHint = summary.SucceededCount > 0 ? AssistantVisualState.Speaking : AssistantVisualState.Error,
            ResponseText = summary.ToReadableReport()
        };

        public void Dispose()
        {
            _probeHttp.Dispose();
            _ollamaHttp.Dispose();
        }
    }
}
