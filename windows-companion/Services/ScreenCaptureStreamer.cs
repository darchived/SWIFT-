using System;
using System.Drawing.Imaging;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Media.Imaging;

namespace SwiftCompanion.Services
{
    /// <summary>
    /// Captures local desktop JPEG frames for preview/streaming using GDI CopyFromScreen.
    /// Explicit start/stop lifecycle only — no silent background recording.
    /// </summary>
    public sealed class ScreenCaptureStreamer : IDisposable
    {
        private CancellationTokenSource? _cts;
        public bool IsCapturing { get; private set; }
        public long FramesCaptured { get; private set; }

        public event Action<BitmapImage, long>? FrameReady;

        public void Start(int fps = 6)
        {
            if (IsCapturing) return;
            IsCapturing = true;
            _cts = new CancellationTokenSource();
            var delayMs = Math.Max(80, 1000 / Math.Max(1, fps));

            _ = Task.Run(async () =>
            {
                while (!_cts.IsCancellationRequested)
                {
                    try
                    {
                        var jpegBytes = CapturePrimaryScreenJpeg(60L);
                        FramesCaptured++;
                        using var ms = new MemoryStream(jpegBytes);
                        var bmp = new BitmapImage();
                        bmp.BeginInit();
                        bmp.CacheOption = BitmapCacheOption.OnLoad;
                        bmp.StreamSource = ms;
                        bmp.EndInit();
                        bmp.Freeze();
                        FrameReady?.Invoke(bmp, FramesCaptured);
                    }
                    catch
                    {
                        // Skip individual frame errors on desktop transitions (e.g. UAC)
                    }
                    await Task.Delay(delayMs, _cts.Token).ConfigureAwait(false);
                }
            }, _cts.Token);
        }

        public void Stop()
        {
            IsCapturing = false;
            _cts?.Cancel();
        }

        public static byte[] CapturePrimaryScreenJpeg(long quality = 65L)
        {
            var bounds = System.Windows.Forms.Screen.PrimaryScreen?.Bounds ?? new System.Drawing.Rectangle(0, 0, 1280, 720);
            using var bitmap = new System.Drawing.Bitmap(bounds.Width, bounds.Height);
            using var graphics = System.Drawing.Graphics.FromImage(bitmap);
            graphics.CopyFromScreen(bounds.Location, System.Drawing.Point.Empty, bounds.Size);

            var encoder = GetJpegEncoder();
            using var ms = new MemoryStream();
            if (encoder != null)
            {
                using var ep = new EncoderParameters(1);
                ep.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, quality);
                bitmap.Save(ms, encoder, ep);
            }
            else
            {
                bitmap.Save(ms, ImageFormat.Jpeg);
            }
            return ms.ToArray();
        }

        private static ImageCodecInfo? GetJpegEncoder()
        {
            foreach (var codec in ImageCodecInfo.GetImageEncoders())
            {
                if (codec.FormatID == ImageFormat.Jpeg.Guid) return codec;
            }
            return null;
        }

        public void Dispose() => Stop();
    }
}
