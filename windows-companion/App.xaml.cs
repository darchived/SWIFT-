using System.Windows;
using System.Windows.Media;

namespace SwiftCompanion
{
    public partial class App : System.Windows.Application
    {
        public static void ApplySwiftTheme(bool isDark)
        {
            var res = Current?.Resources;
            if (res == null) return;

            if (isDark)
            {
                res["SwiftBgBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(12, 13, 15));          // #0C0D0F
                res["SwiftSurfaceBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(22, 23, 27));     // #16171B
                res["SwiftElevatedBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(31, 32, 38));    // #1F2026
                res["SwiftBorderBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(43, 45, 53));      // #2B2D35
                res["SwiftTextBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(255, 255, 255));     // #FFFFFF
                res["SwiftSecondaryTextBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(152, 154, 162)); // #989AA2
                res["SwiftMutedBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(94, 96, 106));      // #5E606A
            }
            else
            {
                res["SwiftBgBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(249, 250, 251));       // #F9FAFB
                res["SwiftSurfaceBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(255, 255, 255));  // #FFFFFF
                res["SwiftElevatedBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(243, 244, 246)); // #F3F4F6
                res["SwiftBorderBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(229, 231, 235));   // #E5E7EB
                res["SwiftTextBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(17, 24, 39));        // #111827
                res["SwiftSecondaryTextBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(107, 114, 128)); // #6B7280
                res["SwiftMutedBrush"] = new SolidColorBrush(System.Windows.Media.Color.FromRgb(156, 163, 175));
            }
        }
    }
}
