using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Threading.Tasks;
using System.Xml;
using System.Xml.Linq;
using Windows.Data.Pdf;
using Windows.Foundation;
using Windows.Storage;
using Windows.Storage.Streams;

namespace KomaComic.Windows
{
    internal static class ComicFiles
    {
        public static XDocument ReadXml(Stream input)
        {
            using (var reader = XmlReader.Create(input, new XmlReaderSettings {
                DtdProcessing = DtdProcessing.Ignore, XmlResolver = null, MaxCharactersInDocument = 16777216
            })) return XDocument.Load(reader);
        }

        private static XDocument Document(ZipArchive zip, string path)
        {
            var entry = zip.GetEntry(path);
            if (entry == null) throw new InvalidDataException("EPUB 缺少 " + path);
            using (var stream = entry.Open()) return ReadXml(stream);
        }

        private static string Resolve(string relativeTo, string link)
        {
            Uri result;
            if (String.IsNullOrWhiteSpace(link) ||
                !Uri.TryCreate(new Uri("https://epub.invalid/" + relativeTo), link, out result) ||
                result.Host != "epub.invalid") return "";
            return Uri.UnescapeDataString(result.AbsolutePath.TrimStart('/'));
        }

        public static List<string> Images(ZipArchive zip, Func<string, bool> isImage)
        {
            var all = zip.Entries.Where(e => e.Name.Length > 0 && isImage(e.FullName))
                .Select(e => e.FullName).ToList();
            all.Sort(NaturalComparer.Instance);
            if (zip.GetEntry("META-INF/container.xml") == null) return all;
            try
            {
                var container = Document(zip, "META-INF/container.xml");
                string opf = (string)container.Descendants().First(e => e.Name.LocalName == "rootfile").Attribute("full-path");
                var package = Document(zip, opf);
                var items = package.Descendants().Where(e => e.Name.LocalName == "item" && e.Attribute("id") != null)
                    .ToDictionary(e => (string)e.Attribute("id"), e => Resolve(opf, (string)e.Attribute("href")));
                var valid = new HashSet<string>(all, StringComparer.Ordinal);
                var ordered = new List<string>();
                foreach (var item in package.Descendants().Where(e => e.Name.LocalName == "itemref"))
                {
                    string link;
                    if (!items.TryGetValue((string)item.Attribute("idref") ?? "", out link)) continue;
                    if (valid.Contains(link)) { ordered.Add(link); continue; }
                    if (link.Length == 0 || zip.GetEntry(link) == null) continue;
                    foreach (var image in Document(zip, link).Descendants().Where(e =>
                        e.Name.LocalName == "image" || e.Name.LocalName == "img"))
                    {
                        var attr = image.Attributes().FirstOrDefault(a => a.Name.LocalName == "src" || a.Name.LocalName == "href");
                        string path = Resolve(link, (string)attr);
                        if (valid.Contains(path)) ordered.Add(path);
                    }
                }
                if (ordered.Count > 0) return ordered;
            }
            catch (Exception ex) { System.Diagnostics.Debug.WriteLine(ex.Message); }
            return all;
        }

        // The system WinMetadata files expose individual contracts instead of a merged SDK Windows.winmd.
        private static Task<T> Complete<T>(IAsyncOperation<T> operation)
        {
            var source = new TaskCompletionSource<T>(TaskCreationOptions.RunContinuationsAsynchronously);
            operation.Completed = (op, status) => {
                try { source.TrySetResult(op.GetResults()); }
                catch (Exception e) { source.TrySetException(e); }
            };
            return source.Task;
        }

        private static Task Complete(IAsyncAction operation)
        {
            var source = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
            operation.Completed = (op, status) => {
                try { op.GetResults(); source.TrySetResult(true); }
                catch (Exception e) { source.TrySetException(e); }
            };
            return source.Task;
        }

        private static async Task<PdfDocument> OpenPdf(string path)
        {
            var file = await Complete(StorageFile.GetFileFromPathAsync(Path.GetFullPath(path))).ConfigureAwait(false);
            return await Complete(PdfDocument.LoadFromFileAsync(file)).ConfigureAwait(false);
        }

        public static int PdfCount(string path)
        {
            return checked((int)OpenPdf(path).GetAwaiter().GetResult().PageCount);
        }

        public static async Task<byte[]> PdfImage(string path, int page, int width)
        {
            var pdf = await OpenPdf(path).ConfigureAwait(false);
            using (var source = pdf.GetPage((uint)page))
            using (var stream = new InMemoryRandomAccessStream())
            {
                var options = new PdfPageRenderOptions { DestinationWidth = (uint)(width > 0 ? width : 2400) };
                await Complete(source.RenderToStreamAsync(stream, options)).ConfigureAwait(false);
                using (var reader = new DataReader(stream.GetInputStreamAt(0)))
                {
                    await Complete<uint>(reader.LoadAsync(checked((uint)stream.Size))).ConfigureAwait(false);
                    var data = new byte[checked((int)stream.Size)];
                    reader.ReadBytes(data);
                    return data;
                }
            }
        }
    }
}
