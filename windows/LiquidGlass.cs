using System;
using System.Collections.Generic;
using System.IO;
using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Effects;
using System.Windows.Media.Media3D;
using System.Windows.Shapes;

namespace KomaComic.Windows
{
    internal enum LiquidGlassPreset
    {
        FloatingDock,
        FrostedBar,
        ReaderCapsule,
        ReaderDrawer,
        ClearLens,
        SubtlePill
    }

    internal sealed class LiquidGlassEffect : ShaderEffect
    {
        private static readonly PixelShader SharedShader;
        private static readonly bool ShaderSupported;

        static LiquidGlassEffect()
        {
            try
            {
                if (RenderCapability.IsPixelShaderVersionSupported(2, 0))
                {
                    Assembly asm = Assembly.GetExecutingAssembly();
                    Stream stream = asm.GetManifestResourceStream("LiquidGlass_ps2.ps");
                    if (stream != null)
                    {
                        using (stream)
                        {
                            PixelShader ps = new PixelShader();
                            ps.SetStreamSource(stream);
                            ps.Freeze();
                            SharedShader = ps;
                            ShaderSupported = true;
                        }
                    }
                }
            }
            catch
            {
                ShaderSupported = false;
            }
        }

        public static bool IsSupported { get { return ShaderSupported && SharedShader != null; } }

        public static readonly DependencyProperty InputProperty =
            RegisterPixelShaderSamplerProperty("Input", typeof(LiquidGlassEffect), 0);

        public static readonly DependencyProperty ElementMetricsProperty =
            DependencyProperty.Register("ElementMetrics", typeof(Point4D), typeof(LiquidGlassEffect),
                new UIPropertyMetadata(new Point4D(100, 100, 24, 1.0 / 18.0), PixelShaderConstantCallback(0)));

        public static readonly DependencyProperty OpticalParamsProperty =
            DependencyProperty.Register("OpticalParams", typeof(Point4D), typeof(LiquidGlassEffect),
                new UIPropertyMetadata(new Point4D(6, 0, 0, 1), PixelShaderConstantCallback(1)));

        public static readonly DependencyProperty LightParamsProperty =
            DependencyProperty.Register("LightParams", typeof(Point4D), typeof(LiquidGlassEffect),
                new UIPropertyMetadata(new Point4D(-0.68, -0.73, 0.18, 0.12), PixelShaderConstantCallback(2)));

        public static readonly DependencyProperty TintColorVecProperty =
            DependencyProperty.Register("TintColorVec", typeof(Point4D), typeof(LiquidGlassEffect),
                new UIPropertyMetadata(new Point4D(0.10, 0.16, 0.28, 0.45), PixelShaderConstantCallback(3)));

        public static readonly DependencyProperty PrecompProperty =
            DependencyProperty.Register("Precomp", typeof(Point4D), typeof(LiquidGlassEffect),
                new UIPropertyMetadata(new Point4D(0.01, 0.01, 26.0, 26.0), PixelShaderConstantCallback(6)));

        public LiquidGlassEffect()
        {
            if (SharedShader != null)
            {
                PixelShader = SharedShader;
                UpdateShaderValue(InputProperty);
                UpdateShaderValue(ElementMetricsProperty);
                UpdateShaderValue(OpticalParamsProperty);
                UpdateShaderValue(LightParamsProperty);
                UpdateShaderValue(TintColorVecProperty);
                UpdateShaderValue(PrecompProperty);
            }
        }

        public Brush Input
        {
            get { return (Brush)GetValue(InputProperty); }
            set { SetValue(InputProperty, value); }
        }

        public Point4D ElementMetrics
        {
            get { return (Point4D)GetValue(ElementMetricsProperty); }
            set { SetValue(ElementMetricsProperty, value); }
        }

        public Point4D OpticalParams
        {
            get { return (Point4D)GetValue(OpticalParamsProperty); }
            set { SetValue(OpticalParamsProperty, value); }
        }

        public Point4D LightParams
        {
            get { return (Point4D)GetValue(LightParamsProperty); }
            set { SetValue(LightParamsProperty, value); }
        }

