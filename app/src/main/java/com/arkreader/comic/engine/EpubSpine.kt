package com.arkreader.comic.engine

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.net.URI
import java.util.zip.ZipFile

/** Follows the package spine, including XHTML img and SVG image pages. */
internal object EpubSpine {
    private fun ZipFile.tags(path: String, visit: (String, Map<String, String>) -> Unit) {
        val entry = getEntry(path) ?: return
        getInputStream(entry).use { stream ->
            val xml = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
            xml.setInput(stream, null)
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                val attributes = (0 until xml.attributeCount).associate {
                    xml.getAttributeName(it) to xml.getAttributeValue(it)
                }
                visit(xml.name, attributes)
            }
        }
    }

    private fun resolve(owner: String, href: String?): String? {
        if (href.isNullOrBlank()) return null
        val target = URI(null, null, "/$owner", null).resolve(href.replace(" ", "%20")).normalize()
        if (target.isAbsolute || target.authority != null) return null
        return target.path.removePrefix("/")
    }

    fun images(zip: ZipFile, fallback: List<String>): List<String> {
        if (zip.getEntry("META-INF/container.xml") == null) return fallback
        return runCatching {
            var root: String? = null
            zip.tags("META-INF/container.xml") { tag, attrs ->
                if (tag == "rootfile" && root == null) root = attrs["full-path"]
            }
            val opf = root ?: return fallback
            val manifest = mutableMapOf<String, String>()
            val order = mutableListOf<String>()
            zip.tags(opf) { tag, attrs ->
                if (tag == "item") {
                    val id = attrs["id"] ?: return@tags
                    resolve(opf, attrs["href"])?.let { manifest[id] = it }
                }
                if (tag == "itemref") attrs["idref"]?.let { order.add(it) }
            }
            val valid = fallback.toHashSet()
            val result = mutableListOf<String>()
            for (id in order) {
                val link = manifest[id] ?: continue
                if (link in valid) result.add(link)
                else zip.tags(link) { tag, attrs ->
                    if (tag == "img" || tag == "image") {
                        val path = resolve(link, attrs["src"] ?: attrs["href"])
                        if (path != null && path in valid) result.add(path)
                    }
                }
            }
            result.ifEmpty { fallback }
        }.getOrDefault(fallback)
    }
}
