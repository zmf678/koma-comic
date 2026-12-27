using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Xml.Linq;

namespace KomaComic.Windows
{
    internal sealed class DavFile
    {
        public string Url { get; set; }
        public string Version { get; set; }
        public long Length { get; set; }
        internal string Name;
        internal bool Directory;
    }

    internal sealed class DavClient
    {
        private readonly Uri _root;
        private readonly string _authorization;
        internal readonly string Owner;
        internal readonly string Root;
        private readonly string _scanId = Guid.NewGuid().ToString("N");

        internal DavClient(string url, string user, string password)
        {
            Uri uri;
            if (!Uri.TryCreate((url ?? "").Trim(), UriKind.Absolute, out uri) ||
                (uri.Scheme != "http" && uri.Scheme != "https") || uri.UserInfo.Length != 0)
                throw new ArgumentException("请填写 HTTP 或 HTTPS 仓库地址，账号和密码请分开填写");
            _root = new UriBuilder(uri) { Path = uri.AbsolutePath.TrimEnd('/') + "/", Fragment = "" }.Uri;
            Root = _root.AbsoluteUri;
            Owner = Root + "|" + user;
            if (!String.IsNullOrEmpty(user) || !String.IsNullOrEmpty(password))
                _authorization = "Basic " + Convert.ToBase64String(Encoding.UTF8.GetBytes(user + ":" + password));
        }

        private bool SameServer(Uri uri)
        {
            return uri.Scheme == _root.Scheme && uri.Port == _root.Port && uri.Host == _root.Host && uri.UserInfo.Length == 0;
        }

        private HttpWebResponse Send(Uri uri, bool listing)
        {
            for (int redirect = 0; redirect < 5; ++redirect)
            {
                if (!SameServer(uri)) throw new IOException("WebDAV 跨站跳转，请使用最终仓库地址");
                var req = (HttpWebRequest)WebRequest.Create(uri);
                req.Method = listing ? "PROPFIND" : "GET";
                req.AllowAutoRedirect = false;
                req.Timeout = 20000;
                req.ReadWriteTimeout = 45000;
                req.Proxy = null;
                if (_authorization != null) req.Headers["Authorization"] = _authorization;
                if (listing)
                {
                    req.Headers["Depth"] = "1";
                    req.ContentType = "application/xml; charset=utf-8";
                    byte[] body = Encoding.UTF8.GetBytes("<D:propfind xmlns:D='DAV:'><D:prop><D:resourcetype/><D:getetag/><D:getlastmodified/><D:getcontentlength/><D:displayname/></D:prop></D:propfind>");
                    req.ContentLength = body.Length;
                    using (var output = req.GetRequestStream()) output.Write(body, 0, body.Length);
                }
                HttpWebResponse response;
                try { response = (HttpWebResponse)req.GetResponse(); }
                catch (WebException error)
                {
                    var status = error.Response as HttpWebResponse;
                    if (status == null) throw;
                    using (status)
                    {
                        int code = (int)status.StatusCode;
                        throw new IOException("WebDAV HTTP " + code + ((code == 401 || code == 403) ? "，请检查账号和访问权限" : ""));
                    }
                }
                int result = (int)response.StatusCode;
                if (result >= 200 && result < 300) return response;
                using (response)
                {
                    string location = response.Headers["Location"];
                    if (String.IsNullOrEmpty(location)) throw new IOException("WebDAV HTTP " + result);
                    uri = new Uri(uri, location);
                }
            }
            throw new IOException("WebDAV 重定向次数过多");
        }

