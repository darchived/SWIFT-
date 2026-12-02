using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Linq;
using System.Text.RegularExpressions;

namespace SwiftCompanion.Services
{
    public enum WindowsSentinelRisk
    {
        Low,
        Medium,
        High,
        Critical
    }

    public enum WindowsSentinelDecision
    {
        Allow,
        NeedApproval,
        Deny
    }

    public sealed class WindowsSentinelAuditRecord
    {
        public string Timestamp { get; set; } = DateTime.Now.ToString("HH:mm:ss");
        public string Action { get; set; } = string.Empty;
        public string Target { get; set; } = string.Empty;
        public WindowsSentinelRisk Risk { get; set; }
        public WindowsSentinelDecision Decision { get; set; }
        public string Outcome { get; set; } = string.Empty;
        public int RedactedSecrets { get; set; }
    }

    /// <summary>
    /// Windows Companion Sentinel Capability Gate & Secret Redactor
    /// (aligned with Android SwiftSentinelGate & Python swift-agent Sentinel).
    /// </summary>
    public static class WindowsSentinelGate
    {
        private static readonly HashSet<string> CriticalActions = new(StringComparer.OrdinalIgnoreCase)
        {
            "lock_pc", "close_app", "format_disk", "shutdown", "delete_file"
        };

        private static readonly HashSet<string> HighRiskActions = new(StringComparer.OrdinalIgnoreCase)
        {
            "desktop_click", "desktop_type", "desktop_hotkey", "open_app", "open_url", "clipboard_push"
        };

        private static readonly HashSet<string> MediumRiskActions = new(StringComparer.OrdinalIgnoreCase)
        {
            "desktop_screenshot", "desktop_windows", "volume_up", "volume_down", "mute",
            "media_play_pause", "media_next", "media_prev", "steam_big_picture"
        };

        private static readonly Regex[] SecretPatterns =
        {
            new(@"AIza[0-9A-Za-z\-_]{30,}", RegexOptions.Compiled),
            new(@"sk-[A-Za-z0-9\-_]{20,}", RegexOptions.Compiled),
            new(@"ghp_[A-Za-z0-9]{20,}", RegexOptions.Compiled),
            new(@"github_pat_[A-Za-z0-9_]{20,}", RegexOptions.Compiled),
            new(@"(?i)(bearer\s+)[A-Za-z0-9\-._~+/]+=*", RegexOptions.Compiled)
        };

        private static readonly ConcurrentDictionary<string, DateTime> ScopedGrantsUtc = new(StringComparer.OrdinalIgnoreCase);
        private static readonly List<WindowsSentinelAuditRecord> AuditHistory = new();
        private static readonly object AuditLock = new();

        public static event Action<WindowsSentinelAuditRecord>? AuditRecorded;

        public static WindowsSentinelRisk ClassifyRisk(string action, string target = "")
        {
            var act = (action ?? string.Empty).Trim().ToLowerInvariant();
            var tgt = (target ?? string.Empty).Trim().ToLowerInvariant();
            if (CriticalActions.Contains(act) || tgt.Contains("format") || tgt.Contains("wipe"))
                return WindowsSentinelRisk.Critical;
            if (HighRiskActions.Contains(act))
                return WindowsSentinelRisk.High;
            if (MediumRiskActions.Contains(act))
                return WindowsSentinelRisk.Medium;
            return WindowsSentinelRisk.Low;
        }

        public static (WindowsSentinelDecision Decision, WindowsSentinelRisk Risk, string Reason) Evaluate(
            string action,
            string target = "*",
            bool explicitlyConfirmed = false)
        {
            var cleanAct = (action ?? string.Empty).Trim().ToLowerInvariant();
            var cleanTgt = string.IsNullOrWhiteSpace(target) ? "*" : target.Trim().ToLowerInvariant();
            var risk = ClassifyRisk(cleanAct, cleanTgt);

            if (risk == WindowsSentinelRisk.Critical && !explicitlyConfirmed && !HasValidGrant(cleanAct, cleanTgt))
            {
                return (
                    WindowsSentinelDecision.NeedApproval,
                    risk,
                    $"Critical desktop action '{cleanAct}' targeting '{cleanTgt}' requires explicit approval."
                );
            }
            return (WindowsSentinelDecision.Allow, risk, "Allowed under SWIFT Windows Sentinel policy.");
        }

        public static void GrantOnce(string action, string target = "*")
        {
            var key = $"{(action ?? string.Empty).Trim().ToLowerInvariant()}::{(string.IsNullOrWhiteSpace(target) ? "*" : target.Trim().ToLowerInvariant())}";
            ScopedGrantsUtc[key] = DateTime.UtcNow.AddMinutes(5);
        }

        private static bool HasValidGrant(string action, string target)
        {
            var now = DateTime.UtcNow;
            var candidates = new[] { $"{action}::{target}", $"{action}::*" };
            foreach (var k in candidates)
            {
                if (ScopedGrantsUtc.TryGetValue(k, out var expiry) && expiry >= now)
                {
                    ScopedGrantsUtc.TryRemove(k, out _);
                    return true;
                }
            }
            return false;
        }

        public static (string Text, int Redactions) RedactSecrets(string input)
        {
            if (string.IsNullOrEmpty(input)) return (input ?? string.Empty, 0);
            var output = input;
            var count = 0;
            foreach (var rx in SecretPatterns)
            {
                output = rx.Replace(output, m =>
                {
                    count++;
                    return m.Groups.Count > 1 && m.Groups[1].Success
                        ? $"{m.Groups[1].Value}[REDACTED_SECRET]"
                        : "[REDACTED_SECRET]";
                });
            }
            return (output, count);
        }

        public static void RecordAudit(
            string action,
            string target,
            WindowsSentinelRisk risk,
            WindowsSentinelDecision decision,
            string rawOutcome)
        {
            var (clean, redactions) = RedactSecrets(rawOutcome ?? string.Empty);
            var rec = new WindowsSentinelAuditRecord
            {
                Action = action ?? string.Empty,
                Target = (target ?? string.Empty).Length > 96 ? target![..96] : (target ?? string.Empty),
                Risk = risk,
                Decision = decision,
                Outcome = clean.Length > 260 ? clean[..260] : clean,
                RedactedSecrets = redactions
            };
            lock (AuditLock)
            {
                AuditHistory.Insert(0, rec);
                if (AuditHistory.Count > 120) AuditHistory.RemoveAt(AuditHistory.Count - 1);
            }
            AuditRecorded?.Invoke(rec);
        }

        public static IReadOnlyList<WindowsSentinelAuditRecord> GetAuditSnapshot()
        {
            lock (AuditLock)
            {
                return AuditHistory.ToList();
            }
        }
    }
}
