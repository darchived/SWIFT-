using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Net;
using System.Net.Http;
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
    /// Real Google Sign-In OAuth 2.0 PKCE Loopback + Firebase Auth token exchange for Windows Desktop.
    /// Matches the same Firebase project (gen-lang-client-0853499895) used by Android SWIFT,
    /// storing refresh tokens encrypted via Windows DPAPI and refreshing Firebase ID tokens automatically.
    /// </summary>
    public sealed class GoogleDesktopAuthService : IDisposable
    {
        private const string SecretRefreshToken = "SWIFT_AUTH_REFRESH_TOKEN";
        private const string SecretUid = "SWIFT_AUTH_UID";
        private const string SecretEmail = "SWIFT_AUTH_EMAIL";
        private const string SecretDisplayName = "SWIFT_AUTH_DISPLAY_NAME";
        private const string SecretDesktopClientSecret = "GOOGLE_DESKTOP_CLIENT_SECRET";

        private readonly CompanionConfig _config;
        private readonly DpapiSecretStore _secretStore;
        private readonly HttpClient _http = new() { Timeout = TimeSpan.FromSeconds(25) };

        public GoogleAuthSession CurrentSession { get; private set; } = new();
        public event Action<string, string>? LogEmitted;
        public event Action<GoogleAuthSession>? SessionChanged;

        public GoogleDesktopAuthService(CompanionConfig config, DpapiSecretStore secretStore)
        {
            _config = config;
            _secretStore = secretStore;
        }

        public bool HasSavedSession => !string.IsNullOrWhiteSpace(_secretStore.GetSecret(SecretRefreshToken));

        public async Task<(bool Ok, string Message, GoogleAuthSession Session)> RestoreSessionAsync()
        {
            var refreshToken = _secretStore.GetSecret(SecretRefreshToken);
            if (string.IsNullOrWhiteSpace(refreshToken))
            {
                CurrentSession = new GoogleAuthSession();
                return (false, "Not signed in yet.", CurrentSession);
            }

            var refreshed = await RefreshFirebaseIdTokenAsync(refreshToken);
            if (!refreshed.Ok)
            {
                LogEmitted?.Invoke("AUTH", $"Saved session expired or revoked: {refreshed.Message}");
                return (false, refreshed.Message, CurrentSession);
            }

            SessionChanged?.Invoke(CurrentSession);
            LogEmitted?.Invoke("AUTH", $"Restored Google session for {CurrentSession.Email} ({CurrentSession.Uid})");
            return (true, $"Signed in as {CurrentSession.Email}", CurrentSession);
        }

        public async Task<(bool Ok, string Message)> EnsureFreshIdTokenAsync()
        {
            if (CurrentSession.IsValid && !CurrentSession.NeedsRefresh)
            {
                return (true, "Valid token");
            }
            var refreshToken = !string.IsNullOrWhiteSpace(CurrentSession.RefreshToken)
                ? CurrentSession.RefreshToken
                : _secretStore.GetSecret(SecretRefreshToken);
            if (string.IsNullOrWhiteSpace(refreshToken))
            {
                return (false, "No Google session active.");
            }
            var res = await RefreshFirebaseIdTokenAsync(refreshToken);
            if (res.Ok) SessionChanged?.Invoke(CurrentSession);
            return res;
        }

        public async Task<(bool Ok, string Message, GoogleAuthSession Session)> SignInWithGoogleBrowserAsync(CancellationToken ct = default)
        {
            var clientId = _config.GoogleOAuthClientId?.Trim() ?? string.Empty;
            var apiKey = _config.FirebaseWebApiKey?.Trim() ?? string.Empty;
            if (string.IsNullOrWhiteSpace(clientId) || string.IsNullOrWhiteSpace(apiKey))
            {
                return (false, "Missing Google OAuth Client ID or Firebase Web API key configuration.", CurrentSession);
            }

            var codeVerifier = GenerateCodeVerifier();
            var codeChallenge = ComputeS256Challenge(codeVerifier);
            var expectedState = Convert.ToHexString(RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();

            using var loopbackListener = new TcpListener(IPAddress.Loopback, 0);
            loopbackListener.Start();
            var port = ((IPEndPoint)loopbackListener.LocalEndpoint).Port;
            var redirectUri = $"http://127.0.0.1:{port}/callback";

            var authUrl = "https://accounts.google.com/o/oauth2/v2/auth?" +
                          $"client_id={Uri.EscapeDataString(clientId)}" +
                          $"&redirect_uri={Uri.EscapeDataString(redirectUri)}" +
                          "&response_type=code" +
                          "&scope=" + Uri.EscapeDataString("openid email profile") +
                          $"&code_challenge={Uri.EscapeDataString(codeChallenge)}" +
                          "&code_challenge_method=S256" +
                          $"&state={Uri.EscapeDataString(expectedState)}" +
                          "&prompt=select_account";

            LogEmitted?.Invoke("AUTH", $"Opening Google Sign-In browser flow (loopback :{port})...");
            try
            {
                Process.Start(new ProcessStartInfo { FileName = authUrl, UseShellExecute = true });
            }
            catch (Exception ex)
            {
                return (false, $"Unable to open system browser for Google Sign-In: {ex.Message}", CurrentSession);
            }

            using var timeoutCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            timeoutCts.CancelAfter(TimeSpan.FromMinutes(3));

            string? authCode = null;
            string? oauthError = null;
            string? returnedState = null;

            try
            {
                while (!timeoutCts.IsCancellationRequested)
                {
                    using var client = await loopbackListener.AcceptTcpClientAsync(timeoutCts.Token);
                    using var stream = client.GetStream();
                    var requestLine = await ReadFirstRequestLineAsync(stream, timeoutCts.Token);
                    if (string.IsNullOrWhiteSpace(requestLine)) continue;

                    var parts = requestLine.Split(' ');
                    if (parts.Length < 2) continue;
                    var rawTarget = parts[1];
                    if (rawTarget.StartsWith("/favicon.ico", StringComparison.OrdinalIgnoreCase))
                    {
                        await WriteHtmlCallbackAsync(stream, 404, "Not found");
                        continue;
                    }

                    var queryIdx = rawTarget.IndexOf('?');
                    var queryMap = ParseQueryString(queryIdx >= 0 ? rawTarget[(queryIdx + 1)..] : string.Empty);
                    queryMap.TryGetValue("code", out authCode);
                    queryMap.TryGetValue("error", out oauthError);
                    queryMap.TryGetValue("state", out returnedState);

                    var okHtml = string.IsNullOrWhiteSpace(oauthError) && !string.IsNullOrWhiteSpace(authCode) && returnedState == expectedState;
                    var html = okHtml
                        ? BuildBrandedCallbackHtml("Signed in to SWIFT", "You can close this tab and return to SWIFT Companion on Windows.", true)
                        : BuildBrandedCallbackHtml("Google Sign-In Issue", oauthError ?? "Sign-in was cancelled or state mismatched.", false);
                    await WriteHtmlCallbackAsync(stream, okHtml ? 200 : 400, html);
                    break;
                }
            }
            catch (OperationCanceledException)
            {
                return (false, "Google Sign-In timed out waiting for browser redirect (3 minutes).", CurrentSession);
            }
            finally
            {
                try { loopbackListener.Stop(); } catch { }
            }

            if (!string.IsNullOrWhiteSpace(oauthError))
            {
                return (false, MapOAuthErrorToGuidance(oauthError), CurrentSession);
            }
            if (string.IsNullOrWhiteSpace(authCode) || returnedState != expectedState)
            {
                return (false, "Google Sign-In did not return a valid authorization code.", CurrentSession);
            }

            // Exchange Google authorization code for Google ID token
            var tokenForm = new Dictionary<string, string>
            {
                ["code"] = authCode,
                ["client_id"] = clientId,
                ["redirect_uri"] = redirectUri,
                ["code_verifier"] = codeVerifier,
                ["grant_type"] = "authorization_code"
            };
            var optionalClientSecret = _secretStore.GetSecret(SecretDesktopClientSecret);
            if (!string.IsNullOrWhiteSpace(optionalClientSecret))
            {
                tokenForm["client_secret"] = optionalClientSecret;
            }

            var tokenResp = await _http.PostAsync("https://oauth2.googleapis.com/token", new FormUrlEncodedContent(tokenForm), ct);
            var tokenJson = await tokenResp.Content.ReadAsStringAsync(ct);
            if (!tokenResp.IsSuccessStatusCode)
            {
                return (false, MapOAuthErrorToGuidance(tokenJson), CurrentSession);
            }

            using var tokenDoc = JsonDocument.Parse(tokenJson);
            var googleIdToken = tokenDoc.RootElement.TryGetProperty("id_token", out var idEl) ? idEl.GetString() : null;
            if (string.IsNullOrWhiteSpace(googleIdToken))
            {
                return (false, "Google OAuth succeeded but returned no id_token.", CurrentSession);
            }

            // Exchange Google id_token for Firebase Auth session in gen-lang-client-0853499895
            var firebaseUrl = $"https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp?key={Uri.EscapeDataString(apiKey)}";
            var idpBody = JsonSerializer.Serialize(new
            {
                postBody = $"id_token={googleIdToken}&providerId=google.com",
                requestUri = "http://localhost",
                returnIdpCredential = true,
                returnSecureToken = true
            });

            var fbResp = await _http.PostAsync(firebaseUrl, new StringContent(idpBody, Encoding.UTF8, "application/json"), ct);
            var fbJson = await fbResp.Content.ReadAsStringAsync(ct);
            if (!fbResp.IsSuccessStatusCode)
            {
                return (false, $"Firebase Google Sign-In failed (HTTP {(int)fbResp.StatusCode}): {ExtractFirebaseErrorMessage(fbJson)}", CurrentSession);
            }

            using var fbDoc = JsonDocument.Parse(fbJson);
            var root = fbDoc.RootElement;
            var idToken = root.TryGetProperty("idToken", out var t) ? t.GetString() ?? string.Empty : string.Empty;
            var refresh = root.TryGetProperty("refreshToken", out var r) ? r.GetString() ?? string.Empty : string.Empty;
            var uid = root.TryGetProperty("localId", out var u) ? u.GetString() ?? string.Empty : string.Empty;
            var email = root.TryGetProperty("email", out var em) ? em.GetString() ?? string.Empty : string.Empty;
            var displayName = root.TryGetProperty("displayName", out var dn) ? dn.GetString() ?? string.Empty : string.Empty;
            if (string.IsNullOrWhiteSpace(displayName))
            {
                displayName = root.TryGetProperty("fullName", out var fn) ? fn.GetString() ?? email : email;
            }
            var expiresInSec = root.TryGetProperty("expiresIn", out var exEl) && int.TryParse(exEl.GetString(), out var sec) ? sec : 3600;

            CurrentSession = new GoogleAuthSession
            {
                Uid = uid,
                Email = email,
                DisplayName = displayName,
                IdToken = idToken,
                RefreshToken = refresh,
                ExpiresAtUtc = DateTime.UtcNow.AddSeconds(expiresInSec)
            };

            PersistSessionToDpapi(CurrentSession);
            _config.PairedUserId = uid;
            _config.PairedEmail = email;
            CompanionConfigStore.Save(_config);
            SessionChanged?.Invoke(CurrentSession);
            LogEmitted?.Invoke("AUTH", $"Google Sign-In verified for {email} (UID {uid})");
            return (true, $"Signed in as {displayName} ({email})", CurrentSession);
        }

        public void SignOut()
        {
            _secretStore.SetSecret(SecretRefreshToken, string.Empty);
            _secretStore.SetSecret(SecretUid, string.Empty);
            _secretStore.SetSecret(SecretEmail, string.Empty);
            _secretStore.SetSecret(SecretDisplayName, string.Empty);
            CurrentSession = new GoogleAuthSession();
            _config.PairedUserId = string.Empty;
            _config.PairedEmail = string.Empty;
            CompanionConfigStore.Save(_config);
            SessionChanged?.Invoke(CurrentSession);
            LogEmitted?.Invoke("AUTH", "Signed out and cleared encrypted Windows DPAPI session tokens.");
        }

        private async Task<(bool Ok, string Message)> RefreshFirebaseIdTokenAsync(string refreshToken)
        {
            var apiKey = _config.FirebaseWebApiKey?.Trim() ?? string.Empty;
            if (string.IsNullOrWhiteSpace(apiKey))
            {
                return (false, "Missing Firebase Web API key.");
            }
            try
            {
                var url = $"https://securetoken.googleapis.com/v1/token?key={Uri.EscapeDataString(apiKey)}";
                var form = new Dictionary<string, string>
                {
                    ["grant_type"] = "refresh_token",
                    ["refresh_token"] = refreshToken
                };
                var resp = await _http.PostAsync(url, new FormUrlEncodedContent(form));
                var raw = await resp.Content.ReadAsStringAsync();
                if (!resp.IsSuccessStatusCode)
                {
                    return (false, $"Session refresh rejected (HTTP {(int)resp.StatusCode}): {ExtractFirebaseErrorMessage(raw)}");
                }
                using var doc = JsonDocument.Parse(raw);
                var root = doc.RootElement;
                var newIdToken = root.TryGetProperty("id_token", out var it) ? it.GetString() ?? string.Empty : string.Empty;
                var newRefresh = root.TryGetProperty("refresh_token", out var rt) ? rt.GetString() ?? refreshToken : refreshToken;
                var newUid = root.TryGetProperty("user_id", out var ui) ? ui.GetString() ?? _secretStore.GetSecret(SecretUid) : _secretStore.GetSecret(SecretUid);
                var expSec = root.TryGetProperty("expires_in", out var ei) && int.TryParse(ei.GetString(), out var s) ? s : 3600;

                var email = !string.IsNullOrWhiteSpace(CurrentSession.Email) ? CurrentSession.Email : _secretStore.GetSecret(SecretEmail);
                var displayName = !string.IsNullOrWhiteSpace(CurrentSession.DisplayName) ? CurrentSession.DisplayName : _secretStore.GetSecret(SecretDisplayName);

                // Hydrate email/displayName via Firebase Auth accounts:lookup if empty
                if ((string.IsNullOrWhiteSpace(email) || string.IsNullOrWhiteSpace(displayName)) && !string.IsNullOrWhiteSpace(newIdToken))
                {
                    try
                    {
                        var lookupResp = await _http.PostAsync(
                            $"https://identitytoolkit.googleapis.com/v1/accounts:lookup?key={Uri.EscapeDataString(apiKey)}",
                            new StringContent(JsonSerializer.Serialize(new { idToken = newIdToken }), Encoding.UTF8, "application/json"));
                        if (lookupResp.IsSuccessStatusCode)
                        {
                            using var ldoc = JsonDocument.Parse(await lookupResp.Content.ReadAsStringAsync());
                            if (ldoc.RootElement.TryGetProperty("users", out var users) && users.GetArrayLength() > 0)
                            {
                                var u0 = users[0];
                                if (u0.TryGetProperty("email", out var em)) email = em.GetString() ?? email;
                                if (u0.TryGetProperty("displayName", out var dn)) displayName = dn.GetString() ?? displayName;
                            }
                        }
                    }
                    catch { }
                }

                CurrentSession = new GoogleAuthSession
                {
                    Uid = newUid,
                    Email = email,
                    DisplayName = string.IsNullOrWhiteSpace(displayName) ? email : displayName,
                    IdToken = newIdToken,
                    RefreshToken = newRefresh,
                    ExpiresAtUtc = DateTime.UtcNow.AddSeconds(expSec)
                };
                PersistSessionToDpapi(CurrentSession);
                return (CurrentSession.IsValid, CurrentSession.IsValid ? "Session refreshed." : "Invalid refreshed session.");
            }
            catch (Exception ex)
            {
                return (false, $"Session refresh network error: {ex.Message}");
            }
        }

        private void PersistSessionToDpapi(GoogleAuthSession s)
        {
            _secretStore.SetSecret(SecretRefreshToken, s.RefreshToken);
            _secretStore.SetSecret(SecretUid, s.Uid);
            _secretStore.SetSecret(SecretEmail, s.Email);
            _secretStore.SetSecret(SecretDisplayName, s.DisplayName);
        }

        private static string MapOAuthErrorToGuidance(string raw)
        {
            if (raw.Contains("redirect_uri_mismatch", StringComparison.OrdinalIgnoreCase) ||
                raw.Contains("client_secret is missing", StringComparison.OrdinalIgnoreCase) ||
                raw.Contains("unauthorized_client", StringComparison.OrdinalIgnoreCase))
            {
                return "Google Cloud project 'gen-lang-client-0853499895' requires a Desktop App OAuth 2.0 Client ID (which supports localhost loopback redirects). Add a Desktop OAuth Client ID under Advanced Troubleshooting below and retry.";
            }
            return $"Google Sign-In error: {raw}";
        }

        private static string ExtractFirebaseErrorMessage(string raw)
        {
            try
            {
                using var doc = JsonDocument.Parse(raw);
                if (doc.RootElement.TryGetProperty("error", out var err) && err.TryGetProperty("message", out var msg))
                {
                    return msg.GetString() ?? raw;
                }
            }
            catch { }
            return raw.Length > 200 ? raw[..200] : raw;
        }

        private static string GenerateCodeVerifier()
        {
            var bytes = RandomNumberGenerator.GetBytes(32);
            return Base64UrlEncode(bytes);
        }

        private static string ComputeS256Challenge(string verifier)
        {
            var hash = SHA256.HashData(Encoding.ASCII.GetBytes(verifier));
            return Base64UrlEncode(hash);
        }

        private static string Base64UrlEncode(byte[] bytes) =>
            Convert.ToBase64String(bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');

        private static async Task<string?> ReadFirstRequestLineAsync(NetworkStream stream, CancellationToken ct)
        {
            var buf = new byte[4096];
            var r = await stream.ReadAsync(buf.AsMemory(0, buf.Length), ct);
            if (r <= 0) return null;
            var text = Encoding.ASCII.GetString(buf, 0, r);
            var idx = text.IndexOf("\r\n", StringComparison.Ordinal);
            return idx > 0 ? text[..idx] : text;
        }

        private static Dictionary<string, string> ParseQueryString(string q)
        {
            var dict = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            foreach (var pair in q.Split('&', StringSplitOptions.RemoveEmptyEntries))
            {
                var eq = pair.IndexOf('=');
                if (eq > 0)
                {
                    var k = Uri.UnescapeDataString(pair[..eq].Replace('+', ' '));
                    var v = Uri.UnescapeDataString(pair[(eq + 1)..].Replace('+', ' '));
                    dict[k] = v;
                }
            }
            return dict;
        }

        private static async Task WriteHtmlCallbackAsync(NetworkStream stream, int code, string html)
        {
            var bytes = Encoding.UTF8.GetBytes(html);
            var head = Encoding.ASCII.GetBytes(
                $"HTTP/1.1 {code} {(code == 200 ? "OK" : "Error")}\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                $"Content-Length: {bytes.Length}\r\n" +
                "Connection: close\r\n\r\n");
            await stream.WriteAsync(head);
            await stream.WriteAsync(bytes);
            await stream.FlushAsync();
        }

        private static string BuildBrandedCallbackHtml(string title, string subtitle, bool ok)
        {
            var accent = ok ? "#22C55E" : "#EF4444";
            return $@"<!doctype html>
<html><head><meta charset='utf-8'><title>{title}</title></head>
<body style='margin:0;background:#0C0D0F;color:#F8FAFC;font-family:Segoe UI,sans-serif;display:flex;align-items:center;justify-content:center;height:100vh'>
<div style='background:#16171B;border:1px solid {accent};border-radius:18px;padding:34px 40px;max-width:420px;text-align:center'>
  <div style='width:58px;height:58px;margin:0 auto 16px;border-radius:50%;border:3px solid #38BDF8;display:flex;align-items:center;justify-content:center;font-weight:800;font-size:20px'>SW</div>
  <h2 style='margin:0 0 10px'>{title}</h2>
  <p style='margin:0;color:#989AA2;font-size:14px;line-height:1.5'>{subtitle}</p>
</div></body></html>";
        }

        public void Dispose() => _http.Dispose();
    }
}
