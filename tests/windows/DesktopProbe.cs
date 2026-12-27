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
        view.Width = 800;
        view.Height = 560;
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
        if (!view.IsAncestorOf(stack))
            return -1;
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
    static void WaitUntil(Func<bool> ready, string stage)
    {
        var timer = Stopwatch.StartNew();
        while (!ready())
        {
            if (timer.Elapsed.TotalSeconds > 40)
                throw new TimeoutException(stage);
            Pump();
        }
    }

    static object Finish(object operation)
    {
        var task = (System.Threading.Tasks.Task)operation;
        WaitUntil(() => task.IsCompleted, "asynchronous test");
        task.GetAwaiter().GetResult();
        return Read(task, "Result");
    }

    static string Control(string url, string action)
    {
        using (var client = new System.Net.WebClient { Proxy = null }) return client.DownloadString(
            url + "control/" + action);
    }

    static object Card(object service, string title)
    {
        return ((IList)Invoke(service, "GetLocalComicCards"))
            .Cast<object>()
            .First(c => (string)Read(c, "Title") == title);
    }

    static BitmapImage Page(object service, object book, int page, int width)
    {
        return (BitmapImage)Finish(Invoke(service, "LoadLocalPageBitmapAsync", Read(book, "Id"), page, width));
    }

    static void TestMargins(Assembly reader, object service, string root)
    {
        string dir = Path.Combine(root, "Borders");
        Directory.CreateDirectory(dir);
        byte[] data = Enumerable.Repeat((byte)255, 600 * 800 * 4).ToArray();
        for (int y = 80; y < 720; y++)
            for (int x = 60; x < 540; x++)
                data[(y * 600 + x) * 4] = 0;
        var bitmap = BitmapSource.Create(600, 800, 96, 96, System.Windows.Media.PixelFormats.Bgra32, null, data,
                                         600 * 4);
        var encoder = new PngBitmapEncoder();
        encoder.Frames.Add(BitmapFrame.Create(bitmap));
        using (var file = File.Create(Path.Combine(dir, "1.png"))) encoder.Save(file);
        Invoke(service, "AddWarehousePath", dir);
        object id = Read(Card(service, "Borders"), "Id");
        var original = (BitmapImage)Finish(Invoke(service, "LoadLocalReaderImage", id, 0, 0, false));
        var cropped = (BitmapImage)Finish(Invoke(service, "LoadLocalReaderImage", id, 0, 0, true));
        Check(original.PixelWidth == 600 && cropped.PixelWidth >= 480 && cropped.PixelWidth < 510 &&
                  cropped.PixelHeight < 750,
              "white margin control crops actual image " + cropped.PixelWidth + "x" + cropped.PixelHeight);
    }

    static void TestCloud(Assembly reader, string exe, string assets, string dir, int port)
    {
        string url = "http://127.0.0.1:" + port + "/windows/";
        Directory.CreateDirectory(dir);
        Control(url, "reset");
        var svc = reader.GetType("KomaComic.Windows.AppServices");
        var service = Activator.CreateInstance(svc, new object[] { exe, assets, dir });
        var defaults = Read(service, "ReaderDefaults");
        Set(defaults, "PrefetchPages", 0);
        Set(defaults, "Mode", "scroll");
        Set(defaults, "Spread", "single");
        var denied = new object[] { url, "", "", false };
        string error = (string)Invoke(service, "TestWebDav", denied);
        Check(!(bool)denied[3] && error.Contains("401"), "DAV 401 displayed");
        Func<string> scan = () => (string)Finish(Invoke(service, "SyncDavAsync", url, "fixture", "fixture"));
        Log(scan());
        var books = (IList)Invoke(service, "GetLocalComicCards");
        foreach (object book in books)
            Log("Indexed " + Read(book, "Title"));
        Check(books.Count == 8, "root, nested folder and document indexing");
        var folder = Card(service, "专辑 + A");
        string id = (string)Read(folder, "Id");
        Check((int)Invoke(service, "GetLocalPageCount", id) == 3, "DAV directory count");
        Check(Page(service, folder, 0, 340).PixelWidth == 96 && Page(service, folder, 1, 0).PixelWidth == 64,
              "natural order and encoded path");
        Page(service, folder, 0, 0);
        Check(Control(url, "count/专辑 + A/2.png") == "1", "cover and full page reuse one GET");
        foreach (string title in new[] { "Example", "Images", "Sample" })
        {
            object item = Card(service, title);
            int count = (int)Invoke(service, "GetLocalPageCount", Read(item, "Id"));
            var image = Page(service, item, 0, 0);
            Check(image != null && count == (title == "Example" ? 3 : 2) &&
                      (title == "Sample" ? image.PixelHeight > image.PixelWidth : image.PixelWidth == 96),
                  title + " page count and decoded first page");
        }
        var window = Activator.CreateInstance(reader.GetType("KomaComic.Windows.KomaMainWindow"),
                                              new object[] { service });
        Invoke(window, "OpenLocalComicInReader", folder);
        var view = (ScrollViewer)Get(window, "_readerScrollViewer");
        var stack = (StackPanel)Get(window, "_readerScrollStack");
        Settle(view, stack);
        ((Slider)Get(window, "_readerSeekSlider")).Value = 3;
        Settle(view, stack);
        int previous = Int32.MaxValue;
        foreach (string button in new[] { "_btnQUltra", "_btnQHigh", "_btnQSmooth" })
        {
            ((Button)Get(window, button)).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            Settle(view, stack);
            var frame = (BitmapSource)((Image)stack.Children[2]).Source;
            Check(frame != null && frame.PixelWidth < previous, button + " decoded width " + frame.PixelWidth);
            previous = frame.PixelWidth;
        }
        Invoke(window, "CloseReader");
        Check(Control(url, "count/专辑 + A/11.png") == "1", "changing quality reuses raw bytes");
        Control(url, "partial");
        Log(scan());
        Check((string)Read(Card(service, "专辑 + A"), "Id") == id, "503 retains stable ID");
        Control(url, "new");
        Log(scan());
        Check(Page(service, Card(service, "专辑 + A"), 0, 0).PixelWidth == 64,
              "new ETag reloads changed image");
        var reload = Activator.CreateInstance(svc, new object[] { exe, assets, dir });
        Check((string)Read(reload, "WebDavPass") == "fixture" &&
                  (int)Read(((IDictionary)Read(reload, "ComicPrefs"))[id], "LastPage") == 2,
              "DAV credential and reading position survive restart");
        Check(((IList)Invoke(reload, "GetLocalComicCards")).Count == 8, "persisted cloud catalog");
        Invoke(reload, "RescanLocalLibrary");
        Check(((IList)Invoke(reload, "GetLocalComicCards")).Count == 8, "local rescan preserves DAV");
        foreach (int n in new[] { 399, 401 })
        {
            var timer = Stopwatch.StartNew();
            Invoke(window, "OpenLocalComicInReader", Card(service, "Long" + n));
            WaitUntil(() => stack.Children.Count == n, "prepare long chapter");
            Settle(view, stack);
            int held = stack.Children.OfType<Image>().Count(x => x.Source != null);
            int gets = Int32.Parse(Control(url, "count/Long" + n + "/"));
            Check(held <= 3 && gets <= 3 && gets > 0, n + " pages, first view " + held + " held, " + gets +
                                                          " GET, " + timer.ElapsedMilliseconds + "ms");
            Invoke(window, "CloseReader");
        }
        Invoke(service, "DisconnectDav");
        Check(((IList)Invoke(service, "GetLocalComicCards")).Count == 0, "disconnect clears cloud index");
        var panel = (Grid)Get(window, "_viewWarehouse");
        ((TextBox)Get(window, "_webdavUrlBox")).Text = url;
        ((TextBox)Get(window, "_webdavUserBox")).Text = "fixture";
        ((PasswordBox)Get(window, "_webdavPassBox")).Password = "fixture";
        Set(service, "ActiveCollectionId", "col_all");
        FindAction(panel, "测试连接").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        WaitUntil(() => ((TextBlock)Get(window, "_webdavStatusText")).Text.Contains("连接成功"),
                  "WebDAV connection button");
        FindAction(panel, "保存并扫描").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        WaitUntil(() => !(bool)Get(window, "_scanningDav"), "WebDAV scan button");
        Check(((Panel)Get(window, "_collectionGrid")).Children.Count == 8, "WebDAV save button populates bookshelf");
        FindAction(panel, "断开仓库").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        Check(((Panel)Get(window, "_collectionGrid")).Children.Count == 0, "disconnect button refreshes bookshelf");
        TestDiscussion(reader, service, window, url);
    }

    static Button FindAction(DependencyObject node, string label)
    {
        var button = node as Button;
        if (button != null && (string)button.Content == label) return button;
        foreach (object item in LogicalTreeHelper.GetChildren(node))
        {
            if (!(item is DependencyObject)) continue;
            var result = FindAction((DependencyObject)item, label);
            if (result != null) return result;
        }
        return null;
    }

    static void TestDiscussion(Assembly reader, object service, object window, string url)
    {
        Invoke(service, "StartBackend");
        object runner = Get(window, "_jsRunner");
        try
        {
            var source = Activator.CreateInstance(reader.GetType("KomaComic.Windows.SourceItem"));
            Set(source, "Key", "fixture");
            Set(source, "Name", "Offline fixture");
            Set(source, "Enabled", true);
            Set(source, "CustomScript",
                "class Fixture extends ComicSource { comic = { " + "loadEp: async()=>({images:['" + url +
                    "root.png'],headers:{Authorization:'Basic Zml4dHVyZTpmaXh0dXJl'}})," +
                    ("loadChapterComments: async (id,ep,page)=>({comments:[{userName:'Reader',content:ep+' " +
                     "page '+page}],maxPage:2}) }; }"));
            ((IList)Read(service, "Sources")).Add(source);
            Invoke(runner, "InitializeAsync");
            Check((bool)Finish(Invoke(runner, "SupportsChapterComments", source)),
                  "WebView2 source exposes chapter comments");
            var card = Activator.CreateInstance(reader.GetType("KomaComic.Windows.ComicCardModel"));
            Set(card, "Uid", "fixture-post");
            Set(card, "SourceKey", "fixture");
            Set(card, "Id", "comic");
            Set(card, "Title", "Fixture");
            Type chapterType = reader.GetType("KomaComic.Windows.ChapterItem");
            var chapters = (IList)Activator.CreateInstance(
                typeof(System.Collections.Generic.List<>).MakeGenericType(chapterType));
            var chapter = Activator.CreateInstance(chapterType);
            Set(chapter, "Id", "ch1");
            Set(chapter, "Title", "Chapter 1");
            chapters.Add(chapter);
            Set(Read(service, "ReaderDefaults"), "Mode", "ltr");
            Set(Read(service, "ReaderDefaults"), "ShowCommentPage", true);
            Invoke(window, "StartOnlineReader", card, chapters, 0, 0);
            WaitUntil(() => (bool)Get(window, "_supportsComments") && (bool)Get(window, "_readerPageReady"),
                      "online fixture page");
            Invoke(window, "TurnReaderPage", 1);
            var posts = (StackPanel)Get(window, "_posts");
            WaitUntil(() => posts.Children.Count == 2, "comment page");
            Check(((TextBlock)posts.Children[1]).Text == "ch1 page 1",
                  "end-of-chapter discussion shows actual episode");
            ((Button)Get(window, "_newerPosts")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            WaitUntil(() => posts.Children.Count == 2, "next comments");
            Check(((TextBlock)posts.Children[1]).Text == "ch1 page 2", "next comment page");
            Invoke(window, "CloseReader");
        }
        finally
        {
            ((IDisposable)runner).Dispose();
            ((IDisposable)service).Dispose();
        }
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
            TestMargins(reader, service, test);
            if (args.Length > 2)
                TestCloud(reader, exe, assets, Path.Combine(test, "cloud"), Int32.Parse(args[2]));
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