        public Point4D TintColorVec
        {
            get { return (Point4D)GetValue(TintColorVecProperty); }
            set { SetValue(TintColorVecProperty, value); }
        }

        public Point4D Precomp
        {
            get { return (Point4D)GetValue(PrecompProperty); }
            set { SetValue(PrecompProperty, value); }
        }

        public static Point4D ToVec(Color c, double alphaOverride = -1)
        {
            double a = alphaOverride >= 0 ? alphaOverride : (c.A / 255.0);
            return new Point4D(c.R / 255.0, c.G / 255.0, c.B / 255.0, a);
        }

    }

    internal static class LiquidGlassRegistry
    {
        private static readonly List<WeakReference> Surfaces = new List<WeakReference>();

        public static void Register(LiquidGlassSurface surface)
        {
            if (surface == null) return;
            PruneAndAdd(surface);
        }

        public static void RefreshAll(bool dark, bool glassEnabled)
        {
            for (int i = Surfaces.Count - 1; i >= 0; i--)
            {
                LiquidGlassSurface s = Surfaces[i].Target as LiquidGlassSurface;
                if (s == null) { Surfaces.RemoveAt(i); continue; }
                s.ApplyMaterialState(dark, glassEnabled);
            }
        }

        public static void InvalidateBackdrops()
        {
            for (int i = Surfaces.Count - 1; i >= 0; i--)
            {
                LiquidGlassSurface s = Surfaces[i].Target as LiquidGlassSurface;
                if (s == null) { Surfaces.RemoveAt(i); continue; }
                s.SyncBackdropBounds(true);
            }
        }

        private static void PruneAndAdd(LiquidGlassSurface surface)
        {
            for (int i = Surfaces.Count - 1; i >= 0; i--)
            {
                object t = Surfaces[i].Target;
                if (t == null) Surfaces.RemoveAt(i);
                else if (ReferenceEquals(t, surface)) return;
            }
            Surfaces.Add(new WeakReference(surface));
        }
    }

    /// <summary>
    /// Reusable WPF Liquid Glass surface implementing the WWDC25 optical model:
    /// live VisualBrush backdrop sampling + optional Gaussian frost + GPU HLSL SDF
    /// edge-only refraction, subtle bevel dispersion, Fresnel dual-rim specular,
    /// inner depth shadow, floating elevation shadow, and pointer-reactive glint.
    /// </summary>
    internal sealed class LiquidGlassSurface : Grid
    {
        private readonly LiquidGlassPreset _preset;
        private readonly bool _forceDark;
        private readonly double _cornerRadius;
        private readonly bool _interactiveElastic;
        private Visual _backdropSource;

        private readonly Grid _shadowWrapper;
        private readonly Grid _glassClipHost;
        private readonly Grid _blurClip;
        private readonly Rectangle _backdropRect;
        private readonly VisualBrush _backdropBrush;
        private readonly BlurEffect _preBlur;
        private readonly double _blurPad;
        private readonly LiquidGlassEffect _shaderEffect;
        private readonly Border _fallbackBorder;
        private readonly Border _contentHost;
        private readonly ScaleTransform _elasticScale;

        private Rect _lastBounds = Rect.Empty;
        private bool _glassActive;
        private bool _darkActive;
        private double _lightU = 0.18;
        private double _lightV = 0.12;
        private bool _hovering;
        internal Func<FrameworkElement, double> PageLight;

        internal void RefreshInk()
        {
            if (!_glassActive || PageLight == null || !IsVisible || ActualWidth < 2) return;
            double light = PageLight(this);
            if (light < 0) return;
            bool dark = light > .73 ? false : light < .43 ? true : _darkActive;
            if (dark == _darkActive) return;
            _darkActive = dark;
            SetInk(dark);
            ApplyShaderTuning(dark);
        }

        private void SetInk(bool dark)
        {
            if (PageLight == null) return;
            Brush ink = dark ? Brushes.White : new SolidColorBrush(Color.FromRgb(21, 27, 38));
            Button button = Child as Button;
            TextBlock text = Child as TextBlock;
            if (button != null) button.Foreground = ink;
            if (text != null) text.Foreground = ink;
        }

