using System;
using System.Globalization;
using System.IO;
using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Imaging;

// Render an isolated Koma plate without starting the reader or opening a library.
// Ink is a reference swatch from v1.6.0. Glyphs and their shadows are not rendered.
static class GlassProbe
{
    static bool ramp;

    static Brush Ramp(byte input)
    {
        var rgb = new byte[180 * 4];
        for (int y = 0; y < 180; ++y) {
            int red = 16 + 4 * (input == 2 ? Math.Max(0, Math.Min(49, y - 65)) : input * 49);
            rgb[y * 4] = 110;
            rgb[y * 4 + 1] = (byte)(192 - Math.Round(.298 * red));
            rgb[y * 4 + 2] = (byte)red;
            rgb[y * 4 + 3] = 255;
        }
        return new ImageBrush(BitmapSource.Create(1, 180, 96, 96, PixelFormats.Bgra32, null, rgb, 4))
            { Stretch = Stretch.Fill };
    }

    static double Linear(byte c)
    {
        double v = c / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.Pow((v + 0.055) / 1.055, 2.4);
    }

    static double Luma(Color c)
    {
        return 0.2126 * Linear(c.R) + 0.7152 * Linear(c.G) + 0.0722 * Linear(c.B);
    }

    static void Sample(Grid host, Assembly app, string name, string preset, bool dark,
                       int w, int h, double radius, string ink)
    {
        const string ns = "KomaComic.Windows.";
        var source = new Border();
        var kind = Enum.Parse(app.GetType(ns + "LiquidGlassPreset", true), preset);
        Type type = app.GetType(ns + "LiquidGlassSurface", true);
        var plate = (Grid)Activator.CreateInstance(type, source, kind, radius, false, false);
        plate.Width = w;
        plate.Height = h;
        host.Children.Clear();
        host.Children.Add(source);
        host.Children.Add(plate);
        type.GetMethod("ApplyMaterialState").Invoke(plate, new object[] { dark, true });
        var fg = (Color)ColorConverter.ConvertFromString(ink);
        foreach (byte gray in ramp ? new byte[] { 0, 1, 2 } : new byte[] { 0, 128, 255 })
        {
            source.Background = ramp ? Ramp(gray) : new SolidColorBrush(Color.FromRgb(gray, gray, gray));
            host.Measure(new Size(360, 180));
            host.Arrange(new Rect(0, 0, 360, 180));
            host.UpdateLayout();
            type.GetMethod("SyncBackdropBounds").Invoke(plate, new object[] { true });
            bool live = (bool)type.GetField("_glassActive",
                BindingFlags.Instance | BindingFlags.NonPublic).GetValue(plate);
            if (!plate.IsVisible || live == name.StartsWith("2-"))
                throw new Exception("Unexpected glass / opaque state for " + name);
            var image = new RenderTargetBitmap(360, 180, 96, 96, PixelFormats.Pbgra32);
            image.Render(host);
            var p = new byte[4];
            if (ramp) {
                foreach (int row in new[] { 2, 4, 8, 25, 41, 45, 47 }) {
                    image.CopyPixels(new Int32Rect(180, 90 - h / 2 + row, 1, 1), p, 4, 0);
                    if (p[3] != 255) throw new Exception("Transparent ramp sample");
                    Console.WriteLine("{0},{1},{2}",gray,row,p[2]);
                }
                continue;
            }
            image.CopyPixels(new Int32Rect(180, 90, 1, 1), p, 4, 0);
            if (p[3] != 255) throw new Exception("Expected opaque composite.");
            Color bg = Color.FromRgb(p[2], p[1], p[0]);
            double x = Luma(bg) + 0.05, y = Luma(fg) + 0.05;
            Console.WriteLine(string.Format(CultureInfo.InvariantCulture,
                "{0},{1},#{2:X2}{3:X2}{4:X2},{5},{6:F2}", name, gray, bg.R, bg.G, bg.B,
                ink, Math.Max(x, y) / Math.Min(x, y)));
        }
    }

    [STAThread]
    static void Main(string[] args)
    {
        bool matrix = args.Length == 2 && args[1] == "--matrix";
        ramp = args.Length == 2 && args[1] == "--ramp";
        if (!ramp && !matrix && args.Length != 1) throw new ArgumentException("Pass an executable and optional --matrix or --ramp.");
        Assembly app = Assembly.LoadFrom(Path.GetFullPath(args[0]));
        // A hidden presentation source lets TransformToVisual resolve the backdrop.
        var options = new HwndSourceParameters("Koma glass probe", 360, 180) { WindowStyle = 0 };
        using (var hwnd = new HwndSource(options))
        {
            var host = new Grid { Width = 360, Height = 180 };
            hwnd.RootVisual = host;
            if (ramp) {
                Console.WriteLine("input,y,red");
                Sample(host, app, "translate", "ClearLens", true, 50, 50, 25, "#FFFFFF");
                return;
            }
            Console.WriteLine("case,gray,center,ink,contrast");
            if (matrix)
            {
                var mode = app.GetType("KomaComic.Windows.UiTheme", true).GetProperty("GlassAppearance");
                string[] names = { "dock", "search", "reader", "panel", "translate", "page" };
                string[] kinds = { "FloatingDock", "FrostedBar", "ReaderCapsule", "ReaderDrawer", "ClearLens", "SubtlePill" };
                int[,] dimensions = { {288,68,34}, {240,44,22}, {292,96,32}, {142,156,28}, {50,50,25}, {72,28,14} };
                for (int variant = 0; variant < 3; ++variant) {
                    mode.SetValue(null, variant, null);
                    for (int i = 0; i < names.Length; ++i)
                        foreach (bool dark in new[] { false, true })
                            Sample(host, app, variant + "-" + names[i] + (dark ? "-dark" : "-light"),
                                kinds[i], dark, dimensions[i,0], dimensions[i,1], dimensions[i,2],
                                dark ? "#E1EAF8" : "#151B26");
                }
                return;
            }
            Sample(host, app, "search-light", "FrostedBar", false, 240, 44, 22, "#151B26");
            Sample(host, app, "search-dark", "FrostedBar", true, 240, 44, 22, "#EEF2F8");
            Sample(host, app, "page", "SubtlePill", true, 72, 28, 14, "#E1EAF8");
            Sample(host, app, "translate", "ClearLens", true, 50, 50, 25, "#FFFFFF");
        }
    }
}
