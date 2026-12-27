package com.arkreader.comic.engine

import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URL
import java.util.concurrent.TimeUnit

data class WebDavEntry(
    val href: String,
    val name: String,
    val isCollection: Boolean,
    val contentLength: Long = 0,
    val version: String = ""
)

class WebDavClient(
    private val baseUrl: String,
    private val username: String = "",
    private val password: String = ""
) {
    companion object {
        private val transferLocks = Array(32) { Any() }
        private val http = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    private val origin = baseUrl.toHttpUrl()

    private fun sameServer(target: HttpUrl) =
        origin.scheme == target.scheme && origin.host == target.host && origin.port == target.port

    private fun <T> execute(request: Request, read: (Response) -> T): T {
        var url = request.url
        repeat(5) {
            require(sameServer(url)) { "WebDAV 地址发生跨站跳转，请填写最终仓库地址" }
            val builder = request.newBuilder().url(url)
            if (username.isNotBlank() || password.isNotBlank()) {
                builder.header("Authorization", Credentials.basic(username, password, Charsets.UTF_8))
            }
            http.newCall(builder.build()).execute().use { response ->
                if (response.code in listOf(301, 302, 307, 308)) {
                    url = response.header("Location")?.let(url::resolve) ?: error("WebDAV 重定向缺少地址")
                } else {
                    when (response.code) {
                        401, 403 -> error("WebDAV 认证失败或没有访问权限（HTTP ${response.code}）")
                        304 -> return read(response)
                    }
                    check(response.isSuccessful) { "WebDAV HTTP ${response.code}" }
                    return read(response)
                }
            }
        }
        error("WebDAV 重定向次数过多")
    }

    fun listDirectory(dirUrl: String): List<WebDavEntry> {
        val parsed = dirUrl.toHttpUrl()
        val url = if (parsed.encodedPath.endsWith("/")) parsed else parsed.newBuilder().addPathSegment("").build()
        val body = """<?xml version="1.0" encoding="utf-8"?><D:propfind xmlns:D="DAV:"><D:prop><D:resourcetype/><D:getcontentlength/><D:displayname/><D:getetag/><D:getlastmodified/></D:prop></D:propfind>"""
        val request = Request.Builder().url(url).header("Depth", "1")
            .method("PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaType())).build()
        return execute(request) { response ->
            parseMultiStatus(response.request.url.toUrl(), checkNotNull(response.body).byteStream())
        }
    }

    fun downloadToFile(fileUrl: String, target: File) = download(fileUrl, target, false)

    fun download(fileUrl: String, target: File, revalidate: Boolean) {
        val lock = transferLocks[target.name.hashCode() and 31]
        synchronized(lock) { downloadLocked(fileUrl, target, revalidate) }
    }

    private fun downloadLocked(fileUrl: String, target: File, revalidate: Boolean) {
        val builder = Request.Builder().url(fileUrl)
        val tagFile = File(target.path + ".etag")
        val cached = revalidate && target.length() > 0 && tagFile.isFile &&
            (target.extension != "zip" || runCatching { java.util.zip.ZipFile(target).use { } }.isSuccess)
        val tag = if (cached) tagFile.readText() else ""
        if (tag.isNotEmpty()) builder.header("If-None-Match", tag)
        execute(builder.build()) { response ->
            if (response.code == 304) {
                check(tag.isNotEmpty() && target.isFile) { "WebDAV 缓存已失效" }
                return@execute
            }
            val tmp = File.createTempFile("dav", ".part", target.parentFile)
            try {
                val body = checkNotNull(response.body)
                FileOutputStream(tmp).use { out -> body.byteStream().copyTo(out, 64 * 1024) }
                check(tmp.length() > 0) { "WebDAV 文件为空" }
                if (revalidate && target.extension == "zip") java.util.zip.ZipFile(tmp).use { }
                if (revalidate) tagFile.delete()
                check(tmp.renameTo(target)) { "WebDAV 缓存写入失败" }
                if (revalidate) response.header("ETag")?.let { tagFile.writeText(it) }
            } finally {
                tmp.delete()
            }
        }
    }

    private fun parseMultiStatus(requestUrl: URL, input: InputStream): List<WebDavEntry> {
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }
        val parser = factory.newPullParser()
        parser.setInput(input, "UTF-8")

        val entries = mutableListOf<WebDavEntry>()
        var inResponse = false
        var currentHref = ""
        var currentDisplay = ""
        var currentLen = 0L
        var currentCollection = false
        var currentETag = ""
        var modified = ""
        var currentTag = ""

        val reqPath = requestUrl.toString().toHttpUrl().pathSegments.dropLastWhile { it.isEmpty() }
        var multiStatus = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name.substringAfter(':').lowercase()
                    currentTag = tag
                    if (tag == "multistatus") multiStatus = true
                    if (tag == "response") {
                        inResponse = true
                        currentHref = ""
                        currentDisplay = ""
                        currentLen = 0L
                        currentETag = ""
                        modified = ""
                        currentCollection = false
                    } else if (inResponse && tag == "collection") {
                        currentCollection = true
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inResponse) {
                        val txt = parser.text?.trim().orEmpty()
                        if (txt.isNotEmpty()) {
                            when (currentTag) {
                                "href" -> if (currentHref.isEmpty()) currentHref = txt
                                "getetag" -> currentETag = txt
                                "getlastmodified" -> modified = txt
                                "displayname" -> currentDisplay = txt
                                "getcontentlength" -> currentLen = txt.toLongOrNull() ?: 0L
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = parser.name.substringAfter(':').lowercase()
                    if (tag == "response" && inResponse) {
                        inResponse = false
                        val resolved = URL(requestUrl, currentHref.replace(" ", "%20"))
                        val normalized = resolved.toString().toHttpUrl()
                        val path = normalized.pathSegments.dropLastWhile { it.isEmpty() }
                        if (path != reqPath && sameServer(normalized)) {
                            val rawName = currentDisplay.ifBlank {
                                path.lastOrNull().orEmpty()
                            }
                            if (rawName.isNotBlank()) {
                                val folder = currentCollection || normalized.encodedPath.endsWith("/")
                                val canonical = if (folder && !normalized.encodedPath.endsWith("/"))
                                    normalized.newBuilder().addPathSegment("").build() else normalized
                                entries.add(
                                    WebDavEntry(
                                        href = canonical.toString(),
                                        name = rawName.trimEnd('/'),
                                        isCollection = folder,
                                        contentLength = currentLen,
                                        version = currentETag.ifBlank { modified }
                                    )
                                )
                            }
                        }
                    }
                    currentTag = ""
                }
            }
            event = parser.next()
        }
        check(multiStatus) { "未收到 WebDAV 目录响应，请检查服务器地址" }
        return entries.distinctBy { it.href }
    }
}
