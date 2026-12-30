using System;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Effects;
using System.Windows.Media.Imaging;

namespace KomaComic.Windows
{
    // Keep native focus, modal results and routed commands. Animate the presentation only.
    internal static class GlassMotion
    {
        internal static bool Enabled { get { return UiTheme.IsGlassActive && !SystemParameters.HighContrast; } }
        internal static bool Moving { get { return Enabled && SystemParameters.ClientAreaAnimation; } }

        internal static void SetPalette(Application app, bool dark)
        {
            var plate = new LinearGradientBrush(
                dark ? Color.FromArgb(250, 46, 49, 56) : Color.FromArgb(252, 255, 255, 255),
                dark ? Color.FromArgb(250, 30, 33, 41) : Color.FromArgb(250, 244, 247, 252), 105);
            plate.Freeze();
            app.Resources["Brush.MenuPlate"] = plate;
            app.Resources["Brush.MenuRim"] = new SolidColorBrush(dark
                ? Color.FromArgb(66, 255, 255, 255) : Color.FromArgb(42, 26, 31, 47));
            app.Resources["Brush.SegmentTrack"] = new SolidColorBrush(dark
                ? Color.FromRgb(26, 30, 38) : Color.FromRgb(230, 233, 239));
        }

        private static DoubleAnimation Curve(double from, double to, int ms, int delay = 0, bool spring = false)
        {
            return new DoubleAnimation(from, to, TimeSpan.FromMilliseconds(ms))
            {
                BeginTime = TimeSpan.FromMilliseconds(delay),
                EasingFunction = spring
                    ? (IEasingFunction)new BackEase { Amplitude = .48, EasingMode = EasingMode.EaseOut }
                    : new CubicEase { EasingMode = EasingMode.EaseOut },
                FillBehavior = FillBehavior.Stop
            };
        }

        private static void Travel(TranslateTransform offset, double destination, bool animate)
        {
            double start = offset.X;
            offset.BeginAnimation(TranslateTransform.XProperty, null);
            offset.X = destination;
            if (animate && Moving && Math.Abs(destination - start) > .1)
                offset.BeginAnimation(TranslateTransform.XProperty, Curve(start, destination, 255, 0, true));
        }

