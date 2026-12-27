package org.koma.audit;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.*;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import com.arkreader.comic.ArkReaderApp;
import com.arkreader.comic.data.*;
import com.arkreader.comic.engine.*;
import java.io.*;
import java.net.*;
import java.util.*;

public class Probe extends Instrumentation {
  private final StringBuilder sb = new StringBuilder();
  private void log(String s) {
    sb.append(s).append("\n");
  }
  private String mode;
  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    mode = args.getString("mode", "");
    start();
  }
  void check(boolean ok, String message) {
    if (!ok)
      throw new AssertionError(message);
    log("PASS " + message);
  }
  @Override
  public void onStart() {
    Bundle result = new Bundle();
    int code = Activity.RESULT_OK;
    try {
      if (!"seed".equals(mode) && !"verify".equals(mode) && !"fresh".equals(mode))
        throw new IllegalArgumentException("Use an empty emulator and specify mode");
      waitForIdleSync();
      ArkReaderApp context = (ArkReaderApp)getTargetContext().getApplicationContext();
      DatabaseHelper db = context.getDb();
      CoverCache cache = context.getCoverCache();
      int schema = db.getReadableDatabase().getVersion();
      log("database version=" + schema);
      if ("seed".equals(mode)) {
        check(schema == 6, "v1.5.7 schema");
        migration(db, true);
      } else {
        check(schema == 7, "v1.5.8 schema");
        if ("verify".equals(mode))
          migration(db, false);
        db.onUpgrade(db.getWritableDatabase(), 6, 7);
        check(db.getReadableDatabase().getVersion() == 7, "repeat migration is safe");
        testArchive(context, db, cache);
        testDav(context, db, cache);
        testSaf(context);
        testFailedRead(context, db);
        testSuccessfulRead(context, db, cache);
      }
      log("ALL PASSED " + mode);
    } catch (Throwable e) {
      log(android.util.Log.getStackTraceString(e));
      code = Activity.RESULT_CANCELED;
    }
    result.putString("stream", "\n" + sb.toString());
    finish(code, result);
  }

  void migration(DatabaseHelper db, boolean seed) {
    String path = "content://org.koma.test/upgrade";
    Warehouse w = new Warehouse(0, "Upgrade", path, WarehouseType.LOCAL_SAF, "cover", false, 1, "", "", 0L);
    List<DatabaseHelper.ScannedChapter> chapters =
        Arrays.asList(new DatabaseHelper.ScannedChapter("First", path + "/ch1", ComicFormat.FOLDER, "", 20),
            new DatabaseHelper.ScannedChapter("Second", path + "/ch2", ComicFormat.FOLDER, "", 20));
    List<DatabaseHelper.ScannedComic> items = Collections.singletonList(
        new DatabaseHelper.ScannedComic("Fixture", path + "/book", ComicFormat.FOLDER, "", chapters));
    if (seed) {
      long wid = db.upsertWarehouse(w);
      db.replaceWarehouseComics(wid, 1, items);
      long id = db.getComicBySourceUri(path + "/book").getId();
      Chapter ch = db.getChapters(id).get(1);
      db.setFavorite(id, true);
      db.updateReadingProgress(id, ch.getId(), 6);
      db.addBookmark(
          new Bookmark(0, id, ch.getId(), ch.getTitle(), 6, "upgrade", System.currentTimeMillis()));
      db.replaceWarehouseComics(wid, 1, items);
      check(db.getBookmarks(id).get(0).getChapterId() != db.getChapters(id).get(1).getId(),
          "reproduced legacy bookmark mismatch");
      return;
    }
    Comic c = db.getComicBySourceUri(path + "/book");
    long id = c.getId();
    long expected = db.getChapters(id).get(1).getId();
    check(db.getBookmarks(id).get(0).getChapterId() == expected, "old bookmark repaired");
    check(c.getLastReadPage() == 6 && c.getLastReadChapterId() == expected && c.isFavorite(),
        "upgraded progress and favorite");
    Collections.reverse(chapters);
    db.replaceWarehouseComics(c.getWarehouseId(), 1, items);
    check(db.getChapters(id).get(0).getId() == expected, "reorder retains original ID");
    db.replaceWarehouseComics(c.getWarehouseId(), 1, Collections.<DatabaseHelper.ScannedComic>emptyList());
    check(db.getComic(id) != null && db.getBookmarks(id).size() == 1
            && db.getBookshelfIdsForComic(id).size() == 1,
        "empty rescan preserves records");
    db.replaceWarehouseComics(c.getWarehouseId(), 1, items);
    check(db.getChapters(id).get(0).getId() == expected && db.getComic(id).getLastReadPage() == 6,
        "restored book and page");
  }

  void writeBook(File path, int count) throws Exception {
    try (
        java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new FileOutputStream(path))) {
      for (int i = 1; i <= count; i++) {
        zip.putNextEntry(new java.util.zip.ZipEntry(i + ".png"));
        Bitmap p = Bitmap.createBitmap(48, 64, Bitmap.Config.ARGB_8888);
        p.eraseColor(Color.WHITE);
        p.compress(Bitmap.CompressFormat.PNG, 100, zip);
        zip.closeEntry();
      }
    }
  }
  void testArchive(Context context, DatabaseHelper db, CoverCache cache) throws Exception {
    File root = new File(context.getFilesDir(), "fixture" + System.nanoTime());
    root.mkdirs();
    File book = new File(root, "Book.cbz");
    String url = Uri.fromFile(book).toString();
    long wid = db.upsertWarehouse(new Warehouse(0L, "Fixture", Uri.fromFile(root).toString(),
        WarehouseType.LOCAL_SAF, "cover", false, 1, "", "", 0L));
    Warehouse wh = db.getWarehouse(wid);
    LocalScanner scanner = new LocalScanner(context, db, cache);
    writeBook(book, 3);
    scanner.scanWarehouse(wh, null);
    long id = db.getComicBySourceUri(url).getId();
    Chapter chapter = db.getChapters(id).get(0);
    db.setFavorite(id, true);
    db.updateReadingProgress(id, chapter.getId(), 1);
    db.addBookmark(
        new Bookmark(0, id, chapter.getId(), chapter.getTitle(), 1, "fixture", System.currentTimeMillis()));
    writeBook(book, 5);
    scanner.scanWarehouse(wh, null);
    Chapter ch = db.getChapters(id).get(0);
    ComicPageSource pages = PageSourceFactory.INSTANCE.open(context, ch, wh, cache, 2F);
    log("CBZ re-import original=" + chapter.getPageCount() + " new archive=5 indexed=" + ch.getPageCount()
        + " opened=" + pages.getPageCount());
    check(pages.getPageCount() == 5 && ch.getPageCount() == 5 && ch.getId() == chapter.getId(),
        "same-name 3->5 CBZ update and stable ID");
    pages.close();
    try (FileOutputStream broken = new FileOutputStream(book)) {
      broken.write(1);
    }
    int bad = scanner.scanWarehouse(wh, null);
    check(bad == 0 && db.getComic(id) != null && db.getComic(id).isFavorite()
            && db.getBookmarks(id).size() == 1 && db.getBookshelfIdsForComic(id).size() == 1,
        "unreadable source retained");
    writeBook(book, 5);
    check(scanner.scanWarehouse(wh, null) == 1 && db.getComicBySourceUri(url).getId() == id
            && db.getChapters(id).get(0).getId() == chapter.getId()
            && db.getComic(id).getLastReadPage() == 1,
        "repaired archive recovered without clearing cache");
  }
  void testFailedRead(final Context context, DatabaseHelper db) throws Exception {
    final String root = "file:///data/data/com.arkreader.comic/files/missing" + System.nanoTime();
    long wid = db.upsertWarehouse(
        new Warehouse(0, "Read", root, WarehouseType.LOCAL_SAF, "cover", false, 1, "", "", 0L));
    DatabaseHelper.ScannedChapter sample =
        new DatabaseHelper.ScannedChapter("Missing", root + "/missing.cbz", ComicFormat.ZIP, "", 20);
    db.replaceWarehouseComics(wid, 1,
        Collections.singletonList(new DatabaseHelper.ScannedComic(
            "Read", sample.getSourceUri(), ComicFormat.ZIP, "", Collections.singletonList(sample))));
    long id = db.getComicBySourceUri(sample.getSourceUri()).getId();
    Chapter chapter = db.getChapters(id).get(0);
    db.updateReadingProgress(id, chapter.getId(), 6);
    android.content.Intent read =
        new android.content.Intent()
            .setClassName("com.arkreader.comic", "com.arkreader.comic.ui.ComicReaderActivity")
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("extra_comic_id", id)
            .putExtra("extra_chapter_id", chapter.getId())
            .putExtra("extra_page_index", 6);
    final Activity activity = startActivitySync(read);
    Thread.sleep(1000);
    waitForIdleSync();
    runOnMainSync(new Runnable() {
      public void run() {
        activity.finish();
      }
    });
    Thread.sleep(600);
    waitForIdleSync();
    check(db.getComic(id).getLastReadPage() == 6, "failed open preserves page 7");
    log("Reader unavailable book finished=" + activity.isFinishing()
        + " original=7 saved=" + (1 + db.getComic(id).getLastReadPage()));
  }
  void testSuccessfulRead(Context context, DatabaseHelper db, CoverCache cache) throws Exception {
    File root = new File(context.getFilesDir(), "success" + System.nanoTime());
    root.mkdirs();
    File book = new File(root, "Read.cbz");
    writeBook(book, 12);
    long wid = db.upsertWarehouse(new Warehouse(0, "Success", Uri.fromFile(root).toString(),
        WarehouseType.LOCAL_SAF, "cover", false, 1, "", "", 0L));
    new LocalScanner(context, db, cache).scanWarehouse(db.getWarehouse(wid), null);
    long id = db.getComicBySourceUri(Uri.fromFile(book).toString()).getId();
    Chapter chapter = db.getChapters(id).get(0);
    android.content.Intent request =
        new android.content.Intent()
            .setClassName("com.arkreader.comic", "com.arkreader.comic.ui.ComicReaderActivity")
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("extra_comic_id", id)
            .putExtra("extra_chapter_id", chapter.getId())
            .putExtra("extra_page_index", 6);
    final Activity activity = startActivitySync(request);
    for (int i = 0; i < 60 && db.getComic(id).getLastReadPage() != 6; i++) Thread.sleep(150);
    waitForIdleSync();
    runOnMainSync(new Runnable() {
      public void run() {
        activity.finish();
      }
    });
    Thread.sleep(800);
    waitForIdleSync();
    log("actual page=" + (db.getComic(id).getLastReadPage() + 1));
    check(db.getComic(id).getLastReadPage() == 6, "successful open saves page 7");
  }

  void testSaf(Context context) throws Exception {
    final String child = "primary:Books/Series/Ch2";
    Uri tree =
        DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:Books");
    Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, child);
    final android.content.ContentProvider provider = new android.content.ContentProvider() {
      public boolean onCreate() {
        return true;
      }
      public String getType(Uri u) {
        return null;
      }
      public int update(Uri u, android.content.ContentValues v, String s, String[] a) {
        return 0;
      }
      public int delete(Uri u, String s, String[] a) {
        return 0;
      }
      public Uri insert(Uri u, android.content.ContentValues v) {
        return null;
      }
      public android.database.Cursor query(Uri u, String[] p, String s, String[] a, String order) {
        android.database.MatrixCursor rows = new android.database.MatrixCursor(p);
        String requested = DocumentsContract.getDocumentId(u);
        for (int i = 0; i < (child.equals(requested) ? 5 : 1); i++)
          rows.addRow(new Object[] {requested + "/" + i, i + ".png", "image/png"});
        return rows;
      }
    };
    provider.attachInfo(context, null);
    final android.content.ContentResolver resolver = android.content.ContentResolver.wrap(provider);
    Context wrapper = new android.content.ContextWrapper(context) {
      public android.content.ContentResolver getContentResolver() {
        return resolver;
      }
    };
    check(new FolderPageSource(wrapper, uri).getPageCount() == 5,
        "SAF enumerates child document (5) instead of root (1)");
  }
  static class MockDav extends Thread {
    final ServerSocket ss;
    volatile boolean partial = false;
    volatile int getCount = 0, authGet = 0, withAuth = 0;
    final byte[] png;
    MockDav() throws IOException {
      ss = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
      Bitmap b = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
      b.eraseColor(Color.WHITE);
      ByteArrayOutputStream data = new ByteArrayOutputStream();
      b.compress(Bitmap.CompressFormat.PNG, 100, data);
      png = data.toByteArray();
      setDaemon(true);
    }
    String row(String path, boolean dir) {
      return "<D:response><D:href>" + path + "</D:href><D:propstat><D:prop><D:resourcetype>"
          + (dir ? "<D:collection/>" : "")
          + "</D:resourcetype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>";
    }
    void reply(Socket socket) throws Exception {
      socket.setSoTimeout(4000);
      BufferedReader reader =
          new BufferedReader(new InputStreamReader(socket.getInputStream(), "US-ASCII"));
      String line = reader.readLine();
      if (line == null)
        return;
      String[] first = line.split(" ");
      String method = first[0], path = first[1];
      boolean auth = false;
      int length = 0;
      while ((line = reader.readLine()) != null && !line.isEmpty()) {
        if (line.toLowerCase(Locale.ROOT).startsWith("authorization: basic "))
          auth = line.trim().equalsIgnoreCase("Authorization: Basic Zml4dHVyZTpmaXh0dXJl");
        if (line.toLowerCase(Locale.ROOT).startsWith("content-length:"))
          length = Integer.parseInt(line.split(":")[1].trim());
      }
      for (int i = 0; i < length; i++) {
        if (reader.read() < 0)
          break;
      }
      String status = "207 Multi-Status";
      String type = "application/xml";
      byte[] body = new byte[0];
      if (method.equals("PROPFIND")) {
        if (auth)
          withAuth++;
        if (!auth)
          status = "401 Unauthorized";
        else if (partial && path.equals("/dav/A/"))
          status = "503 Service Unavailable";
        else {
          String entries = path.equals("/dav/") ? row("/dav/A/", true) + row("/dav/B/", true)
                                                : row(path + "1.png", false);
          body = ("<?xml version=\"1.0\" encoding=\"utf-8\"?><D:multistatus xmlns:D=\"DAV:\">"
              + row(path, true) + entries + "</D:multistatus>")
                     .getBytes("UTF-8");
        }
      } else {
        getCount++;
        if (auth) {
          authGet++;
          type = "image/png";
          status = "200 OK";
          body = png;
        } else
          status = "401 Unauthorized";
      }
      OutputStream os = socket.getOutputStream();
      os.write(("HTTP/1.1 " + status + "\r\nContent-Type: " + type
          + "\r\nConnection: close\r\nContent-Length: " + body.length + "\r\n\r\n")
                   .getBytes("US-ASCII"));
      os.write(body);
      os.flush();
    }
    public void run() {
      while (!ss.isClosed()) {
        try (Socket sock = ss.accept()) {
          reply(sock);
        } catch (Exception e) {
          if (!ss.isClosed())
            android.util.Log.w("KomaAudit", e);
        }
      }
    }
  }

  void testDav(Context context, DatabaseHelper db, CoverCache cache) throws Exception {
    MockDav mock = new MockDav();
    mock.start();
    try {
      String real = "http://127.0.0.1:" + mock.ss.getLocalPort() + "/dav/";
      boolean denied = false;
      try {
        new WebDavClient(real, "", "").listDirectory(real);
      } catch (Exception e) {
        denied = e.getMessage().contains("401");
      }
      check(denied, "WebDAV 401 returned as error");
      String endpoint = real;
      Warehouse w = new Warehouse(
          0L, "DAV", endpoint, WarehouseType.WEBDAV, "cover", false, 1, "fixture", "fixture", 0L);
      long wid = db.upsertWarehouse(w);
      w = db.getWarehouse(wid);
      LocalScanner scan = new LocalScanner(context, db, cache);
      int count = scan.scanWarehouse(w, null);
      log("WebDAV initial count=" + count + " authorized lists=" + mock.withAuth);
      long id = db.getComicBySourceUri(endpoint + "A/").getId();
      Chapter ch = db.getChapters(id).get(0);
      db.updateReadingProgress(id, ch.getId(), 0);
      db.setFavorite(id, true);
      db.addBookmark(
          new Bookmark(0, id, ch.getId(), ch.getTitle(), 0, "fixture", System.currentTimeMillis()));
      ComicPageSource pages = PageSourceFactory.INSTANCE.open(context, ch, w, cache, 2F);
      log("WebDAV folder pageCount=" + pages.getPageCount());
      check(pages.loadPageBitmap(0, 64, 64) != null, "decode DAV image");
      pages.close();
      log("WebDAV image requests=" + mock.getCount + " authenticated=" + mock.authGet);
      check(mock.getCount == 1 && mock.authGet == 1 && mock.withAuth >= 4,
          "authenticated PROPFIND and exactly one GET");
      new WebDavClient(endpoint, "fixture", "fixture")
          .downloadToFile(endpoint + "A/1.png", new File(context.getCacheDir(), "audit.png"));
      log("Control download requests=" + mock.getCount + " authenticated=" + mock.authGet);
      mock.partial = true;
      int again = scan.scanWarehouse(w, null);
      log("WebDAV partial 503 in A count=" + again + " A=" + (db.getComic(id) != null) + " B="
          + (db.getComicBySourceUri(endpoint + "B/") != null) + " bookmarksA=" + db.getBookmarks(id).size()
          + " shelvesA=" + db.getBookshelfIdsForComic(id).size());
      check(again == 1 && db.getComic(id) != null && db.getBookmarks(id).size() == 1,
          "503 retains A and lists B");
      mock.partial = false;
      scan.scanWarehouse(w, null);
      Comic a = db.getComicBySourceUri(endpoint + "A/");
      log("WebDAV recovered oldId=" + id + " newId=" + a.getId() + " favorite=" + a.isFavorite()
          + " bookmarks=" + db.getBookmarks(a.getId()).size() + " lastReadAt=" + a.getLastReadAt());
      check(a.getId() == id && a.isFavorite() && db.getBookmarks(id).size() == 1 && a.getLastReadAt() > 0,
          "WebDAV recovery retains identity and records");
    } finally {
      mock.ss.close();
    }
  }
}