        public Border ContentHost { get { return _contentHost; } }

        public UIElement Child
        {
            get { return _contentHost.Child; }
            set { _contentHost.Child = value; }
        }

        public Thickness ContentPadding
        {
            get { return _contentHost.Padding; }
            set { _contentHost.Padding = value; }
        }

        public LiquidGlassSurface(
            Visual backdropSource,
            LiquidGlassPreset preset,
            double cornerRadius,
            bool forceDark = false,
            bool interactiveElastic = false)
        {
            _backdropSource = backdropSource;
            _preset = preset;
            _cornerRadius = cornerRadius;
            _forceDark = forceDark;
            _interactiveElastic = interactiveElastic;
            ClipToBounds = false;

            _elasticScale = new ScaleTransform(1.0, 1.0);
            if (_interactiveElastic)
            {
                RenderTransformOrigin = new Point(0.5, 0.5);
                RenderTransform = _elasticScale;
            }

            // 1. Fallback flat/classic themed plate (when GlassMaterial == false or no shader support)
            _fallbackBorder = new Border
            {
                CornerRadius = new CornerRadius(cornerRadius),
                BorderThickness = new Thickness(1),
                IsHitTestVisible = false
            };

            // 2. Live GPU Liquid Glass backdrop layer (padded Viewbox eliminates BlurEffect edge fade)
            double preBlurRadius = GetPreBlurRadius(preset);
            _blurPad = preBlurRadius > 0.1 ? (preBlurRadius + 8.0) : 0.0;

            _backdropBrush = new VisualBrush
            {
                Visual = backdropSource,
                Stretch = Stretch.Fill,
                ViewboxUnits = BrushMappingMode.Absolute,
                AutoLayoutContent = false
            };
            // A cached tile can outlive a scroll transform. Keep moving sources live.
            if (_preset == LiquidGlassPreset.FloatingDock)
                RenderOptions.SetCachingHint(_backdropBrush, CachingHint.Cache);

            _preBlur = new BlurEffect
            {
                Radius = preBlurRadius,
                KernelType = KernelType.Gaussian,
                RenderingBias = RenderingBias.Performance
            };

            _backdropRect = new Rectangle
            {
                Fill = _backdropBrush,
                Margin = new Thickness(-_blurPad),
                IsHitTestVisible = false
            };
            if (preBlurRadius > 0.1)
            {
                _backdropRect.Effect = _preBlur;
            }

            _shaderEffect = LiquidGlassEffect.IsSupported ? new LiquidGlassEffect() : null;

            // Inner clip confines the padded blurred rectangle to exact (0, 0, w, h) BEFORE ShaderEffect computes UV
            _blurClip = new Grid
            {
                ClipToBounds = true,
                IsHitTestVisible = false
            };
            _blurClip.Children.Add(_backdropRect);

            _glassClipHost = new Grid
            {
                ClipToBounds = true,
                IsHitTestVisible = false,
                SnapsToDevicePixels = false
            };
            _glassClipHost.Children.Add(_blurClip);
            if (_shaderEffect != null)
            {
                _glassClipHost.Effect = _shaderEffect;
            }

            // 3. Outer floating shadow wrapper around the opaque-alpha SDF glass silhouette
            _shadowWrapper = new Grid
            {
                ClipToBounds = false,
                IsHitTestVisible = false
            };
            _shadowWrapper.Children.Add(_glassClipHost);

            // 4. Crisp unblurred foreground content layer
            _contentHost = new Border
            {
                CornerRadius = new CornerRadius(cornerRadius),
                Background = Brushes.Transparent
            };

            Children.Add(_fallbackBorder);
            Children.Add(_shadowWrapper);
            Children.Add(_contentHost);

            Loaded += delegate { SyncBackdropBounds(true); };
            SizeChanged += delegate { SyncBackdropBounds(true); };
            LayoutUpdated += delegate {
                if (!_glassActive || !IsVisible) return;
                SyncBackdropBounds(false);
                RefreshInk();
            };
            IsVisibleChanged += delegate { if (IsVisible) SyncBackdropBounds(true); };

            MouseEnter += OnGlassMouseEnter;
            MouseMove += OnGlassMouseMove;
            MouseLeave += OnGlassMouseLeave;
            PreviewMouseLeftButtonDown += OnGlassPressDown;
            PreviewMouseLeftButtonUp += OnGlassPressUp;
            LostMouseCapture += delegate { SetContact(false); };
            LostKeyboardFocus += delegate { SetContact(false); };
            IsVisibleChanged += delegate { if (!IsVisible) ResetInteraction(); };
            Unloaded += delegate { ResetInteraction(); StopTracking(); };

            LiquidGlassRegistry.Register(this);
            ApplyMaterialState(UiTheme.IsDarkActive, UiTheme.IsGlassActive);
        }

