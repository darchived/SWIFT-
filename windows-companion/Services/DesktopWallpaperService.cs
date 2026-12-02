using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

namespace SwiftCompanion.Services
{
    public enum WallpaperPreset
    {
        UltronAmberGrid,
        JarvisCyberHorizon,
        EmeraldOrbital,
        MidnightVioletCore
    }

    /// <summary>
    /// Video 2 inspired Windows Desktop Wallpaper Studio:
    /// - Reads current desktop wallpaper via SystemParametersInfoW(SPI_GETDESKWALLPAPER)
    /// - Generates crisp procedural 1920x1080 holographic/scenic wallpapers with System.Drawing
    /// - Applies chosen preset or custom local image via SPI_SETDESKWALLPAPER
    /// - Restores user's original wallpaper cleanly on demand
    /// </summary>
    public sealed class DesktopWallpaperService
    {
        private const uint SPI_SETDESKWALLPAPER = 0x0014;
        private const uint SPI_GETDESKWALLPAPER = 0x0073;
        private const uint SPIF_UPDATEINIFILE = 0x01;
        private const uint SPIF_SENDCHANGE = 0x02;

        [DllImport("user32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern bool SystemParametersInfoW(
            uint uiAction,
            uint uiParam,
            string? pvParam,
            uint fWinIni);

        [DllImport("user32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern bool SystemParametersInfoW(
            uint uiAction,
            uint uiParam,
            StringBuilder pvParam,
            uint fWinIni);

        private readonly string _wallpaperDir;
        private readonly string _backupPathFile;
        private string? _originalWallpaperPath;

        public DesktopWallpaperService()
        {
            var baseDir = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "SWIFTCompanion");
            _wallpaperDir = Path.Combine(baseDir, "Wallpapers");
            Directory.CreateDirectory(_wallpaperDir);
            _backupPathFile = Path.Combine(baseDir, "original_wallpaper_path.txt");
            SnapshotOriginalWallpaperIfNeeded();
        }

        public string GetCurrentWindowsWallpaperPath()
        {
            try
            {
                var sb = new StringBuilder(512);
                if (SystemParametersInfoW(SPI_GETDESKWALLPAPER, (uint)sb.Capacity, sb, 0))
                {
                    return sb.ToString().TrimEnd('\0');
                }
            }
            catch
            {
                // Ignore if running in restricted session
            }
            return string.Empty;
        }

        private void SnapshotOriginalWallpaperIfNeeded()
        {
            if (File.Exists(_backupPathFile))
            {
                _originalWallpaperPath = File.ReadAllText(_backupPathFile).Trim();
                return;
            }
            var current = GetCurrentWindowsWallpaperPath();
            if (!string.IsNullOrWhiteSpace(current))
            {
                _originalWallpaperPath = current;
                try { File.WriteAllText(_backupPathFile, current); } catch { }
            }
        }

        public (bool Ok, string Message) ApplyPreset(WallpaperPreset preset)
        {
            SnapshotOriginalWallpaperIfNeeded();
            var fileName = $"swift_wallpaper_{preset.ToString().ToLowerInvariant()}.png";
            var outPath = Path.Combine(_wallpaperDir, fileName);
            GenerateProceduralWallpaper(outPath, preset);
            return ApplyWallpaperFile(outPath, preset.ToString());
        }

        public (bool Ok, string Message) ApplyWallpaperFile(string filePath, string? label = null)
        {
            if (string.IsNullOrWhiteSpace(filePath) || !File.Exists(filePath))
            {
                return (false, $"Wallpaper file not found: {filePath}");
            }
            SnapshotOriginalWallpaperIfNeeded();
            var ok = SystemParametersInfoW(
                SPI_SETDESKWALLPAPER,
                0,
                filePath,
                SPIF_UPDATEINIFILE | SPIF_SENDCHANGE);
            var display = label ?? Path.GetFileName(filePath);
            return ok
                ? (true, $"Applied Windows desktop wallpaper: {display}")
                : (false, $"SystemParametersInfoW returned false (error {Marshal.GetLastWin32Error()}) while applying {display}.");
        }

        public (bool Ok, string Message) RestoreOriginalWallpaper()
        {
            var original = _originalWallpaperPath;
            if (string.IsNullOrWhiteSpace(original) && File.Exists(_backupPathFile))
            {
                original = File.ReadAllText(_backupPathFile).Trim();
            }
            if (string.IsNullOrWhiteSpace(original) || !File.Exists(original))
            {
                return (false, "Original wallpaper path was not recorded or no longer exists.");
            }
            return ApplyWallpaperFile(original, "Original Desktop Wallpaper");
        }

        private static void GenerateProceduralWallpaper(string outPath, WallpaperPreset preset)
        {
            const int width = 1920;
            const int height = 1080;

            var (bgTop, bgBottom, accentPrimary, accentSecondary) = preset switch
            {
                WallpaperPreset.UltronAmberGrid => (
                    Color.FromArgb(14, 11, 10),
                    Color.FromArgb(30, 17, 10),
                    Color.FromArgb(255, 122, 24),
                    Color.FromArgb(255, 192, 92)),
                WallpaperPreset.JarvisCyberHorizon => (
                    Color.FromArgb(7, 13, 24),
                    Color.FromArgb(14, 30, 52),
                    Color.FromArgb(56, 189, 248),
                    Color.FromArgb(125, 211, 252)),
                WallpaperPreset.EmeraldOrbital => (
                    Color.FromArgb(8, 18, 15),
                    Color.FromArgb(12, 34, 28),
                    Color.FromArgb(34, 197, 94),
                    Color.FromArgb(110, 231, 183)),
                _ => (
                    Color.FromArgb(14, 10, 26),
                    Color.FromArgb(26, 16, 48),
                    Color.FromArgb(168, 85, 247),
                    Color.FromArgb(216, 180, 254))
            };

            using var bmp = new Bitmap(width, height, PixelFormat.Format32bppArgb);
            using var g = Graphics.FromImage(bmp);
            g.SmoothingMode = SmoothingMode.AntiAlias;

            using (var bgBrush = new LinearGradientBrush(
                       new Rectangle(0, 0, width, height),
                       bgTop,
                       bgBottom,
                       LinearGradientMode.ForwardDiagonal))
            {
                g.FillRectangle(bgBrush, 0, 0, width, height);
            }

            // Perspective grid lines
            using (var gridPen = new Pen(Color.FromArgb(28, accentPrimary), 1.2f))
            {
                for (int x = 0; x <= width; x += 80)
                    g.DrawLine(gridPen, x, 0, x, height);
                for (int y = 0; y <= height; y += 80)
                    g.DrawLine(gridPen, 0, y, width, y);
            }

            var cx = width / 2f;
            var cy = height / 2f;

            // Core radial holographic glow
            using (var path = new GraphicsPath())
            {
                path.AddEllipse(cx - 460, cy - 460, 920, 920);
                using var pgb = new PathGradientBrush(path)
                {
                    CenterColor = Color.FromArgb(72, accentPrimary),
                    SurroundColors = new[] { Color.FromArgb(0, accentPrimary) }
                };
                g.FillPath(pgb, path);
            }

            // Concentric HUD arcs
            float[] radii = { 160f, 235f, 320f, 415f };
            float[] sweeps = { 240f, 195f, 275f, 150f };
            float[] starts = { 18f, 130f, 210f, 35f };
            for (int i = 0; i < radii.Length; i++)
            {
                var r = radii[i];
                var col = i % 2 == 0 ? accentPrimary : accentSecondary;
                using var ringPen = new Pen(Color.FromArgb(150 - i * 25, col), i == 1 ? 4f : 2.2f);
                g.DrawArc(ringPen, cx - r, cy - r, r * 2, r * 2, starts[i], sweeps[i]);
            }

            // Subtle crosshairs
            using (var axisPen = new Pen(Color.FromArgb(45, accentSecondary), 1.5f))
            {
                g.DrawLine(axisPen, cx - 520, cy, cx - 190, cy);
                g.DrawLine(axisPen, cx + 190, cy, cx + 520, cy);
                g.DrawLine(axisPen, cx, cy - 420, cx, cy - 190);
                g.DrawLine(axisPen, cx, cy + 190, cx, cy + 420);
            }

            bmp.Save(outPath, ImageFormat.Png);
        }
    }
}