        internal List<DavFile> List(string directory)
        {
            using (var response = Send(new Uri(directory), true))
            using (var input = response.GetResponseStream())
            {
                XDocument xml = ComicFiles.ReadXml(input);
                XNamespace dav = "DAV:";
                if (xml.Root == null || xml.Root.Name != dav + "multistatus")
                    throw new IOException("未收到 WebDAV 目录，请检查地址");
                var entries = new Dictionary<string, DavFile>(StringComparer.Ordinal);
                Uri parent = response.ResponseUri;
                foreach (var row in xml.Root.Elements(dav + "response"))
                {
                    string href = (string)row.Element(dav + "href");
                    Uri target;
                    if (String.IsNullOrWhiteSpace(href) || !Uri.TryCreate(parent, href.Trim(), out target) ||
                        !SameServer(target) || target.AbsolutePath.TrimEnd('/') == parent.AbsolutePath.TrimEnd('/')) continue;
                    var prop = row.Elements(dav + "propstat").Where(x => x.Element(dav + "status") == null ||
                        x.Element(dav + "status").Value.Contains(" 2")).Select(x => x.Element(dav + "prop")).FirstOrDefault();
                    if (prop == null) continue;
                    bool folder = prop.Descendants(dav + "collection").Any() || target.AbsolutePath.EndsWith("/");
                    if (folder && !target.AbsolutePath.EndsWith("/"))
                        target = new UriBuilder(target) { Path = target.AbsolutePath + "/" }.Uri;
                    string name = Uri.UnescapeDataString(target.AbsolutePath.TrimEnd('/').Split('/').Last());
                    if (name.Length == 0 || name.StartsWith(".")) continue;
                    long size;
                    Int64.TryParse((string)prop.Element(dav + "getcontentlength"), out size);
                    string version = (string)prop.Element(dav + "getetag");
                    if (String.IsNullOrWhiteSpace(version)) version = (string)prop.Element(dav + "getlastmodified");
                    if (String.IsNullOrWhiteSpace(version)) version = _scanId;
                    entries[target.AbsoluteUri] = new DavFile { Name = name, Url = target.AbsoluteUri,
                        Directory = folder, Version = version + "|" + size, Length = size };
                }
                return entries.Values.OrderBy(x => x.Name, NaturalComparer.Instance).ToList();
            }
        }

