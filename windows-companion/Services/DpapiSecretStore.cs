using System;
using System.Collections.Generic;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace SwiftCompanion.Services
{
    /// <summary>
    /// Stores sensitive API keys and companion tokens encrypted under the current Windows user profile
    /// using Windows DPAPI (ProtectedData) — never stores plaintext keys on disk or in Firestore.
    /// </summary>
    public sealed class DpapiSecretStore
    {
        private readonly string _vaultPath;
        private readonly byte[] _entropy = Encoding.UTF8.GetBytes("SWIFT_COMPANION_V3_DPAPI_ENTROPY");

        public DpapiSecretStore(string? customDirectory = null)
        {
            var dir = customDirectory ?? Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "SWIFTCompanion");
            Directory.CreateDirectory(dir);
            _vaultPath = Path.Combine(dir, "swift_vault.dpapi");
        }

        public void SetSecret(string keyName, string secretValue)
        {
            var dict = LoadAllSecrets();
            if (string.IsNullOrWhiteSpace(secretValue))
            {
                dict.Remove(keyName);
            }
            else
            {
                dict[keyName] = secretValue.Trim();
            }
            SaveAllSecrets(dict);
        }

        public string GetSecret(string keyName)
        {
            var dict = LoadAllSecrets();
            return dict.TryGetValue(keyName, out var value) ? value : string.Empty;
        }

        public IReadOnlyDictionary<string, string> ListMaskedKeys()
        {
            var dict = LoadAllSecrets();
            var masked = new Dictionary<string, string>();
            foreach (var kv in dict)
            {
                var v = kv.Value;
                masked[kv.Key] = v.Length <= 6 ? "******" : $"{v[..3]}***{v[^3..]}";
            }
            return masked;
        }

        private Dictionary<string, string> LoadAllSecrets()
        {
            if (!File.Exists(_vaultPath)) return new Dictionary<string, string>();
            try
            {
                var protectedBytes = File.ReadAllBytes(_vaultPath);
                var rawBytes = ProtectedData.Unprotect(protectedBytes, _entropy, DataProtectionScope.CurrentUser);
                var json = Encoding.UTF8.GetString(rawBytes);
                return JsonSerializer.Deserialize<Dictionary<string, string>>(json) ?? new Dictionary<string, string>();
            }
            catch
            {
                return new Dictionary<string, string>();
            }
        }

        private void SaveAllSecrets(Dictionary<string, string> dict)
        {
            var json = JsonSerializer.Serialize(dict);
            var rawBytes = Encoding.UTF8.GetBytes(json);
            var protectedBytes = ProtectedData.Protect(rawBytes, _entropy, DataProtectionScope.CurrentUser);
            File.WriteAllBytes(_vaultPath, protectedBytes);
        }
    }
}
