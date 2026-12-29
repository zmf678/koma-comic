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
        foreach (byte gray in new byte[] { 0, 128, 255 })
        {
            source.Background = new SolidColorBrush(Color.FromRgb(gray, gray, gray));
            host.Measure(new Size(360, 180));
            host.Arrange(new Rect(0, 0, 360, 180));
            host.UpdateLayout();
            type.GetMethod("SyncBackdropBounds").Invoke(plate, new object[] { true });
            if (!plate.IsVisible || !(bool)type.GetField("_glassActive",
                    BindingFlags.Instance | BindingFlags.NonPublic).GetValue(plate))
                throw new Exception("No active ShaderEffect. Do not log fallback as glass.");
            var image = new RenderTargetBitmap(360, 180, 96, 96, PixelFormats.Pbgra32);
            image.Render(host);
            var p = new byte[4];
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
        if (args.Length != 1) throw new ArgumentException("Pass a local KomaComic.exe path.");
        Assembly app = Assembly.LoadFrom(Path.GetFullPath(args[0]));
        // A hidden presentation source lets TransformToVisual resolve the backdrop.
        var options = new HwndSourceParameters("Koma glass probe", 360, 180) { WindowStyle = 0 };
        using (var hwnd = new HwndSource(options))
        {
            var host = new Grid { Width = 360, Height = 180 };
            hwnd.RootVisual = host;
            Console.WriteLine("case,gray,center,ink,contrast");
            Sample(host, app, "search-light", "FrostedBar", false, 240, 44, 22, "#151B26");
            Sample(host, app, "search-dark", "FrostedBar", true, 240, 44, 22, "#EEF2F8");
            Sample(host, app, "page", "SubtlePill", true, 72, 28, 14, "#E1EAF8");
            Sample(host, app, "translate", "ClearLens", true, 50, 50, 25, "#FFFFFF");
        }
    }
}
