using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows.Forms;

namespace SwiftCompanion.Services
{
    /// <summary>
    /// Windows Desktop GUI Operator & Human Takeover Hold Coordinator
    /// (adapted from nanoMuse `computer/hands.py` & `agent/holds.py`).
    /// Uses Win32 SendInput + EnumWindows + virtual screen capture with automatic
    /// Hold pause when the user takes manual desktop control.
    /// </summary>
    public static class WindowsDesktopOperator
    {
        private static volatile bool _isHeldByUser;
        private static string _holdReason = string.Empty;

        public static event Action<bool, string>? HoldStateChanged;

        public static bool IsHeldByUser => _isHeldByUser;
        public static string HoldReason => _holdReason;

        public static void StartTakeoverHold(string reason = "Manual desktop takeover active")
        {
            _isHeldByUser = true;
            _holdReason = string.IsNullOrWhiteSpace(reason) ? "Manual desktop takeover active" : reason.Trim();
            HoldStateChanged?.Invoke(true, _holdReason);
        }

        public static void ReleaseHold()
        {
            _isHeldByUser = false;
            _holdReason = string.Empty;
            HoldStateChanged?.Invoke(false, string.Empty);
        }

        private static void EnsureNotHeld()
        {
            if (_isHeldByUser)
            {
                throw new InvalidOperationException($"Desktop automation is paused for user Hold: {_holdReason}");
            }
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct INPUT
        {
            public uint type;
            public InputUnion U;
        }

        [StructLayout(LayoutKind.Explicit)]
        private struct InputUnion
        {
            [FieldOffset(0)] public MOUSEINPUT mi;
            [FieldOffset(0)] public KEYBDINPUT ki;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct MOUSEINPUT
        {
            public int dx;
            public int dy;
            public uint mouseData;
            public uint dwFlags;
            public uint time;
            public IntPtr dwExtraInfo;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct KEYBDINPUT
        {
            public ushort wVk;
            public ushort wScan;
            public uint dwFlags;
            public uint time;
            public IntPtr dwExtraInfo;
        }

        private const uint INPUT_KEYBOARD = 1;
        private const uint KEYEVENTF_UNICODE = 0x0004;
        private const uint KEYEVENTF_KEYUP = 0x0002;
        private const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
        private const uint MOUSEEVENTF_LEFTUP = 0x0004;
        private const uint MOUSEEVENTF_RIGHTDOWN = 0x0008;
        private const uint MOUSEEVENTF_RIGHTUP = 0x0010;

        private delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);

        [DllImport("user32.dll")]
        private static extern bool SetCursorPos(int X, int Y);

        [DllImport("user32.dll")]
        private static extern void mouse_event(uint dwFlags, int dx, int dy, uint cButtons, UIntPtr dwExtraInfo);

        [DllImport("user32.dll", SetLastError = true)]
        private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

        [DllImport("user32.dll")]
        private static extern bool EnumWindows(EnumWindowsProc lpEnumFunc, IntPtr lParam);

        [DllImport("user32.dll")]
        private static extern bool IsWindowVisible(IntPtr hWnd);

        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        private static extern int GetWindowText(IntPtr hWnd, StringBuilder lpString, int nMaxCount);

        [DllImport("user32.dll")]
        private static extern bool SetForegroundWindow(IntPtr hWnd);

        public static string ClickAtNormalized(double normX, double normY, bool rightClick = false)
        {
            EnsureNotHeld();
            var bounds = SystemInformation.VirtualScreen;
            int targetX = bounds.Left + (int)Math.Round(Math.Clamp(normX, 0.0, 1.0) * bounds.Width);
            int targetY = bounds.Top + (int)Math.Round(Math.Clamp(normY, 0.0, 1.0) * bounds.Height);

            SetCursorPos(targetX, targetY);
            Thread.Sleep(25);
            if (rightClick)
            {
                mouse_event(MOUSEEVENTF_RIGHTDOWN, targetX, targetY, 0, UIntPtr.Zero);
                mouse_event(MOUSEEVENTF_RIGHTUP, targetX, targetY, 0, UIntPtr.Zero);
                return $"Right-clicked at ({targetX}, {targetY}).";
            }
            mouse_event(MOUSEEVENTF_LEFTDOWN, targetX, targetY, 0, UIntPtr.Zero);
            mouse_event(MOUSEEVENTF_LEFTUP, targetX, targetY, 0, UIntPtr.Zero);
            return $"Clicked at ({targetX}, {targetY}).";
        }

        public static string TypeUnicodeText(string text)
        {
            EnsureNotHeld();
            if (string.IsNullOrEmpty(text)) return "Nothing to type.";
            var inputs = new List<INPUT>(text.Length * 2);
            foreach (var ch in text)
            {
                inputs.Add(new INPUT
                {
                    type = INPUT_KEYBOARD,
                    U = new InputUnion
                    {
                        ki = new KEYBDINPUT { wVk = 0, wScan = ch, dwFlags = KEYEVENTF_UNICODE }
                    }
                });
                inputs.Add(new INPUT
                {
                    type = INPUT_KEYBOARD,
                    U = new InputUnion
                    {
                        ki = new KEYBDINPUT { wVk = 0, wScan = ch, dwFlags = KEYEVENTF_UNICODE | KEYEVENTF_KEYUP }
                    }
                });
            }
            SendInput((uint)inputs.Count, inputs.ToArray(), Marshal.SizeOf<INPUT>());
            return $"Typed {text.Length} character(s).";
        }

        public static string SendHotkey(string combo)
        {
            EnsureNotHeld();
            var parts = (combo ?? string.Empty).Split('+', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
            if (parts.Length == 0) return "No hotkey specified.";

            var vks = new List<ushort>();
            foreach (var p in parts)
            {
                var vk = p.ToLowerInvariant() switch
                {
                    "ctrl" or "control" => (ushort)0x11,
                    "alt" => (ushort)0x12,
                    "shift" => (ushort)0x10,
                    "win" or "meta" => (ushort)0x5B,
                    "enter" or "return" => (ushort)0x0D,
                    "esc" or "escape" => (ushort)0x1B,
                    "tab" => (ushort)0x09,
                    "space" => (ushort)0x20,
                    "backspace" => (ushort)0x08,
                    var s when s.Length == 1 && char.IsLetterOrDigit(s[0]) => (ushort)char.ToUpperInvariant(s[0]),
                    _ => (ushort)0
                };
                if (vk != 0) vks.Add(vk);
            }
            if (vks.Count == 0) return $"Unrecognized hotkey: {combo}";

            var inputs = new List<INPUT>();
            foreach (var vk in vks)
            {
                inputs.Add(new INPUT { type = INPUT_KEYBOARD, U = new InputUnion { ki = new KEYBDINPUT { wVk = vk } } });
            }
            for (int i = vks.Count - 1; i >= 0; i--)
            {
                inputs.Add(new INPUT { type = INPUT_KEYBOARD, U = new InputUnion { ki = new KEYBDINPUT { wVk = vks[i], dwFlags = KEYEVENTF_KEYUP } } });
            }
            SendInput((uint)inputs.Count, inputs.ToArray(), Marshal.SizeOf<INPUT>());
            return $"Dispatched hotkey '{combo}'.";
        }

        public static List<string> ListVisibleWindows()
        {
            var titles = new List<string>();
            EnumWindows((hWnd, _) =>
            {
                if (!IsWindowVisible(hWnd)) return true;
                var sb = new StringBuilder(256);
                int len = GetWindowText(hWnd, sb, sb.Capacity);
                if (len > 0)
                {
                    var t = sb.ToString().Trim();
                    if (!string.IsNullOrWhiteSpace(t)) titles.Add(t);
                }
                return true;
            }, IntPtr.Zero);
            return titles;
        }

        public static bool FocusWindowByTitle(string titleFragment)
        {
            EnsureNotHeld();
            if (string.IsNullOrWhiteSpace(titleFragment)) return false;
            IntPtr matched = IntPtr.Zero;
            EnumWindows((hWnd, _) =>
            {
                if (!IsWindowVisible(hWnd)) return true;
                var sb = new StringBuilder(256);
                if (GetWindowText(hWnd, sb, sb.Capacity) > 0 &&
                    sb.ToString().Contains(titleFragment, StringComparison.OrdinalIgnoreCase))
                {
                    matched = hWnd;
                    return false;
                }
                return true;
            }, IntPtr.Zero);
            return matched != IntPtr.Zero && SetForegroundWindow(matched);
        }

        public static (string Base64Png, int Width, int Height) CaptureDesktopPngBase64()
        {
            var bounds = SystemInformation.VirtualScreen;
            using var bmp = new Bitmap(bounds.Width, bounds.Height, PixelFormat.Format32bppArgb);
            using var g = Graphics.FromImage(bmp);
            g.CopyFromScreen(bounds.Left, bounds.Top, 0, 0, bounds.Size);
            using var ms = new MemoryStream();
            bmp.Save(ms, ImageFormat.Png);
            return (Convert.ToBase64String(ms.ToArray()), bounds.Width, bounds.Height);
        }
    }
}
