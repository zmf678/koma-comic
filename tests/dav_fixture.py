"""Loopback-only WebDAV fixture. Run with Python, Pillow and PyMuPDF installed."""
import argparse
import base64
import io
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import quote, unquote, urlsplit
from xml.sax.saxutils import escape
from zipfile import ZipFile, ZIP_DEFLATED

from PIL import Image, ImageDraw
import pymupdf


def png(w, h, color):
    image = Image.new("RGB", (w, h), color)
    if color != "white":
        ImageDraw.Draw(image).rectangle((w // 4, h // 4, w // 2, h // 2), fill="black")
    stream = io.BytesIO()
    image.save(stream, "PNG")
    return stream.getvalue()


def archive(files):
    stream = io.BytesIO()
    with ZipFile(stream, "w", ZIP_DEFLATED) as book:
        for path, data in files:
            book.writestr(path, data)
    return stream.getvalue()


red = png(96, 144, "red")
blue = png(64, 96, "blue")
high = png(2500, 3300, "purple")
book = archive([("10.png", blue), ("2.png", red), ("11.png", high)])
epub = archive([
    ("META-INF/container.xml", '<container><rootfiles><rootfile full-path="OPS/book.opf"/></rootfiles></container>'),
    ("OPS/book.opf", '<package><manifest><item id="b" href="text/p.xhtml"/><item id="a" href="img/1.png"/>'
                     '</manifest><spine><itemref idref="b"/><itemref idref="a"/></spine></package>'),
    ("OPS/text/p.xhtml", '<html><body><img src="../img/2.png"/></body></html>'),
    ("OPS/img/1.png", blue), ("OPS/img/2.png", red), ("OPS/icon.png", high)
])
doc = pymupdf.open()
for color in [(1, 0, 0), (0, 0, 1)]:
    page = doc.new_page(width=300, height=480)
    page.draw_rect((10, 10, 290, 470), fill=color)
pdf = doc.tobytes()
doc.close()
pictures = {"10.png": blue, "2.png": red, "11.png": high}
files = {
    "Series A/Part 2/": pictures,
    "专辑 + A/": pictures,
    "": {"root.png": red, "Example.cbz": book, "Images.epub": epub, "Sample.pdf": pdf},
    "Series A/": {},
}
for n in (399, 401):
    files["Long%d/" % n] = {"%04d.png" % i: red for i in range(n)}
auth = "Basic " + base64.b64encode(b"fixture:fixture").decode()
counts = {}
phases = {}


class Handler(BaseHTTPRequestHandler):
    def reply(self, status, content=b"", kind="text/plain", etag=None):
        self.send_response(status)
        if etag:
            self.send_header("ETag", etag)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(content)))
        self.end_headers()
        if content:
            self.wfile.write(content)

    def route(self):
        url = unquote(urlsplit(self.path).path)
        parts = url.lstrip("/").split("/", 1)
        if len(parts) < 2:
            return self.reply(404)
        client, path = parts
        if client not in ("android", "windows"):
            return self.reply(404)
        if path.startswith("control/"):
            action = path.split("/")[1]
            if action in ("reset", "partial", "normal", "new"):
                if action == "reset":
                    counts[client] = {}
                phases[client] = action
                return self.reply(200, b"OK")
            if action == "count":
                prefix = path[len("control/count/"):]
                return self.reply(200, str(sum(v for k, v in counts.get(client, {}).items()
                                               if k.startswith(prefix))).encode())
            return self.reply(200, json.dumps(counts.get(client, {})).encode())
        if self.headers.get("Authorization") != auth:
            return self.reply(401)
        state = phases.get(client, "normal")
        if path.startswith("专辑 + A/") and state == "partial":
            return self.reply(503)
        prefix = "/" + client + "/"

        def version(name):
            return '"revision-2"' if state == "new" and name.endswith("2.png") else '"revision-1"'

        def data(name):
            parent, sep, leaf = name.rpartition("/")
            if state == "new" and leaf == "2.png":
                return blue
            return files.get(parent + sep, {}).get(leaf)

        if self.command == "PROPFIND":
            self.rfile.read(int(self.headers.get("Content-Length", "0")))
            if path not in files or self.headers.get("Depth") != "1":
                return self.reply(404)
            children = [path] + [k for k in files if k != path and k.startswith(path)
                                 and "/" not in k[len(path):].strip("/")]
            children += [path + k for k in files[path]]
            rows = []
            for name in children:
                folder = name in files
                props = "<D:collection/>" if folder else ""
                length = 0 if folder else len(data(name))
                rows.append("<D:response><D:href>" + escape(quote(prefix + name)) + "</D:href>"
                            "<D:propstat><D:prop><D:resourcetype>" + props + "</D:resourcetype>"
                            "<D:getcontentlength>" + str(length) + "</D:getcontentlength>"
                            "<D:getetag>" + version(name) + "</D:getetag></D:prop>"
                            "<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>")
            text = '<D:multistatus xmlns:D="DAV:">' + "".join(rows) + "</D:multistatus>"
            return self.reply(207, text.encode(), "application/xml")
        content = data(path)
        if content is None:
            return self.reply(404)
        tag = version(path)
        if self.headers.get("If-None-Match") == tag:
            return self.reply(304, etag=tag)
        stats = counts.setdefault(client, {})
        stats[path] = stats.get(path, 0) + 1
        self.reply(200, content, "image/png" if path.endswith(".png") else "application/octet-stream", tag)

    do_GET = route
    do_PROPFIND = route


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=0)
    parser.add_argument("--port-file", type=Path)
    args = parser.parse_args()
    with ThreadingHTTPServer(("127.0.0.1", args.port), Handler) as server:
        port = server.server_address[1]
        if args.port_file:
            args.port_file.write_text(str(port))
        print(port, flush=True)
        server.serve_forever()
