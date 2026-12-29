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
  private int port;
  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    mode = args.getString("mode", "");
    port = Integer.parseInt(args.getString("port", "0"));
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
      if (!"seed".equals(mode) && !"seed158".equals(mode) && !"checkSeed".equals(mode) && !"verify".equals(mode)
          && !"fresh".equals(mode))
        throw new IllegalArgumentException("Use an empty emulator and specify mode");
      waitForIdleSync();
      ArkReaderApp context = (ArkReaderApp) getTargetContext().getApplicationContext();
      DatabaseHelper db = context.getDb();
      CoverCache cache = context.getCoverCache();
      int schema = db.getReadableDatabase().getVersion();
      log("database version=" + schema);
      if ("seed".equals(mode) || "seed158".equals(mode)) {
        check(schema == ("seed".equals(mode) ? 6 : 7), "upgrade seed schema");
        context.getPrefs().setGlassMaterial(true);
        // Instrumentation may finish before SharedPreferences.apply() reaches disk.
        check(context.getSharedPreferences("ark_prefs", Context.MODE_PRIVATE).edit().commit(),
            "flush pending glass preference before process exit");
        migration(db, true);
      } else if ("checkSeed".equals(mode)) {
        check(context.getPrefs().getGlassMaterial(), "old app reloads glass preference from disk");
      } else {
        check(schema == 7, "database schema 7");
        check(context.getPrefs().getGlassMaterial() == "verify".equals(mode),
            "verify".equals(mode) ? "upgrade preserves glass preference" : "fresh install defaults to classic");
        if ("verify".equals(mode))
          migration(db, false);
        db.onUpgrade(db.getWritableDatabase(), 6, 7);
        check(db.getReadableDatabase().getVersion() == 7, "repeat migration is safe");
        testArchive(context, db, cache);
        testDav(context, db, cache);
        testSaf(context);
        testFailedRead(context, db);
        testSuccessfulRead(context, db, cache);
        layoutChecks(context, db, cache);
        if (port > 0)
          sharedDav(context, db, cache, port);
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
      boolean mismatch = db.getBookmarks(id).get(0).getChapterId() != db.getChapters(id).get(1).getId();
      check(mismatch == "seed".equals(mode), "seed matches expected bookmark behavior");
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

  private static Object field(Object obj, String name) throws Exception {
    java.lang.reflect.Field f = obj.getClass().getDeclaredField(name);
    f.setAccessible(true);
    return f.get(obj);
  }

  private Activity read(long id, long chapterId, int page) throws Exception {
    android.content.Intent intent =
        new android.content.Intent()
            .setClassName("com.arkreader.comic", "com.arkreader.comic.ui.ComicReaderActivity")
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("extra_comic_id", id)
            .putExtra("extra_chapter_id", chapterId)
            .putExtra("extra_page_index", page);
    Activity activity = startActivitySync(intent);
    for (int i = 0; i < 250 && field(activity, "displayedProgress") == null; i++) Thread.sleep(50);
    if (field(activity, "displayedProgress") == null)
      throw new AssertionError("No page displayed for " + id);
    waitForIdleSync();
    return activity;
  }

  private void closeReader(Activity activity) throws Exception {
    runOnMainSync(() -> activity.finish());
    waitForIdleSync();
    Thread.sleep(450);
  }

  private void rotate(Activity activity, boolean landscape) throws Exception {
    runOnMainSync(()
                      -> activity.setRequestedOrientation(landscape
                              ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                              : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
    for (int i = 0;
         i < 100 && activity.getResources().getConfiguration().orientation != (landscape ? 2 : 1); i++)
      Thread.sleep(50);
    Thread.sleep(400);
    waitForIdleSync();
  }

  private void click(Activity screen, String id) throws Exception {
    int res = screen.getResources().getIdentifier(id, "id", screen.getPackageName());
    if (res == 0 || screen.findViewById(res) == null)
      throw new AssertionError("No control: " + id);
    runOnMainSync(() -> screen.findViewById(res).performClick());
    waitForIdleSync();
  }

  private void layoutChecks(ArkReaderApp context, DatabaseHelper db, CoverCache cache) throws Exception {
    File dir = new File(context.getFilesDir(), "pages-" + System.nanoTime());
    dir.mkdirs();
    File book = new File(dir, "Mixed.cbz");
    try (
        java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new FileOutputStream(book))) {
      for (int i = 0; i < 7; i++) {
        zip.putNextEntry(new java.util.zip.ZipEntry((i + 1) + ".png"));
        Bitmap page = Bitmap.createBitmap(i == 4 ? 192 : 64, 96, Bitmap.Config.ARGB_8888);
        page.eraseColor(i == 1 || i == 3 ? Color.WHITE : Color.rgb(35 + i, 60, 90));
        page.compress(Bitmap.CompressFormat.PNG, 100, zip);
        zip.closeEntry();
      }
    }
    long wh = db.upsertWarehouse(new Warehouse(
        0, "Mixed", Uri.fromFile(dir).toString(), WarehouseType.LOCAL_SAF, "cover", false, 1, "", "", 0L));
    new LocalScanner(context, db, cache).scanWarehouse(db.getWarehouse(wh), null);
    long id = db.getComicBySourceUri(Uri.fromFile(book).toString()).getId();
    Chapter ch = db.getChapters(id).get(0);
    ReaderConfig prior = db.getReaderConfig(1);
    int ahead = context.getPrefs().getPagePrefetchCount();
    context.getPrefs().setPagePrefetchCount(8);
    db.getWritableDatabase().execSQL(
        "UPDATE reader_configs SET scroll_mode='VERTICAL', "
        + "double_page_mode='AUTO_LANDSCAPE',skip_blank_pages=1,first_page_single=0 WHERE id=1");
    Activity activity = read(id, ch.getId(), 0);
    try {
      rotate(activity, false);
      for (int i = 0; i < 100 && ((List<?>) field(activity, "slots")).size() != 5; i++) Thread.sleep(60);
      String portrait = field(activity, "slots").toString();
      log("portrait: " + portrait);
      check(((List<?>) field(activity, "slots")).size() == 5 && !portrait.contains("rawIndex=1")
              && !portrait.contains("rawIndex=3"),
          "blank pages removed while retaining raw page indices");
      rotate(activity, true);
      String spread = field(activity, "slots").toString();
      log("landscape: " + spread);
      check(spread.contains("leftRaw=0, rightRaw=2") && spread.contains("Single(rawIndex=4)")
              && spread.contains("leftRaw=5, rightRaw=6"),
          "vertical auto spread with native wide page and skipped pages");
      rotate(activity, false);
      check(((List<?>) field(activity, "slots")).size() == 5, "portrait reverts to single pages");
      click(activity, "btnReaderSettings");
      click(activity, "swSkipBlankPages");
      Thread.sleep(350);
      check(((List<?>) field(activity, "slots")).size() == 7 && !db.getReaderConfig(1).getSkipBlankPages(),
          "live drawer switch restores skipped pages and persists");
      click(activity, "swSkipBlankPages");
      Thread.sleep(350);
      check(((List<?>) field(activity, "slots")).size() == 5 && db.getReaderConfig(1).getSkipBlankPages(),
          "live drawer switch refilters blank pages");
    } finally {
      closeReader(activity);
      db.upsertReaderConfig(prior);
      context.getPrefs().setPagePrefetchCount(ahead);
    }
    Activity again = read(id, ch.getId(), 2);
    try {
      check(((List<?>) field(again, "slots")).size() == 7, "turning off blank skip restores all pages");
    } finally {
      closeReader(again);
    }
  }

  String control(String base, String action) throws Exception {
    try (BufferedReader input = new BufferedReader(
             new InputStreamReader(new URL(base + "control/" + action).openStream(), "UTF-8"))) {
      return input.readLine();
    }
  }

  void sharedDav(ArkReaderApp context, DatabaseHelper db, CoverCache cache, int port) throws Exception {
    String base = "http://127.0.0.1:" + port + "/android/";
    control(base, "reset");
    long wid = db.upsertWarehouse(new Warehouse(
        0, "Shared DAV", base, WarehouseType.WEBDAV, "cover", false, 1, "fixture", "fixture", 0L));
    Warehouse wh = db.getWarehouse(wid);
    LocalScanner scan = new LocalScanner(context, db, cache);
    int count = scan.scanWarehouse(wh, null);
    log("DAV books=" + count);
    check(count == 8, "root and nested DAV library");
    String uri = base + "%E4%B8%93%E8%BE%91%20%2B%20A/";
    Comic folder = db.getComicBySourceUri(uri);
    check(folder != null, "encoded Chinese, plus sign and spaces");
    check(cache.libraryCover(context, db, folder, false).getWidth() == 96, "lazy DAV cover");
    Chapter first = db.getChapters(folder.getId()).get(0);
    try (ComicPageSource pages = PageSourceFactory.INSTANCE.open(context, first, wh, cache, 2f)) {
      check(pages.getPageCount() == 3 && pages.loadPageBitmap(0, 340, 500).getWidth() == 96
              && pages.loadPageBitmap(1, 340, 500).getWidth() == 64,
          "DAV natural order");
    }
    check("1".equals(control(base, "count/%E4%B8%93%E8%BE%91%20%2B%20A/2.png")),
        "cover and page share cache");
    int oldQuality = context.getPrefs().getReaderQuality();
    context.getPrefs().setReaderQuality(0);
    Activity quality = read(folder.getId(), first.getId(), 2);
    try {
      click(quality, "btnReaderSettings");
      int previous = Integer.MAX_VALUE;
      for (String id : new String[] {"btnQualityUltra", "btnQualityHigh", "btnQualitySmooth"}) {
        click(quality, id);
        int width = 0;
        for (int tries = 0; tries < 90; tries++) {
          Thread.sleep(60);
          @SuppressWarnings("unchecked")
          android.util.LruCache<Integer, Bitmap> images =
              (android.util.LruCache<Integer, Bitmap>) field(quality, "bitmapCache");
          Bitmap decoded = images.get(2);
          if (decoded != null) {
            width = decoded.getWidth();
            break;
          }
        }
        check(width > 0 && width < previous, id + " decoded width " + width);
        previous = width;
      }
      check("1".equals(control(base, "count/%E4%B8%93%E8%BE%91%20%2B%20A/11.png")),
          "quality switch reuses original DAV image");
    } finally {
      closeReader(quality);
      context.getPrefs().setReaderQuality(oldQuality);
    }
    for (String file : new String[] {"Example.cbz", "Images.epub", "Sample.pdf"}) {
      Comic comic = db.getComicBySourceUri(base + file);
      Chapter ch = db.getChapters(comic.getId()).get(0);
      try (ComicPageSource pages = PageSourceFactory.INSTANCE.open(context, ch, wh, cache, 2f)) {
        Bitmap decoded = pages.loadPageBitmap(0, 640, 960);
        check(pages.getPageCount() == (file.endsWith(".cbz") ? 3 : 2) && decoded != null
                && (file.endsWith(".pdf") ? decoded.getHeight() > decoded.getWidth()
                                          : decoded.getWidth() == 96),
            file + " page count and first-page order");
      }
      try (ComicPageSource pages = PageSourceFactory.INSTANCE.open(context, ch, wh, cache, 2f)) {
        check(pages.getPageCount() > 0 && "1".equals(control(base, "count/" + file)),
            "conditional GET " + file);
      }
    }
    control(base, "partial");
    check(scan.scanWarehouse(wh, null) == 7 && db.getComicBySourceUri(uri).getUnavailable(),
        "partial failure marked unavailable");
    control(base, "new");
    scan.scanWarehouse(wh, null);
    try (ComicPageSource pages = PageSourceFactory.INSTANCE.open(context, first, wh, cache, 2f)) {
      check(db.getComicBySourceUri(uri).getId() == folder.getId()
              && pages.loadPageBitmap(0, 640, 960).getWidth() == 64,
          "recovery and ETag invalidation");
    }
    int ahead = context.getPrefs().getPagePrefetchCount();
    context.getPrefs().setPagePrefetchCount(0);
    try {
      for (int n : new int[] {399, 401}) {
        Comic comic = db.getComicBySourceUri(base + "Long" + n + "/");
        long start = android.os.SystemClock.elapsedRealtime();
        Activity activity = read(comic.getId(), db.getChapters(comic.getId()).get(0).getId(), 0);
        try {
          long elapsed = android.os.SystemClock.elapsedRealtime() - start;
          Thread.sleep(550);
          int gets = Integer.parseInt(control(base, "count/Long" + n + "/"));
          check(gets > 0 && gets < 10, n + " pages, first view " + gets + " GET, " + elapsed + "ms");
        } finally {
          closeReader(activity);
        }
      }
    } finally {
      context.getPrefs().setPagePrefetchCount(ahead);
    }
    long before = db.getWarehouse(wid).getLastScannedAt();
    Activity form = startActivitySync(new android.content.Intent()
        .setClassName("com.arkreader.comic", "com.arkreader.comic.ui.WebDavConfigActivity")
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        .putExtra("extra_warehouse_id", wid));
    check(((android.widget.EditText)form.findViewById(form.getResources().getIdentifier(
        "etUrl", "id", form.getPackageName()))).getText().toString().equals(base), "WebDAV form reloads saved URL");
    click(form, "btnTest");
    for (int i=0; i<120 && !form.findViewById(form.getResources().getIdentifier(
        "btnTest", "id", form.getPackageName())).isEnabled(); ++i) Thread.sleep(100);
    click(form, "btnSave");
    for (int i=0; i<200 && !form.isFinishing(); ++i) Thread.sleep(100);
    check(form.isFinishing() && db.getWarehouse(wid).getLastScannedAt()>before &&
          db.getComicBySourceUri(uri).getId()==folder.getId(), "WebDAV save and scan button refreshes original book");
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