        public void SetBackdropSource(Visual source)
        {
            _backdropSource = source;
            _backdropBrush.Visual = _glassActive ? source : null;
            SyncBackdropBounds(true);
        }

        public void ApplyMaterialState(bool dark, bool glassEnabled)
        {
            bool effectiveDark = _forceDark || dark;
            _darkActive = effectiveDark;
            SetInk(effectiveDark);
            bool useShader = glassEnabled && !SystemParameters.HighContrast && LiquidGlassEffect.IsSupported && _backdropSource != null;
            _glassActive = useShader;
            if (!_glassActive) { ResetInteraction(); StopTracking(); }
            _backdropBrush.Visual = useShader ? _backdropSource : null;

            if (useShader)
            {
                _shadowWrapper.Visibility = Visibility.Visible;
                _shadowWrapper.Effect = CreateFloatingShadow(effectiveDark, _preset);
                _fallbackBorder.Visibility = Visibility.Collapsed;
                ApplyShaderTuning(effectiveDark);
                SyncBackdropBounds(true);
            }
            else
            {
                _shadowWrapper.Visibility = Visibility.Collapsed;
                _shadowWrapper.Effect = null;
                _fallbackBorder.Visibility = Visibility.Visible;
                ApplyFallbackStyling(effectiveDark, glassEnabled);
            }
        }

        public void SyncBackdropBounds(bool force)
        {
            if (!_glassActive || _backdropSource == null || !IsVisible) return;
            double w = ActualWidth;
            double h = ActualHeight;
            if (w < 2.0 || h < 2.0) return;

            try
            {
                PresentationSource src = PresentationSource.FromVisual(this);
                PresentationSource bsrc = PresentationSource.FromVisual(_backdropSource);
                if (src == null || bsrc == null || !ReferenceEquals(src, bsrc)) return;

                GeneralTransform transform = TransformToVisual(_backdropSource);
                Rect bounds = transform.TransformBounds(new Rect(0, 0, w, h));
                if (double.IsNaN(bounds.X) || double.IsNaN(bounds.Y) || bounds.Width < 1 || bounds.Height < 1) return;

                if (!force &&
                    Math.Abs(bounds.X - _lastBounds.X) < 0.35 &&
                    Math.Abs(bounds.Y - _lastBounds.Y) < 0.35 &&
                    Math.Abs(bounds.Width - _lastBounds.Width) < 0.35 &&
                    Math.Abs(bounds.Height - _lastBounds.Height) < 0.35)
                {
                    return;
                }

                _lastBounds = bounds;
                // Expand viewbox by _blurPad on all sides to match _backdropRect negative margin
                _backdropBrush.Viewbox = new Rect(
                    bounds.X - _blurPad,
                    bounds.Y - _blurPad,
                    bounds.Width + _blurPad * 2.0,
                    bounds.Height + _blurPad * 2.0);

                if (_shaderEffect != null)
                {
                    double clampedR = Math.Min(_cornerRadius, Math.Min(w, h) * 0.5);
                    double bevel = GetBevelWidth(_preset, w, h, clampedR);
                    _blurClip.Clip = new RectangleGeometry(new Rect(0, 0, w, h));
                    _shaderEffect.ElementMetrics = new Point4D(w, h, clampedR, 1.0 / Math.Max(bevel, 2.0));
                    ApplyShaderTuning(_darkActive);
                    _shaderEffect.Precomp = new Point4D(1.0 / w, 1.0 / h, w * 0.5 - clampedR, h * 0.5 - clampedR);
                    _glassClipHost.Clip = new RectangleGeometry(new Rect(0, 0, w, h), clampedR, clampedR);
                }
            }
            catch
            {
                // Ignore transient visual tree detachments during layout transitions
            }
        }

