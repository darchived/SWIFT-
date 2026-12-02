using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;

namespace SwiftCompanion.Helpers
{
    /// <summary>
    /// SWIFT Motion & Physics Helpers for WPF matching Android Motion.kt:
    /// - Press spring compression (btnBounce)
    /// - Hover card lift (cardLift)
    /// - Pop-in reveal (animPopIn)
    /// - Smooth page transition (slide + opacity fade)
    /// </summary>
    public static class SwiftMotion
    {
        public static void EnsureTransforms(UIElement element)
        {
            if (element.RenderTransform is TransformGroup group &&
                group.Children.Count >= 2 &&
                group.Children[0] is ScaleTransform &&
                group.Children[1] is TranslateTransform)
            {
                return;
            }
            var tg = new TransformGroup();
            tg.Children.Add(new ScaleTransform(1.0, 1.0));
            tg.Children.Add(new TranslateTransform(0.0, 0.0));
            element.RenderTransformOrigin = new System.Windows.Point(0.5, 0.5);
            element.RenderTransform = tg;
        }

        public static void AttachButtonBounce(FrameworkElement button)
        {
            EnsureTransforms(button);
            button.PreviewMouseLeftButtonDown += (_, _) => AnimateScale(button, 0.94, 110);
            button.PreviewMouseLeftButtonUp += (_, _) => AnimateScale(button, 1.0, 180, bouncy: true);
            button.MouseLeave += (_, _) => AnimateScale(button, 1.0, 160);
        }

        public static void AttachCardLift(FrameworkElement card)
        {
            EnsureTransforms(card);
            card.MouseEnter += (_, _) => AnimateScale(card, 1.02, 160);
            card.MouseLeave += (_, _) => AnimateScale(card, 1.0, 180);
        }

        public static void AnimatePopIn(FrameworkElement element, int delayMs = 0)
        {
            EnsureTransforms(element);
            element.Opacity = 0;
            if (element.RenderTransform is TransformGroup tg && tg.Children[0] is ScaleTransform scale)
            {
                scale.ScaleX = 0.88;
                scale.ScaleY = 0.88;
                var ease = new BackEase { EasingMode = EasingMode.EaseOut, Amplitude = 0.25 };
                var animScale = new DoubleAnimation(0.88, 1.0, TimeSpan.FromMilliseconds(260))
                {
                    BeginTime = TimeSpan.FromMilliseconds(delayMs),
                    EasingFunction = ease
                };
                scale.BeginAnimation(ScaleTransform.ScaleXProperty, animScale);
                scale.BeginAnimation(ScaleTransform.ScaleYProperty, animScale);
            }
            var fade = new DoubleAnimation(0.0, 1.0, TimeSpan.FromMilliseconds(220))
            {
                BeginTime = TimeSpan.FromMilliseconds(delayMs)
            };
            element.BeginAnimation(UIElement.OpacityProperty, fade);
        }

        public static void AnimatePageTransition(FrameworkElement page)
        {
            EnsureTransforms(page);
            page.Opacity = 0;
            if (page.RenderTransform is TransformGroup tg && tg.Children[1] is TranslateTransform translate)
            {
                translate.Y = 14;
                var slide = new DoubleAnimation(14, 0, TimeSpan.FromMilliseconds(240))
                {
                    EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut }
                };
                translate.BeginAnimation(TranslateTransform.YProperty, slide);
            }
            var fade = new DoubleAnimation(0.0, 1.0, TimeSpan.FromMilliseconds(220))
            {
                EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut }
            };
            page.BeginAnimation(UIElement.OpacityProperty, fade);
        }

        public static void AnimateBannerSlideDown(FrameworkElement banner)
        {
            EnsureTransforms(banner);
            banner.Opacity = 0;
            if (banner.RenderTransform is TransformGroup tg && tg.Children[1] is TranslateTransform translate)
            {
                translate.Y = -20;
                var slide = new DoubleAnimation(-20, 0, TimeSpan.FromMilliseconds(220))
                {
                    EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut }
                };
                translate.BeginAnimation(TranslateTransform.YProperty, slide);
            }
            banner.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(200)));
        }

        private static void AnimateScale(UIElement element, double to, int durationMs, bool bouncy = false)
        {
            EnsureTransforms(element);
            if (element.RenderTransform is TransformGroup tg && tg.Children[0] is ScaleTransform scale)
            {
                IEasingFunction ease = bouncy
                    ? new BackEase { EasingMode = EasingMode.EaseOut, Amplitude = 0.25 }
                    : new CubicEase { EasingMode = EasingMode.EaseOut };
                var anim = new DoubleAnimation(to, TimeSpan.FromMilliseconds(durationMs)) { EasingFunction = ease };
                scale.BeginAnimation(ScaleTransform.ScaleXProperty, anim);
                scale.BeginAnimation(ScaleTransform.ScaleYProperty, anim);
            }
        }
    }
}
