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
        SubtlePill,
        ToolbarPair
    }

    internal sealed class LiquidGlassEffect : ShaderEffect
    {
        private static readonly PixelShader SharedShader;
        private static readonly PixelShader PairShader;

        private static PixelShader LoadShader(string name)
        {
            try
            {
                if (!RenderCapability.IsPixelShaderVersionSupported(2, 0)) return null;
                using (var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream(name))
                {
                    if (stream == null) return null;
                    var shader = new PixelShader();
                    shader.SetStreamSource(stream);
                    shader.Freeze();
                    return shader;
                }
            }
            catch (Exception) { return null; }
        }

        static LiquidGlassEffect()
        {
            SharedShader = LoadShader("LiquidGlass_ps2.ps");
            PairShader = LoadShader("LiquidGlass_pair.ps");
        }

        public static bool IsSupported { get { return SharedShader != null; } }
        public static readonly DependencyProperty JunctionProperty =
            DependencyProperty.Register("Junction", typeof(Point4D), typeof(LiquidGlassEffect),
                new UIPropertyMetadata(new Point4D(0, 0, 1, .5), PixelShaderConstantCallback(7)));
        public Point4D Junction
        {
            get { return (Point4D)GetValue(JunctionProperty); }
            set { SetValue(JunctionProperty, value); }
        }

        public static readonly DependencyProperty InputProperty =
            RegisterPixelShaderSamplerProperty("Input", typeof(LiquidGlassEffect), 0, SamplingMode.Bilinear);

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

        public static readonly DependencyProperty SpreadProperty =
            DependencyProperty.Register("Spread", typeof(Point4D), typeof(LiquidGlassEffect),
                new UIPropertyMetadata(new Point4D(0, 0, 0, 0), PixelShaderConstantCallback(4)));

        public Point4D Spread
        {
            get { return (Point4D)GetValue(SpreadProperty); }
            set { SetValue(SpreadProperty, value); }
        }

        public static readonly DependencyProperty ToneProperty =
            DependencyProperty.Register("Tone", typeof(Point4D), typeof(LiquidGlassEffect),
                new UIPropertyMetadata(new Point4D(0, 0, 0, .77), PixelShaderConstantCallback(5)));

        public Point4D Tone
        {
            get { return (Point4D)GetValue(ToneProperty); }
            set { SetValue(ToneProperty, value); }
        }

        public static readonly DependencyProperty PrecompProperty =
            DependencyProperty.Register("Precomp", typeof(Point4D), typeof(LiquidGlassEffect),
                new UIPropertyMetadata(new Point4D(0.01, 0.01, 26.0, 26.0), PixelShaderConstantCallback(6)));

        public LiquidGlassEffect(bool paired = false)
        {
            if (SharedShader != null)
            {
                PixelShader = paired && PairShader != null ? PairShader : SharedShader;
                if (paired && PairShader != null) UpdateShaderValue(JunctionProperty);
                UpdateShaderValue(InputProperty);
                UpdateShaderValue(ElementMetricsProperty);
                UpdateShaderValue(OpticalParamsProperty);
                UpdateShaderValue(LightParamsProperty);
                UpdateShaderValue(TintColorVecProperty);
                UpdateShaderValue(SpreadProperty);
                UpdateShaderValue(ToneProperty);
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
    /// Koma WPF surface inspired by the public Liquid Glass demos:
    /// live VisualBrush backdrop sampling + optional Gaussian frost + GPU HLSL SDF
    /// a diffused core, a refractive shoulder, directional glints,
    /// inner depth shadow, floating elevation shadow, and pointer-reactive glint.
    /// </summary>
    internal sealed class LiquidGlassSurface : Grid
    {
        private readonly LiquidGlassPreset _preset;
        private readonly bool _forceDark;
        private readonly double _cornerRadius;
        private readonly bool _interactiveElastic;
        private double _join;
        private double _toolWidth;
        private double _gap;
        private double _offset, _travel;
        private static readonly DependencyProperty JoinProperty = DependencyProperty.Register(
            "Join", typeof(double), typeof(LiquidGlassSurface),
            new PropertyMetadata(0.0, (d, e) => ((LiquidGlassSurface)d).RenderPair((double)e.NewValue)));

        internal void ArrangePair(double tools, double gap, double offset)
        {
            _toolWidth = tools;
            _gap = gap;
            // Wheel deltas are often a full notch. Interpolate large steps without a frame subscription.
            double change = offset - _offset;
            _offset = offset;
            _travel = offset <= 0 ? 0 : Math.Max(0, Math.Min(96, _travel + change));
            double x = Math.Max(0, Math.Min(1, (_travel - 6) / 90));
            double next = x * x * (3 - 2 * x);
            bool animate = _glassActive && UiTheme.GlassCanMove && IsVisible;
            if (!animate) next = 0;
            if (Math.Abs((double)GetAnimationBaseValue(JoinProperty) - next) > .0001) {
                double previous = _join;
                BeginAnimation(JoinProperty, null);
                SetValue(JoinProperty, next);
                if (animate && Math.Abs(next - previous) > .12) {
                    BeginAnimation(JoinProperty, new DoubleAnimation(previous, next, TimeSpan.FromMilliseconds(118)) {
                        EasingFunction = new QuadraticEase { EasingMode = EasingMode.EaseOut },
                        FillBehavior = FillBehavior.Stop
                    });
                }
            }
            UpdatePair();
        }

        private void UpdatePair()
        {
            if (!_glassActive || _preset != LiquidGlassPreset.ToolbarPair || _toolWidth <= 0 ||
                ActualWidth <= _toolWidth + _gap || ActualHeight < 2) return;
            RenderPair((double)GetValue(JoinProperty));
        }

        private void RenderPair(double progress)
        {
            _join = progress;
            if (!_glassActive || _shaderEffect == null || ActualWidth <= _toolWidth + _gap ||
                ActualHeight < 2 || _toolWidth <= 0) return;
            double w = ActualWidth, h = ActualHeight;
            double radius = h * .5 - 2 * _join;
            double k = Math.Max(.001, radius * .82 * _join);
            _shaderEffect.Junction = new Point4D(w * .5 - _toolWidth - _gap * .5,
                (radius + _gap * .5) * (1 - _join), k, .5 / k);
            _shaderEffect.ElementMetrics = new Point4D(w, h, radius,
                1 / Math.Max(2, GetBevelWidth(_preset, w, h, radius)));
            _shaderEffect.Precomp = new Point4D(1 / w, 1 / h, w * .5 - radius, h * .5 - radius);
            ApplyShaderTuning(_darkActive);
        }
        private Visual _backdropSource;

        private readonly Grid _shadowWrapper;
        private readonly RadialGradientBrush _contact = new RadialGradientBrush(Colors.White, Color.FromArgb(0, 255, 255, 255)) {
            MappingMode = BrushMappingMode.Absolute, Opacity = 0
        };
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
        internal Action<bool> SetGroupInk;
        internal bool IsDarkPlate { get { return _darkActive; } }

        private bool _hasBarSample;
        private System.Windows.Threading.DispatcherTimer _confirmInk;

        private void ResetInkDelay()
        {
            if (_confirmInk != null) _confirmInk.Stop();
            _hasBarSample = false;
        }

        internal void RefreshInk()
        {
            if (!_glassActive || PageLight == null || !IsVisible || ActualWidth < 2) return;
            double light = PageLight(this);
            if (light < 0) {
                if (_confirmInk != null) _confirmInk.Stop();
                return;
            }
            bool group = SetGroupInk != null;
            bool dark = light > (group ? .76 : .73) ? false : light < (group ? .34 : .43) ? true : _darkActive;
            if (group) {
                if (dark == _darkActive) {
                    _hasBarSample = true;
                    if (_confirmInk != null) _confirmInk.Stop();
                    return;
                }
                if (_hasBarSample) {
                    if (_confirmInk == null) {
                        _confirmInk = new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromMilliseconds(160) };
                        _confirmInk.Tick += delegate { ResetInkDelay(); RefreshInk(); };
                    }
                    if (!_confirmInk.IsEnabled) _confirmInk.Start();
                    return;
                }
                _hasBarSample = true;
            }
            if (dark == _darkActive) return;
            _darkActive = dark;
            _shadowWrapper.Effect = CreateFloatingShadow(dark, _preset);
            SetInk(dark);
            ApplyShaderTuning(dark);
        }

        private void SetInk(bool dark)
        {
            if (PageLight == null) return;
            if (SetGroupInk != null) { SetGroupInk(dark); return; }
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

            _shaderEffect = LiquidGlassEffect.IsSupported ? new LiquidGlassEffect(preset == LiquidGlassPreset.ToolbarPair) : null;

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
            var pose = new TransformGroup();
            pose.Children.Add(_elasticScale);
            pose.Children.Add(_pull);
            _shadowWrapper.RenderTransform = pose;
            _shadowWrapper.Children.Add(_glassClipHost);
            // Keep local contact light out of the ps_2_0 pass and below sharp controls.
            _shadowWrapper.Children.Add(new Border {
                Background = _contact, CornerRadius = new CornerRadius(cornerRadius), IsHitTestVisible = false
            });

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
            IsVisibleChanged += delegate {
                if (IsVisible) { SyncBackdropBounds(true); RefreshInk(); }
            };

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
            ResetInkDelay();
            bool effectiveDark = _forceDark || dark;
            _darkActive = effectiveDark;
            SetInk(effectiveDark);
            bool useShader = glassEnabled && UiTheme.GlassAppearance != 2 && !SystemParameters.HighContrast && LiquidGlassEffect.IsSupported && _backdropSource != null;
            _glassActive = useShader;
            if (!_glassActive || !UiTheme.GlassCanMove) {
                ResetInteraction();
                StopTracking();
                if (_preset == LiquidGlassPreset.ToolbarPair) {
                    BeginAnimation(JoinProperty, null);
                    SetValue(JoinProperty, 0.0);
                }
            }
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
                ApplyFallbackStyling(effectiveDark);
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
                    UpdatePair();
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
            bool small = _preset == LiquidGlassPreset.ClearLens || _preset == LiquidGlassPreset.SubtlePill;
            bool airy = UiTheme.GlassAppearance == 1;
            Point4D size = _shaderEffect.ElementMetrics;
            double bevel = 1.0 / Math.Max(.001, size.W);
            double inset = bevel * (deep ? .54 : small ? .93 : .84) * (1 + .09 * _join);
            double spread = Math.Min(Math.Min(size.X, size.Y) * .13, deep ? 9 : small ? 3.5 : 6);
            double cover = (deep ? .90 : _preset == LiquidGlassPreset.ReaderCapsule ? .79 : .77)
                           - (airy ? deep ? .045 : .065 : 0);
            double slope = dark ? .36 : -.36;
            _shaderEffect.Tone = new Point4D(.213 * slope, .715 * slope, .072 * slope, dark ? cover - .36 : cover);
            _shaderEffect.Spread = new Point4D(spread * .83 / size.X, spread * .83 / size.Y,
                airy ? .54 : .78, deep ? .34 : .64);
            _shaderEffect.OpticalParams = new Point4D(inset * _reveal * (1 + .20 * _pressure), 0, 0, .82 + .18 * _pressure);
            _shaderEffect.TintColorVec = dark
                ? new Point4D(.055, .062, .078, 1)
                : new Point4D(.995, .996, 1, 1);
            UpdateLight();
        }

        private void UpdateLight()
        {
            if (_shaderEffect == null) return;
            double rest = .18 + .20 * _join;
            double energy = Math.Max(0, Math.Min(1, _pressure));
            double blend = _hovering ? .35 + energy * .31 : energy * .66;
            Point dir = ComputeLightDirection(rest + (_lightU - rest) * blend, .12 + (_lightV - .12) * blend);
            _shaderEffect.LightParams = new Point4D(dir.X, dir.Y, 0, 0);
            _contact.Center = _contact.GradientOrigin = new Point(_lightU * ActualWidth, _lightV * ActualHeight);
            _contact.RadiusX = _contact.RadiusY = 44 + 34 * energy;
            _contact.Opacity = _staticPress ? .09 : Math.Max(_hovering ? .04 : 0, energy * (_darkActive ? .085 : .15));
        }

        // TranslateTransform animations do not necessarily generate LayoutUpdated.
        private DateTime _trackUntil;
        private bool _tracking;
        internal void TrackTransition(int duration)
        {
            if (!_glassActive || !UiTheme.GlassCanMove) return;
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
            if (!IsVisible || DateTime.UtcNow >= _trackUntil) {
                StopTracking();
                RefreshInk();
            }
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

        private void ApplyFallbackStyling(bool dark)
        {
            if (SystemParameters.HighContrast)
            {
                // The child controls keep their palette. Pair their ink with the same
                // polarity even when Windows and the in-app appearance differ.
                _fallbackBorder.Background = dark ? Brushes.Black : Brushes.White;
                _fallbackBorder.BorderBrush = dark ? Brushes.White : Brushes.Black;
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
                case LiquidGlassPreset.ClearLens: return 2.5;
                case LiquidGlassPreset.SubtlePill: return 4;
                case LiquidGlassPreset.ReaderDrawer: return 18;
                case LiquidGlassPreset.ReaderCapsule: return 8;
                case LiquidGlassPreset.ToolbarPair: return 7.5;
                default: return 5.5;
            }
        }

        private static double GetBevelWidth(LiquidGlassPreset preset, double w, double h, double radius)
        {
            double limit = preset == LiquidGlassPreset.ReaderDrawer ? 17 : 11;
            return Math.Min(Math.Min(w, h) * .22, Math.Min(radius * .54, limit));
        }

        private static DropShadowEffect CreateFloatingShadow(bool dark, LiquidGlassPreset preset)
        {
            bool elevated = preset == LiquidGlassPreset.FloatingDock || preset == LiquidGlassPreset.ReaderCapsule || preset == LiquidGlassPreset.ClearLens;
            return new DropShadowEffect
            {
                Color = dark ? Color.FromRgb(2, 6, 14) : Color.FromRgb(23, 29, 39),
                BlurRadius = elevated ? 22 : 15,
                ShadowDepth = elevated ? 5 : 3,
                Direction = 270,
                Opacity = dark ? (elevated ? .31 : .23) : (elevated ? .16 : .105)
            };
        }

        // Only the backing field moves. Hit bounds, type and the caret stay still.
        private static readonly DependencyProperty PressureProperty = DependencyProperty.Register(
            "Pressure", typeof(double), typeof(LiquidGlassSurface),
            new PropertyMetadata(0.0, (d, e) => ((LiquidGlassSurface)d).RenderPressure((double)e.NewValue)));
        private readonly TranslateTransform _pull = new TranslateTransform();
        private double _pressure;
        private double _dragX, _dragY;
        private Point _origin;
        private bool _staticPress;

        private void RenderPressure(double value)
        {
            _pressure = Math.Max(-.15, Math.Min(1.12, value));
            double w = Math.Max(1, ActualWidth), h = Math.Max(1, ActualHeight);
            double response = _preset == LiquidGlassPreset.ReaderDrawer ? 0 : _pressure;
            double ex = Math.Min(3.8, w * .062) * response;
            double ey = Math.Min(3.8, h * .062) * response;
            _elasticScale.CenterX = w * (1 - _lightU);
            _elasticScale.CenterY = h * (1 - _lightV);
            _elasticScale.ScaleX = 1 + 2 * ex * (1 + .48 * Math.Abs(_dragX)) / w;
            _elasticScale.ScaleY = 1 + 2 * ey * (1 + .48 * Math.Abs(_dragY)) / h;
            _pull.X = ex * _dragX * .74;
            _pull.Y = ey * _dragY * .74;
            if (_glassActive) ApplyShaderTuning(_darkActive);
        }

        private void OnGlassMouseEnter(object sender, MouseEventArgs e)
        {
            if (!_glassActive || !UiTheme.GlassCanMove) return;
            _hovering = true;
            OnGlassMouseMove(sender, e);
            if (_interactiveElastic && !_pressed) AnimatePressure(.13, 130);
        }

        private void OnGlassMouseMove(object sender, MouseEventArgs e)
        {
            if (!_glassActive || (!_hovering && !_pressed) || ActualWidth < 2 || ActualHeight < 2) return;
            if (!UiTheme.GlassCanMove) return;
            Point pt = e.GetPosition(this);
            _lightU = Math.Max(0, Math.Min(1, pt.X / ActualWidth));
            _lightV = Math.Max(0, Math.Min(1, pt.Y / ActualHeight));
            if (_pressed) {
                _dragX = Math.Max(-1, Math.Min(1, (pt.X - _origin.X) / 36));
                _dragY = Math.Max(-1, Math.Min(1, (pt.Y - _origin.Y) / 36));
                RenderPressure(_pressure);
            } else UpdateLight();
        }

        private void OnGlassMouseLeave(object sender, MouseEventArgs e)
        {
            _hovering = false;
            if (!_glassActive) return;
            if (_pressed) SetContact(false);
            else if (UiTheme.GlassCanMove && Math.Abs(_pressure) > .001) AnimatePressure(0, 280);
            else ResetInteraction();
        }

        private void OnGlassPressDown(object sender, MouseButtonEventArgs e)
        {
            if (!_glassActive) return;
            _origin = e.GetPosition(this);
            _dragX = _dragY = 0;
            SetContact(true);
            OnGlassMouseMove(sender, e);
        }

        private void OnGlassPressUp(object sender, MouseButtonEventArgs e)
        {
            SetContact(false);
        }

        private void SetContact(bool pressed)
        {
            if (!_glassActive || _pressed == pressed) return;
            _pressed = pressed;
            if (!UiTheme.GlassCanMove) {
                _staticPress = pressed;
                _lightU = pressed ? .5 : .18;
                _lightV = pressed ? .5 : .12;
                UpdateLight();
                return;
            }
            AnimatePressure(pressed ? 1 : _hovering && _interactiveElastic ? .13 : 0, pressed ? 105 : 325);
        }

        private void AnimatePressure(double to, int duration)
        {
            double from = _pressed ? Math.Max(.22, _pressure) : _pressure;
            BeginAnimation(PressureProperty, null);
            SetValue(PressureProperty, to);
            IEasingFunction ease = duration >= 240
                ? (IEasingFunction)new BackEase { Amplitude = .87, EasingMode = EasingMode.EaseOut }
                : new CubicEase { EasingMode = EasingMode.EaseOut };
            BeginAnimation(PressureProperty, new DoubleAnimation(from, to, TimeSpan.FromMilliseconds(duration)) {
                FillBehavior = FillBehavior.Stop, EasingFunction = ease
            });
        }

        private void ResetInteraction()
        {
            ResetInkDelay();
            _hovering = _pressed = _staticPress = false;
            _dragX = _dragY = 0;
            _lightU = .18;
            _lightV = .12;
            BeginAnimation(PressureProperty, null);
            SetValue(PressureProperty, 0.0);
            RenderPressure(0);
            _contact.Opacity = 0;
        }
    }
}