        internal void Download(string url, string path)
        {
            using (var response = Send(new Uri(url), false))
            using (var input = response.GetResponseStream())
            using (var output = new FileStream(path, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            {
                input.CopyTo(output);
                if (output.Length == 0 || (response.ContentLength >= 0 && output.Length != response.ContentLength))
                    throw new IOException("下载不完整，请重试");
            }
        }
    }

    internal sealed partial class AppServices
    {
        private readonly object[] _davLocks = Enumerable.Range(0, 32).Select(i => new object()).ToArray();
        private readonly SemaphoreSlim _davTransfers = new SemaphoreSlim(3, 3);
        private readonly SemaphoreSlim _davScans = new SemaphoreSlim(1, 1);

        private static string DavOwnerKey(DavClient client) { return ComputeSha256Hex(client.Owner); }

        private string CachedDavFile(LocalComicRecord rec, int index)
        {
            var file = rec.RemoteFiles[index];
            string key = ComputeSha256Hex(rec.DavOwner + "|" + file.Url + "|" + file.Version);
            string path = Path.Combine(_imageCacheDir, "dav-" + key + (rec.Format == "PDF" ? ".pdf" : ".bin"));
            lock (_davLocks[key[0] % _davLocks.Length])
            {
                var client = new DavClient(WebDavUrl, WebDavUser, WebDavPass);
                if (DavOwnerKey(client) != rec.DavOwner) throw new IOException("仓库已切换，请重新扫描");
                if (File.Exists(path) && new FileInfo(path).Length > 0) return path;
                string tmp = path + "." + Guid.NewGuid().ToString("N") + ".part";
                _davTransfers.Wait();
                try
                {
                    client.Download(file.Url, tmp);
                    if (rec.Format == "ARCHIVE") using (ZipFile.OpenRead(tmp)) { }
                    if (rec.Format == "PDF") ComicFiles.PdfCount(tmp);
                    if (rec.Format == "FOLDER" && DecodeFrozenImage(File.ReadAllBytes(tmp), 32) == null)
                        throw new IOException("WebDAV 返回的图片不可读");
                    if (File.Exists(path)) File.Replace(tmp, path, null); else File.Move(tmp, path);
                    return path;
                }
                finally
                {
                    _davTransfers.Release();
                    try { if (File.Exists(tmp)) File.Delete(tmp); } catch (IOException) { }
                }
            }
        }

        public async Task<string> SyncDavAsync(string url, string user, string password)
        {
            if (!_davScans.Wait(0)) throw new InvalidOperationException("WebDAV 正在扫描中");
            try
            {
                var client = new DavClient(url, user, password);
                string owner = DavOwnerKey(client);
                var found = new Dictionary<string, LocalComicRecord>(StringComparer.Ordinal);
                int failures = 0;
                await Task.Run(delegate {
                    var queue = new Queue<Tuple<string, string, int>>();
                    var visited = new HashSet<string>(StringComparer.Ordinal);
                    queue.Enqueue(Tuple.Create(client.Root, "", 0));
                    while (queue.Count > 0)
                    {
                        var item = queue.Dequeue();
                        if (!visited.Add(item.Item1)) continue;
                        List<DavFile> entries;
                        try { entries = client.List(item.Item1); }
                        catch (Exception) { if (item.Item3 == 0) throw; failures++; continue; }
                        var images = new List<DavFile>();
                        foreach (var entry in entries)
                        {
                            string title = item.Item2.Length == 0 ? entry.Name : item.Item2 + " / " + entry.Name;
                            if (entry.Directory)
                            {
                                if (item.Item3 < 8) queue.Enqueue(Tuple.Create(entry.Url, title, item.Item3 + 1));
                                else failures++;
                            }
                            else if (IsImageFile(entry.Name)) images.Add(entry);
                            else if (IsArchiveFile(entry.Name) || IsPdf(entry.Name))
                            {
                                string id = "dav_" + ComputeSha256Hex(owner + "|" + entry.Url);
                                found[id] = new LocalComicRecord { Id = id, DavOwner = owner, Path = entry.Url,
                                    Format = IsPdf(entry.Name) ? "PDF" : "ARCHIVE",
                                    RemoteFiles = new List<DavFile> { entry }, Title = title.Substring(0, title.LastIndexOf('.')) };
                            }
                        }
                        if (images.Count > 0)
                        {
                            string id = "dav_" + ComputeSha256Hex(owner + "|" + item.Item1);
                            found[id] = new LocalComicRecord { Id = id, DavOwner = owner, Path = item.Item1,
                                Title = item.Item2.Length == 0 ? "WebDAV 根目录" : item.Item2,
                                RemoteFiles = images, Format = "FOLDER", PageCount = images.Count };
                        }
                    }
                });
                int unavailable = 0;
                lock (_warehouseLock)
                {
                    foreach (var old in _localComicsById.Values.Where(c => c.DavOwner != null).ToList())
                    {
                        if (old.DavOwner != owner) _localComicsById.Remove(old.Id);
                        else if (!found.ContainsKey(old.Id)) { old.Unavailable = true; unavailable++; }
                    }
                    foreach (var book in found.Values) _localComicsById[book.Id] = book;
                    _indexedBookId = null;
                    _indexedEntries = null;
                    WebDavUrl = client.Root;
                    WebDavUser = user;
                    WebDavPass = password;
                    SaveLocalLibrary();
                }
                SaveState();
                return "WebDAV 已索引 " + found.Count + " 本" +
                    (failures == 0 && unavailable == 0 ? "" : "，失败 " + failures + " 项，保留 " + unavailable + " 本暂不可用的记录");
            }
            finally { _davScans.Release(); }
        }

        public void DisconnectDav()
        {
            if (!_davScans.Wait(0)) throw new InvalidOperationException("请等待扫描结束");
            try
            {
                lock (_warehouseLock)
                {
                    foreach (var old in _localComicsById.Values.Where(c => c.DavOwner != null).ToList())
                        _localComicsById.Remove(old.Id);
                    WebDavUrl = WebDavUser = WebDavPass = "";
                    SaveLocalLibrary();
                }
                SaveState();
            }
            finally { _davScans.Release(); }
        }

        private static bool IsPdf(string path) { return path.EndsWith(".pdf", StringComparison.OrdinalIgnoreCase); }
    }
}
