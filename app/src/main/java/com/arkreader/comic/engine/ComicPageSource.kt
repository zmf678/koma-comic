package com.arkreader.comic.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.arkreader.comic.data.Chapter
import com.arkreader.comic.data.ComicFormat
import com.arkreader.comic.data.Warehouse
import com.arkreader.comic.data.WarehouseType
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

interface ComicPageSource : Closeable {
    val pageCount: Int
    fun loadPageBitmap(index: Int, reqWidth: Int, reqHeight: Int): Bitmap?
    fun getPageSize(index: Int): Pair<Int, Int>? = null
}

object PageSourceFactory {

    fun open(
        context: Context,
        chapter: Chapter,
        warehouse: Warehouse?,
        coverCache: CoverCache,
        pdfScale: Float = 2.0f
    ): ComicPageSource {
        val isWebDav = warehouse?.type == WarehouseType.WEBDAV ||
            chapter.sourceUri.startsWith("http://", true) ||
            chapter.sourceUri.startsWith("https://", true)

        if (isWebDav) {
            val client = WebDavClient(
                warehouse?.uriOrUrl ?: chapter.sourceUri,
                warehouse?.webdavUser ?: "",
                warehouse?.webdavPass ?: ""
            )
            return when (chapter.format) {
                ComicFormat.ONLINE -> OnlineChapterPageSource(chapter)
                ComicFormat.FOLDER -> WebDavFolderPageSource(client, chapter.sourceUri, coverCache, warehouse?.webdavUser.orEmpty())
                ComicFormat.ZIP, ComicFormat.EPUB -> {
                    val key = coverCache.makeKey("dav|${warehouse?.webdavUser}|${chapter.sourceUri}")
                    val localFile = coverCache.getTempArchiveFile(key, "zip")
                    client.download(chapter.sourceUri, localFile, revalidate = true)
                    ZipPageSource(localFile, chapter.entryPrefix)
                }
                ComicFormat.PDF -> {
                    val key = coverCache.makeKey("dav|${warehouse?.webdavUser}|${chapter.sourceUri}")
                    val localFile = coverCache.getTempArchiveFile(key, "pdf")
                    client.download(chapter.sourceUri, localFile, revalidate = true)
                    val pfd = ParcelFileDescriptor.open(localFile, ParcelFileDescriptor.MODE_READ_ONLY)
                    PdfPageSource(pfd, pdfScale)
                }
            }
        }

        if (chapter.format == ComicFormat.ONLINE) {
            return OnlineChapterPageSource(chapter)
        }
        val uri = Uri.parse(chapter.sourceUri)
        return when (chapter.format) {
            ComicFormat.ONLINE -> OnlineChapterPageSource(chapter)
            ComicFormat.FOLDER -> FolderPageSource(context, uri)
            ComicFormat.ZIP, ComicFormat.EPUB -> {
                val localFile = LocalArchive.open(context, uri, coverCache)
                ZipPageSource(localFile, chapter.entryPrefix)
            }
            ComicFormat.PDF -> {
                val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                    ?: throw IllegalStateException("无法打开 PDF: ${chapter.sourceUri}")
                PdfPageSource(pfd, pdfScale)
            }
        }
    }
}

internal object LocalArchive {
    fun open(context: Context, uri: Uri, cache: CoverCache, refresh: Boolean = false): File {
        // Imported files already have a seekable path. Do not duplicate or shadow them in cache.
        if (uri.scheme == "file") return File(requireNotNull(uri.path))
        val document = DocumentFile.fromSingleUri(context, uri)
        val modified = document?.lastModified() ?: 0
        val length = document?.length() ?: 0
        val key = cache.makeKey(uri.toString())
        val target = cache.getTempArchiveFile(key, "zip")
        val version = cache.getTempArchiveFile(key, "version")
        val stamp = "$modified/$length"
        if (!refresh && modified > 0 && length > 0 && target.length() == length &&
            version.isFile && version.readText() == stamp &&
            runCatching { ZipFile(target).use { } }.isSuccess) return target
        val tmp = File.createTempFile("zip", ".part", target.parentFile)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { out -> input.copyTo(out, 64 * 1024) }
            } ?: error("无法读取压缩包")
            ZipFile(tmp).use { }
            version.delete()
            check(tmp.renameTo(target)) { "写入压缩包缓存失败" }
            version.writeText(stamp)
            return target
        } finally {
            tmp.delete()
        }
    }
}