        internal static void Reveal(FrameworkElement element, double scale = .976, double rise = 12,
                                    int delay = 0, Point? origin = null)
        {
            if (element == null || !Moving) return;
            var stretch = new ScaleTransform();
            var lift = new TranslateTransform();
            var transforms = new TransformGroup();
            transforms.Children.Add(stretch);
            transforms.Children.Add(lift);
            element.RenderTransformOrigin = origin ?? new Point(.5, .45);
            element.RenderTransform = transforms;
            // Keep delayed groups invisible until their transform starts, with no layout changes.
            var fade = new DoubleAnimationUsingKeyFrames { FillBehavior = FillBehavior.Stop };
            fade.KeyFrames.Add(new DiscreteDoubleKeyFrame(0, KeyTime.FromTimeSpan(TimeSpan.Zero)));
            if (delay > 0)
                fade.KeyFrames.Add(new DiscreteDoubleKeyFrame(0, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(delay))));
            fade.KeyFrames.Add(new EasingDoubleKeyFrame(1, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(155 + delay)),
                new CubicEase { EasingMode = EasingMode.EaseOut }));
            element.BeginAnimation(UIElement.OpacityProperty, fade);
            stretch.BeginAnimation(ScaleTransform.ScaleXProperty, Curve(scale, 1, 290, delay, true));
            stretch.BeginAnimation(ScaleTransform.ScaleYProperty, Curve(scale, 1, 290, delay, true));
            lift.BeginAnimation(TranslateTransform.YProperty, Curve(rise, 0, 260, delay));
        }

        internal static void Press(ButtonBase button)
        {
            var scale = new ScaleTransform(1, 1);
            button.RenderTransformOrigin = new Point(.5, .5);
            button.RenderTransform = scale;
            Action<bool> render = delegate(bool down)
            {
                if (!Moving)
                {
                    if (scale.ScaleX != 1 || scale.HasAnimatedProperties)
                    {
                        scale.BeginAnimation(ScaleTransform.ScaleXProperty, null);
                        scale.BeginAnimation(ScaleTransform.ScaleYProperty, null);
                        scale.ScaleX = scale.ScaleY = 1;
                    }
                    return;
                }
                double to = down ? .964 : 1;
                double prior = scale.ScaleX;
                scale.BeginAnimation(ScaleTransform.ScaleXProperty, null);
                scale.BeginAnimation(ScaleTransform.ScaleYProperty, null);
                scale.ScaleX = scale.ScaleY = to;
                DoubleAnimation motion = Curve(prior, to, down ? 86 : 235, 0, !down);
                scale.BeginAnimation(ScaleTransform.ScaleXProperty, motion);
                scale.BeginAnimation(ScaleTransform.ScaleYProperty, motion);
            };
            button.PreviewMouseLeftButtonDown += delegate { render(true); };
            button.PreviewMouseLeftButtonUp += delegate { render(false); };
            button.LostMouseCapture += delegate { render(false); };
            button.LostKeyboardFocus += delegate { render(false); };
            button.PreviewKeyDown += delegate(object s, KeyEventArgs e)
            {
                if (!e.IsRepeat && e.Key == Key.Space) render(true);
            };
            button.PreviewKeyUp += delegate(object s, KeyEventArgs e) { if (e.Key == Key.Space) render(false); };
        }

        internal static void Pulse(Button button)
        {
            if (!Moving) return;
            var body = button.Template.FindName("bd", button) as FrameworkElement;
            if (body != null) Reveal(body, .89, 0);
        }

        internal static void Toggle(CheckBox control)
        {
            RoutedEventHandler move = delegate
            {
                if (!control.IsLoaded || !Moving) return;
                var thumb = control.Template.FindName("knob", control) as FrameworkElement;
                if (thumb == null) return;
                var offset = thumb.RenderTransform as TranslateTransform;
                double from = (offset == null ? 0 : offset.X) + (control.IsChecked == true ? -20 : 20);
                offset = new TranslateTransform(from, 0);
                thumb.RenderTransform = offset;
                Travel(offset, 0, true);
            };
            control.Checked += move;
            control.Unchecked += move;
        }

        // Keyboard-accessible, mutually exclusive options with one moving highlight.
        internal static FrameworkElement Segments(string name, string[] labels, int initial,
                                                   Action<int> select, double width)
        {
            var rail = new Grid { Width = width, Height = 42, HorizontalAlignment = HorizontalAlignment.Left };
            var track = new Border { CornerRadius = new CornerRadius(21) };
            track.SetResourceReference(Border.BackgroundProperty, "Brush.SegmentTrack");
            rail.Children.Add(track);
            var offset = new TranslateTransform();
            var indicator = new Border
            {
                Height = 34, Width = width / labels.Length - 8, CornerRadius = new CornerRadius(17),
                HorizontalAlignment = HorizontalAlignment.Left, VerticalAlignment = VerticalAlignment.Center,
                RenderTransform = offset, IsHitTestVisible = false,
                Effect = new DropShadowEffect { BlurRadius = 5, ShadowDepth = 1, Opacity = .16, Direction = 270 }
            };
            indicator.SetResourceReference(Border.BackgroundProperty, "Brush.MenuPlate");
            rail.Children.Add(indicator);
            var group = new UniformGrid { Rows = 1, Columns = labels.Length };
            AutomationProperties.SetName(group, name);
            rail.Children.Add(group);
            int selected = initial < 0 ? 0 : initial;
            Action<bool> refresh = delegate(bool move)
            {
                Travel(offset, 4 + selected * width / labels.Length, move);
                for (int i = 0; i < group.Children.Count; i++)
                {
                    var option = (RadioButton)group.Children[i];
                    option.FontWeight = i == selected ? FontWeights.SemiBold : FontWeights.Normal;
                    option.SetResourceReference(Control.ForegroundProperty,
                        i == selected ? "Brush.NavActive" : "Brush.Text");
                }
            };
            for (int i = 0; i < labels.Length; i++)
            {
                int index = i;
                var radio = new RadioButton
                {
                    Content = labels[i], IsChecked = i == selected, FontSize = 13, Cursor = Cursors.Hand,
                    HorizontalContentAlignment = HorizontalAlignment.Center,
                    VerticalContentAlignment = VerticalAlignment.Center
                };
                var shell = new FrameworkElementFactory(typeof(Border));
                shell.SetValue(Border.CornerRadiusProperty, new CornerRadius(18));
                shell.SetValue(Border.BackgroundProperty, Brushes.Transparent);
                shell.SetValue(FrameworkElement.MarginProperty, new Thickness(2));
                var text = new FrameworkElementFactory(typeof(ContentPresenter));
                text.SetValue(FrameworkElement.HorizontalAlignmentProperty, HorizontalAlignment.Center);
                text.SetValue(FrameworkElement.VerticalAlignmentProperty, VerticalAlignment.Center);
                shell.AppendChild(text);
                var tpl = new ControlTemplate(typeof(RadioButton)) { VisualTree = shell };
                var hover = new Trigger { Property = UIElement.IsMouseOverProperty, Value = true };
                hover.Setters.Add(new Setter(UIElement.OpacityProperty, .76));
                tpl.Triggers.Add(hover);
                radio.Template = tpl;
                Press(radio);
                radio.Checked += delegate
                {
                    if (selected == index) return;
                    selected = index;
                    refresh(true);
                    select(index);
                };
                group.Children.Add(radio);
            }
            refresh(false);
            return rail;
        }

        // Menus have their own HWND. Keep their backing independent of the window they cover.
        private const string MenuStyle =
            "<Style xmlns='http://schemas.microsoft.com/winfx/2006/xaml/presentation' TargetType='ContextMenu'>" +
            "<Setter Property='SnapsToDevicePixels' Value='True'/>" +
            "<Setter Property='Template'><Setter.Value><ControlTemplate TargetType='ContextMenu'>" +
            "<Grid Margin='12,9,12,15' MinWidth='204' MaxWidth='410'>" +
            "<Grid.Effect><DropShadowEffect Color='#121824' ShadowDepth='3' BlurRadius='14' Opacity='.26' Direction='270'/></Grid.Effect>" +
            "<Grid Name='backdrop' IsHitTestVisible='False'/>" +
            "<Border Name='surface' CornerRadius='21' Padding='6' Background='{DynamicResource Brush.MenuPlate}' " +
            "BorderThickness='1' BorderBrush='{DynamicResource Brush.MenuRim}'>" +
            "<ScrollViewer VerticalScrollBarVisibility='Auto' HorizontalScrollBarVisibility='Disabled' CanContentScroll='True'>" +
            "<ItemsPresenter KeyboardNavigation.DirectionalNavigation='Cycle'/></ScrollViewer></Border></Grid></ControlTemplate></Setter.Value></Setter></Style>";
        private const string ItemStyle =
            "<Style xmlns='http://schemas.microsoft.com/winfx/2006/xaml/presentation' TargetType='MenuItem'>" +
            "<Setter Property='Foreground' Value='{DynamicResource Brush.Text}'/>" +
            "<Setter Property='Template'><Setter.Value><ControlTemplate TargetType='MenuItem'>" +
            "<Border Name='row' CornerRadius='14' MinHeight='39' Padding='14,7' Background='Transparent'>" +
            "<ContentPresenter ContentSource='Header' VerticalAlignment='Center' RecognizesAccessKey='True'/></Border>" +
            "<ControlTemplate.Triggers>" +
            "<Trigger Property='IsHighlighted' Value='True'><Setter TargetName='row' Property='Background' Value='{DynamicResource Brush.NavGlassSelected}'/></Trigger>" +
            "<Trigger Property='IsPressed' Value='True'><Setter TargetName='row' Property='Opacity' Value='.62'/></Trigger>" +
            "<Trigger Property='IsEnabled' Value='False'><Setter TargetName='row' Property='Opacity' Value='.45'/></Trigger>" +
            "</ControlTemplate.Triggers></ControlTemplate></Setter.Value></Setter></Style>";
        private static Style _menuStyle, _itemStyle;

        // A popup has a separate PresentationSource. Map through screen coordinates and
        // capture a bounded, content-only patch at open time, never on pointer movement.
        private static void SampleMenu(ContextMenu menu, FrameworkElement source)
        {
            if (!UiTheme.CanSample || menu.Template == null || source == null || !source.IsVisible || !LiquidGlassEffect.IsSupported ||
                PresentationSource.FromVisual(menu) == null) return;
            var panel = menu.Template.FindName("backdrop", menu) as Grid;
            var surface = menu.Template.FindName("surface", menu) as Border;
            if (panel == null || surface == null || panel.ActualWidth < 2 || panel.ActualHeight < 2) return;
            try
            {
                Point begin = source.PointFromScreen(panel.PointToScreen(new Point()));
                Point end = source.PointFromScreen(panel.PointToScreen(new Point(panel.ActualWidth, panel.ActualHeight)));
                Rect crop = new Rect(begin, end);
                if (crop.Width < 2 || crop.Height < 2) return;
                int w = Math.Min(200, Math.Max(8, (int)(crop.Width * .42)));
                int h = Math.Min(260, Math.Max(8, (int)(crop.Height * .42)));
                var brush = new VisualBrush(source) { AutoLayoutContent = false, Viewbox = crop,
                    ViewboxUnits = BrushMappingMode.Absolute, Stretch = Stretch.Fill };
                var drawing = new DrawingVisual();
                using (var dc = drawing.RenderOpen())
                {
                    var box = new Rect(0, 0, w, h);
                    dc.DrawRectangle((Brush)menu.FindResource("Brush.Bg"), null, box);
                    dc.DrawRectangle(brush, null, box);
                }
                var bitmap = new RenderTargetBitmap(w, h, 96, 96, PixelFormats.Pbgra32);
                bitmap.Render(drawing);
                bitmap.Freeze();
                var image = new Border { CornerRadius = new CornerRadius(21),
                    Background = new ImageBrush(bitmap) { Stretch = Stretch.Fill } };
                panel.Children.Add(image);
                panel.Children.Add(new LiquidGlassSurface(image, LiquidGlassPreset.ReaderDrawer, 21));
                surface.Background = Brushes.Transparent;
            }
            catch (InvalidOperationException) { panel.Children.Clear(); }
            catch (ArgumentException) { panel.Children.Clear(); }
        }

        internal static ContextMenu Menu(UIElement target = null, PlacementMode placement = PlacementMode.MousePoint,
                                         Func<FrameworkElement> sample = null)
        {
            var menu = new ContextMenu { Placement = placement };
            if (target != null) menu.PlacementTarget = target;
            if (!Enabled) return menu;
            menu.Style = _menuStyle ?? (_menuStyle = (Style)XamlReader.Parse(MenuStyle));
            menu.ItemContainerStyle = _itemStyle ?? (_itemStyle = (Style)XamlReader.Parse(ItemStyle));
            menu.Closed += delegate
            {
                if (menu.Template == null) return;
                var panel = menu.Template.FindName("backdrop", menu) as Grid;
                if (panel != null) panel.Children.Clear();
                var surface = menu.Template.FindName("surface", menu) as Border;
                if (surface != null) surface.SetResourceReference(Border.BackgroundProperty, "Brush.MenuPlate");
            };
            menu.Opened += delegate
            {
                if (sample != null) SampleMenu(menu, sample());
                if (!Moving) return;
                Point point = Mouse.GetPosition(menu);
                double x = point.X / Math.Max(1, menu.ActualWidth);
                double y = point.Y / Math.Max(1, menu.ActualHeight);
                var pivot = new Point(Math.Max(.05, Math.Min(.95, x)), Math.Max(.05, Math.Min(.95, y)));
                Reveal(menu, .76, 0, 0, pivot);
            };
            return menu;
        }

        internal static void InstallDialog(Window dialog)
        {
            if (!Enabled) return;
            dialog.MaxHeight = Math.Max(dialog.MinHeight, SystemParameters.WorkArea.Height - 24);
            dialog.MaxWidth = Math.Max(dialog.MinWidth, SystemParameters.WorkArea.Width - 24);
            dialog.ContentRendered += delegate
            {
                var content = dialog.Content as FrameworkElement;
                if (content == null || !dialog.IsVisible || !content.IsHitTestVisible || !Moving) return;
                Point source = Mouse.GetPosition(content);
                Reveal(content, .94, 10, 0, new Point(
                    Math.Max(.15, Math.Min(.85, source.X / Math.Max(1, content.ActualWidth))),
                    Math.Max(.15, Math.Min(.85, source.Y / Math.Max(1, content.ActualHeight)))));
            };
            // Respect handled key events and the dialog's own IsCancel / DialogResult semantics.
            dialog.KeyDown += delegate(object sender, KeyEventArgs e)
            {
                if (e.Key != Key.Escape || e.Handled || e.IsRepeat) return;
                e.Handled = true;
                Dismiss(dialog);
            };
        }

        internal static void Dismiss(Window dialog)
        {
            var content = dialog.Content as FrameworkElement;
            if (!dialog.IsVisible) return;
            if (!Moving || content == null) { dialog.Close(); return; }
            if (!content.IsHitTestVisible) return;
            content.IsHitTestVisible = false;
            var retreat = new ScaleTransform();
            content.RenderTransformOrigin = new Point(.5, .5);
            content.RenderTransform = retreat;
            var contract = Curve(1.0, .962, 120);
            retreat.BeginAnimation(ScaleTransform.ScaleXProperty, contract);
            retreat.BeginAnimation(ScaleTransform.ScaleYProperty, contract);
            var exit = Curve(content.Opacity, .30, 120);
            exit.Completed += delegate
            {
                content.IsHitTestVisible = true;
                if (dialog.IsVisible) dialog.Close();
            };
            content.BeginAnimation(UIElement.OpacityProperty, exit);
        }
    }
}
