using System;
using System.IO;
using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using System.Threading;
using System.Windows.Threading;
using System.Collections;
using System.Diagnostics;
using System.Linq;
using System.Windows.Media.Imaging;

public static class DesktopProbe
{
    static BindingFlags flags = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance;
    static object Get(object o, string n)
    {
        return o.GetType().GetField(n, flags).GetValue(o);
    }
    static object Read(object o, string n)
    {
        return o.GetType().GetProperty(n, flags).GetValue(o, null);
    }
    static void Set(object o, string n, object v)
    {
        o.GetType().GetProperty(n, flags).SetValue(o, v, null);
    }
    static object Invoke(object obj, string method, params object[] args)
    {
        return obj.GetType().GetMethod(method, flags).Invoke(obj, args);
    }
    static void Pump()
    {
        DispatcherFrame part = new DispatcherFrame();
        Dispatcher.CurrentDispatcher.BeginInvoke(DispatcherPriority.ApplicationIdle,
                                                 (Action)(delegate { part.Continue = false; }));
        Dispatcher.PushFrame(part);
        Thread.Sleep(12);
    }
    static void Layout(ScrollViewer view)
    {
        view.ApplyTemplate();
        view.Measure(new Size(800, 560));
        view.Arrange(new Rect(0, 0, 800, 560));
        view.UpdateLayout();
        Pump();
    }
    static void Log(string msg)
    {
        Console.WriteLine(msg);
        Console.Out.Flush();
    }
    static void Check(bool condition, string msg)
    {
        if (!condition)
            throw new Exception(msg);
        Log("PASS " + msg);
    }
    static int Position(ScrollViewer view, StackPanel stack)
    {
        for (int i = 0; i < stack.Children.Count; i++)
        {
            Image image = (Image)stack.Children[i];
            double top = image.TransformToAncestor(view).Transform(new Point(0, 0)).Y;
            if (top + image.ActualHeight > 0 && top < view.ViewportHeight)
                return i;
        }
        return -1;
    }
    static void Settle(ScrollViewer view, StackPanel stack)
    {
        Stopwatch timer = Stopwatch.StartNew();
        for (int tick = 0; timer.Elapsed.TotalSeconds < 15; tick++)
        {
            Layout(view);
            int current = Position(view, stack);
            if (tick > 12 && current >= 0 && ((Image)stack.Children[current]).Source != null)
                return;
        }
        throw new Exception("Reader timed out");
    }
    [STAThread]
    public static int Main(string[] args)
    {
        try
        {
            string work = Path.GetFullPath(args[0]);
            string test = Path.Combine(work, "session-" + Guid.NewGuid().ToString("N"));
            string dir = Path.Combine(test, "SampleBook");
            string data = Path.Combine(test, "data");
            string exe = Path.GetFullPath(args[1]);
            Directory.CreateDirectory(dir);
            Directory.CreateDirectory(data);
            string assets = Path.Combine(exe, "assets");
            string sample = Path.Combine(assets, "ic_koma_logo.png");
            int pages = 48;
            for (int i = 0; i < pages; i++)
                File.Copy(sample, Path.Combine(dir, i.ToString("000") + ".png"));
            Assembly reader = Assembly.LoadFrom(Path.Combine(exe, "KomaComic.exe"));
            var app = new Application();
            app.ShutdownMode = ShutdownMode.OnExplicitShutdown;
            SynchronizationContext.SetSynchronizationContext(
                new DispatcherSynchronizationContext(Dispatcher.CurrentDispatcher));
            Type svc = reader.GetType("KomaComic.Windows.AppServices");
            object service = Activator.CreateInstance(svc, new object[] { exe, assets, data });
            object defaults = Read(service, "ReaderDefaults");
            Set(defaults, "Mode", "scroll");
            Set(defaults, "PrefetchPages", 0);
            Set(defaults, "Quality", "smooth");
            reader.GetType("KomaComic.Windows.UiTheme")
                .GetMethod("ApplyTheme", BindingFlags.Public | BindingFlags.Static)
                .Invoke(null, new object[] { app, "dark", false });
            Invoke(service, "AddWarehousePath", dir);
            object book = ((IList)Invoke(service, "GetLocalComicCards"))[0];
            object window = Activator.CreateInstance(reader.GetType("KomaComic.Windows.KomaMainWindow"),
                                                     new object[] { service });
            Invoke(window, "OpenLocalComicInReader", book);
            ScrollViewer view = (ScrollViewer)Get(window, "_readerScrollViewer");
            StackPanel stack = (StackPanel)Get(window, "_readerScrollStack");
            object uid = Read(book, "Uid");
            Slider slider = (Slider)Get(window, "_readerSeekSlider");
            Settle(view, stack);
            int loaded = stack.Children.OfType<Image>().Count(i => i.Source != null);
            int refs = stack.Children.OfType<Image>().Count(i => i.Tag != null);
            Check(loaded > 0 && loaded < 5 && refs == loaded,
                  "48 pages, prefetch=0, decoded views=" + loaded + " image references=" + refs);
            view.ScrollToVerticalOffset(view.ScrollableHeight * 0.70);
            Settle(view, stack);
            int first = Position(view, stack);
            int model = (int)Get(window, "_readerPageIdx");
            int fraction = (int)Get(window, "_scrollOffset");
            Log("visible=" + (1 + first) + " model=" + (1 + model) + " slider=" + slider.Value +
                " offset=" + fraction);
            Check(first > 10 && model == first && slider.Value == first + 1, "scroll changes page and slider");
            Invoke(window, "CloseReader");
            object reload = Activator.CreateInstance(svc, new object[] { exe, assets, data });
            IDictionary prefs = (IDictionary)Read(reload, "ComicPrefs");
            Check(prefs.Contains(uid) && (int)Read(prefs[uid], "LastPage") == first,
                  "closed reader saved to disk");
            window = Activator.CreateInstance(reader.GetType("KomaComic.Windows.KomaMainWindow"),
                                              new object[] { reload });
            Invoke(window, "OpenLocalComicInReader", book);
            view = (ScrollViewer)Get(window, "_readerScrollViewer");
            stack = (StackPanel)Get(window, "_readerScrollStack");
            slider = (Slider)Get(window, "_readerSeekSlider");
            Settle(view, stack);
            Log("reopened visible=" + (1 + Position(view, stack)) + " model=" +
                (1 + (int)Get(window, "_readerPageIdx")) + " offset=" + Get(window, "_scrollOffset"));
            Check(Position(view, stack) == first && Math.Abs((int)Get(window, "_scrollOffset") - fraction) < 6,
                  "restored page and relative offset");
            slider.Value = 26;
            Settle(view, stack);
            Log("seek visible=" + (Position(view, stack) + 1) + " slider=" + slider.Value);
            Check(Position(view, stack) == 25 && slider.Value == 26, "slider jumps to page 26");
            Invoke(window, "CloseReader");
            object reloaded = Activator.CreateInstance(svc, new object[] { exe, assets, data });
            prefs = (IDictionary)Read(reloaded, "ComicPrefs");
            Check((int)Read(prefs[uid], "LastPage") == 25, "page 26 saved");
            Invoke(window, "OpenLocalComicInReader", book);
            Settle(view, stack);
            slider.Value = 15;
            Invoke(window, "CloseReader");
            reloaded = Activator.CreateInstance(svc, new object[] { exe, assets, data });
            prefs = (IDictionary)Read(reloaded, "ComicPrefs");
            Check((int)Read(prefs[uid], "LastPage") == 14, "close immediately after seek preserves page 15");
            Set(prefs[uid], "Mode", "ltr");
            Set(prefs[uid], "Spread", "single");
            window = Activator.CreateInstance(reader.GetType("KomaComic.Windows.KomaMainWindow"),
                                              new object[] { reloaded });
            Invoke(window, "OpenLocalComicInReader", book);
            for (int t = 0; t < 20; t++)
                Pump();
            Invoke(window, "TurnReaderPage", 1);
            for (int t = 0; t < 30; t++)
                Pump();
            Invoke(window, "CloseReader");
            reload = Activator.CreateInstance(svc, new object[] { exe, assets, data });
            prefs = (IDictionary)Read(reload, "ComicPrefs");
            Check((int)Read(prefs[uid], "LastPage") == 15, "ordinary page turn to 16 saved");
            Set(prefs[uid], "Mode", "scroll");
            Set(prefs[uid], "PrefetchPages", 4);
            window = Activator.CreateInstance(reader.GetType("KomaComic.Windows.KomaMainWindow"),
                                              new object[] { reload });
            Invoke(window, "OpenLocalComicInReader", book);
            view = (ScrollViewer)Get(window, "_readerScrollViewer");
            stack = (StackPanel)Get(window, "_readerScrollStack");
            slider = (Slider)Get(window, "_readerSeekSlider");
            Settle(view, stack);
            Check(Position(view, stack) == 15, "resume after switching to scroll with four-page prefetch");
            slider.Value = 42;
            slider.Value = 5;
            slider.Value = 29;
            Settle(view, stack);
            Check(Position(view, stack) == 28 && slider.Value == 29,
                  "rapid seeks stop at the last requested page");
            Check(stack.Children.OfType<Image>().Count(i => i.Source != null) <= 7,
                  "bounded active image references after seeks");
            Invoke(window, "CloseReader");
            Log("ALL PASSED Windows WPF");
            return 0;
        }
        catch (Exception ex)
        {
            Log("PROBE ERROR: " + ex.ToString());
            return 1;
        }
    }
}