class FolderPageSource(
    private val context: Context,
    treeUri: Uri
) : ComicPageSource {
    private val files: List<Uri>

    init {
        val entries = mutableListOf<Pair<String, Uri>>()
        if (treeUri.scheme == "file") {
            File(requireNotNull(treeUri.path)).listFiles()?.forEach {
                if (it.isFile) entries.add(it.name to Uri.fromFile(it))
            }
        } else {
            val id = if (DocumentsContract.isDocumentUri(context, treeUri)) {
                DocumentsContract.getDocumentId(treeUri)
            } else DocumentsContract.getTreeDocumentId(treeUri)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, id)
            val projection = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
            context.contentResolver.query(children, projection, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(2) != DocumentsContract.Document.MIME_TYPE_DIR) {
                        val item = DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(0))
                        entries.add(cursor.getString(1).orEmpty() to item)
                    }
                }
            } ?: error("无法读取章节目录，请检查仓库授权")
        }
        files = entries.filter { NaturalSort.isImageName(it.first) }
            .sortedWith { a, b -> NaturalSort.compare(a.first, b.first) }.map { it.second }
    }

    override val pageCount: Int get() = files.size

    override fun loadPageBitmap(index: Int, reqWidth: Int, reqHeight: Int): Bitmap? {
        val doc = files.getOrNull(index) ?: return null
        return ImageProcessor.decodeSampledBitmap(
            { context.contentResolver.openInputStream(doc) },
            reqWidth,
            reqHeight
        )
    }

    override fun getPageSize(index: Int): Pair<Int, Int>? {
        val doc = files.getOrNull(index) ?: return null
        return ImageProcessor.decodeImageBounds { context.contentResolver.openInputStream(doc) }
    }

    override fun close() = Unit
}

class ZipPageSource(
    file: File,
    entryPrefix: String
) : ComicPageSource {
    private val zip = ZipFile(file)
    private val entries: List<ZipEntry>

    init {
        val all = mutableListOf<ZipEntry>()
        val enum = zip.entries()
        while (enum.hasMoreElements()) {
            val e = enum.nextElement()
            if (e.isDirectory) continue
            if (entryPrefix.isNotEmpty() && !e.name.startsWith(entryPrefix)) continue
            val shortName = e.name.substringAfterLast('/')
            if (NaturalSort.isImageName(shortName)) {
                all.add(e)
            }
        }
        val sorted = all.sortedWith { a, b -> NaturalSort.compare(a.name, b.name) }
        entries = if (zip.getEntry("META-INF/container.xml") != null) {
            EpubSpine.images(zip, sorted.map { it.name }).mapNotNull { zip.getEntry(it) }
        } else sorted
    }

    override val pageCount: Int get() = entries.size

    override fun loadPageBitmap(index: Int, reqWidth: Int, reqHeight: Int): Bitmap? {
        val entry = entries.getOrNull(index) ?: return null
        return ImageProcessor.decodeSampledBitmap(
            { zip.getInputStream(entry) },
            reqWidth,
            reqHeight
        )
    }

    override fun getPageSize(index: Int): Pair<Int, Int>? {
        val entry = entries.getOrNull(index) ?: return null
        return ImageProcessor.decodeImageBounds { zip.getInputStream(entry) }
    }

    override fun close() {
        runCatching { zip.close() }
    }
}

class PdfPageSource(
    private val pfd: ParcelFileDescriptor,
    private val scale: Float
) : ComicPageSource {
    private val renderer = PdfRenderer(pfd)
    private val lock = Any()

    override val pageCount: Int get() = renderer.pageCount

    override fun loadPageBitmap(index: Int, reqWidth: Int, reqHeight: Int): Bitmap? {
        if (index !in 0 until renderer.pageCount) return null
        synchronized(lock) {
            renderer.openPage(index).use { page ->
                val factor = minOf(scale, reqWidth.coerceAtLeast(300) / page.width.toFloat(),
                    3200f / page.width, 4800f / page.height)
                val targetW = (page.width * factor).toInt().coerceAtLeast(1)
                val targetH = (page.height * factor).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return bmp
            }
        }
    }

    override fun getPageSize(index: Int): Pair<Int, Int>? {
        if (index !in 0 until renderer.pageCount) return null
        synchronized(lock) {
            return renderer.openPage(index).use { it.width to it.height }
        }
    }

    override fun close() {
        synchronized(lock) {
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
    }
}

class WebDavFolderPageSource(
    private val client: WebDavClient,
    dirUrl: String,
    private val cache: CoverCache,
    private val user: String
) : ComicPageSource {
    private val session = java.util.UUID.randomUUID().toString()
    private val images = client.listDirectory(dirUrl)
        .filter { !it.isCollection && NaturalSort.isImageName(it.name) }
        .sortedWith { a, b -> NaturalSort.compare(a.name, b.name) }

    override val pageCount: Int get() = images.size

    override fun loadPageBitmap(index: Int, reqWidth: Int, reqHeight: Int): Bitmap? {
        val entry = images.getOrNull(index) ?: return null
        val file = cache.davImage(client, user, entry, session)
        return ImageProcessor.decodeSampledBitmap({ file.inputStream() }, reqWidth, reqHeight)
    }

    override fun close() = Unit
}