        // Stable text polarity on large panels. The shader protects each pixel independently.
        private bool _pressed;
        private double _reveal = 1.0;
        private void ApplyShaderTuning(bool dark)
        {
            if (_shaderEffect == null) return;
            bool deep = _preset == LiquidGlassPreset.ReaderDrawer;
            double bevel = 1.0 / Math.Max(0.001, _shaderEffect.ElementMetrics.W);
            double inset = Math.Min(bevel * .88, _preset == LiquidGlassPreset.ClearLens ? 6.2 : deep ? 5 : 8);
            _shaderEffect.OpticalParams = new Point4D(inset * _reveal * (_pressed && SystemParameters.ClientAreaAnimation ? 1.14 : 1), dark ? 1 : 0,
                _pressed ? .11 : _hovering ? .045 : 0, _pressed ? 1.18 : 1.0);
            _shaderEffect.TintColorVec = dark
                ? new Point4D(.051, .067, .102, deep ? .91 : .725)
                : new Point4D(.98, .984, .996, deep ? .92 : .76);
            UpdateLight();
        }

        private void UpdateLight()
        {
            if (_shaderEffect == null) return;
            Point dir = ComputeLightDirection(_lightU, _lightV);
            _shaderEffect.LightParams = new Point4D(dir.X, dir.Y, _lightU, _lightV);
        }

        // TranslateTransform animations do not necessarily generate LayoutUpdated.
        private DateTime _trackUntil;
        private bool _tracking;
        internal void TrackTransition(int duration)
        {
            if (!_glassActive || !SystemParameters.ClientAreaAnimation) return;
            _trackUntil = DateTime.UtcNow.AddMilliseconds(duration + 40);
            if (_tracking) return;
            _tracking = true;
            CompositionTarget.Rendering += TrackFrame;
        }

        private void TrackFrame(object sender, EventArgs e)
        {
            SyncBackdropBounds(false);
            if (Math.Abs(_reveal - Opacity) > .002)
            {
                _reveal = Opacity;
                ApplyShaderTuning(_darkActive);
            }
            if (!IsVisible || DateTime.UtcNow >= _trackUntil) StopTracking();
        }

        private void StopTracking()
        {
            if (!_tracking) return;
            CompositionTarget.Rendering -= TrackFrame;
            _tracking = false;
        }

        private static Point ComputeLightDirection(double u, double v)
        {
            double dx = -0.32 + (u - 0.5) * 1.6;
            double dy = -0.40 + (v - 0.5) * 1.6;
            double len = Math.Sqrt(dx * dx + dy * dy);
            if (len < 0.001) return new Point(-0.68, -0.73);
            return new Point(dx / len, dy / len);
        }

        private void ApplyFallbackStyling(bool dark, bool glassEnabled)
        {
            if (SystemParameters.HighContrast && !_forceDark)
            {
                _fallbackBorder.Background = SystemColors.WindowBrush;
                _fallbackBorder.BorderBrush = SystemColors.WindowTextBrush;
            }
            else
            {
                _fallbackBorder.Background = new SolidColorBrush(dark
                    ? Color.FromRgb(27, 31, 39) : Color.FromRgb(249, 250, 252));
                _fallbackBorder.BorderBrush = new SolidColorBrush(dark
                    ? Color.FromArgb(54, 255, 255, 255) : Color.FromArgb(38, 23, 31, 44));
            }
            _fallbackBorder.Effect = null;
        }

        private static double GetPreBlurRadius(LiquidGlassPreset preset)
        {
            switch (preset)
            {
                case LiquidGlassPreset.ClearLens: return 4.5;
                case LiquidGlassPreset.ReaderDrawer: return 18;
                case LiquidGlassPreset.ReaderCapsule: return 12;
                default: return 9;
            }
        }

        private static double GetBevelWidth(LiquidGlassPreset preset, double w, double h, double radius)
        {
            return Math.Min(Math.Min(w, h) * .28, Math.Min(radius * .64, 13));
        }

        private static DropShadowEffect CreateFloatingShadow(bool dark, LiquidGlassPreset preset)
        {
            bool elevated = preset == LiquidGlassPreset.FloatingDock || preset == LiquidGlassPreset.ReaderCapsule || preset == LiquidGlassPreset.ClearLens;
            return new DropShadowEffect
            {
                Color = dark ? Color.FromRgb(2, 6, 14) : Color.FromRgb(23, 29, 39),
                BlurRadius = elevated ? 19 : 12,
                ShadowDepth = elevated ? 4 : 2,
                Direction = 270,
                Opacity = dark ? (elevated ? .38 : .27) : (elevated ? .20 : .14)
            };
        }

        private void OnGlassMouseEnter(object sender, MouseEventArgs e)
        {
            if (!_glassActive || !SystemParameters.ClientAreaAnimation) return;
            _hovering = true;
            ApplyShaderTuning(_darkActive);
            if (_interactiveElastic) AnimateElasticScale(1.016, 145);
        }

        private void OnGlassMouseMove(object sender, MouseEventArgs e)
        {
            if (!_glassActive || (!_hovering && !_pressed) || ActualWidth < 2 || ActualHeight < 2) return;
            if (!SystemParameters.ClientAreaAnimation) return;
            Point pt = e.GetPosition(this);
            _lightU = Math.Max(0.0, Math.Min(1.0, pt.X / ActualWidth));
            _lightV = Math.Max(0.0, Math.Min(1.0, pt.Y / ActualHeight));
            UpdateLight();
        }

        private void OnGlassMouseLeave(object sender, MouseEventArgs e)
        {
            _hovering = false;
            _lightU = .18;
            _lightV = .12;
            if (_glassActive) {
                SetContact(false);
                ApplyShaderTuning(_darkActive);
                if (_interactiveElastic && SystemParameters.ClientAreaAnimation) AnimateElasticScale(1.0, 200);
            }
        }

        private void OnGlassPressDown(object sender, MouseButtonEventArgs e)
        {
            OnGlassMouseMove(sender, e);
            SetContact(true);
        }

        private void OnGlassPressUp(object sender, MouseButtonEventArgs e)
        {
            SetContact(false);
        }

        private void SetContact(bool pressed)
        {
            if (!_glassActive || _pressed == pressed) return;
            // Reduced motion keeps the press state, without scaling or following the pointer.
            if (!SystemParameters.ClientAreaAnimation)
            {
                _pressed = pressed;
                _lightU = pressed ? .5 : .18;
                _lightV = pressed ? .5 : .12;
                ApplyShaderTuning(_darkActive);
                return;
            }
            _pressed = pressed;
            ApplyShaderTuning(_darkActive);
            if (_interactiveElastic) AnimateElasticScale(pressed ? .962 : _hovering ? 1.016 : 1.0, pressed ? 88 : 245);
        }

        private void ResetInteraction()
        {
            _hovering = _pressed = false;
            _lightU = .18;
            _lightV = .12;
            _elasticScale.BeginAnimation(ScaleTransform.ScaleXProperty, null);
            _elasticScale.BeginAnimation(ScaleTransform.ScaleYProperty, null);
            if (_glassActive) ApplyShaderTuning(_darkActive);
        }

        private void AnimateElasticScale(double target, int ms)
        {
            Duration d = new Duration(TimeSpan.FromMilliseconds(ms));
            TrackTransition(ms);
            IEasingFunction ease = ms > 200
                ? (IEasingFunction)new BackEase { Amplitude = .32, EasingMode = EasingMode.EaseOut }
                : new CubicEase { EasingMode = EasingMode.EaseOut };
            _elasticScale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(target, d) { EasingFunction = ease });
            _elasticScale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(target, d) { EasingFunction = ease });
        }
    }
}
