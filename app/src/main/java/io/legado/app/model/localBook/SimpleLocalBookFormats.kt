package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.upKind
import io.legado.app.utils.EncodingDetect
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.StringUtils
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipInputStream
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import org.jsoup.parser.Parser

/** 简单文本电子书解析结果（章标题 + 纯文本正文）。 */
internal data class SimpleEbookChapter(
    val title: String,
    val body: String,
)

/** 按编码嗅探把字节解码为文本（BOM/XML 声明优先，回退 EncodingDetect）。 */
internal fun decodeLocalBookText(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    // UTF-8 BOM / UTF-16 BOM 快判
    if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
        return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
    }
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
    }
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
    }
    val head = String(bytes, 0, minOf(bytes.size, 256), Charsets.ISO_8859_1)
    val declared = Regex("encoding\\s*=\\s*[\"']([\\w.\\-]+)[\"']", RegexOption.IGNORE_CASE)
        .find(head)?.groupValues?.getOrNull(1)
        ?.let { runCatching { Charset.forName(it) }.getOrNull() }
    val detected = declared
        ?: runCatching { EncodingDetect.getEncode(bytes) }
            .getOrNull()
            ?.let { runCatching { Charset.forName(it) }.getOrNull() }
        ?: Charsets.UTF_8
    return String(bytes, detected).removePrefix("\uFEFF")
}

/** 三种简单本地格式共用的章节缓存（按书 URL + 修改时间戳失效）。 */
internal abstract class SimpleFormatCache {
    private var cacheKey: String? = null
    private var cacheChapters: List<SimpleEbookChapter> = emptyList()

    protected abstract fun load(book: Book): List<SimpleEbookChapter>

    @Synchronized
    fun chapters(book: Book): List<SimpleEbookChapter> {
        val key = "${book.bookUrl}|${book.latestChapterTime}|${book.originName}"
        if (key != cacheKey) {
            val loaded = runCatching { load(book) }.getOrDefault(emptyList())
                .filter { it.body.isNotBlank() || it.title.isNotBlank() }
            cacheChapters = loaded.ifEmpty { listOf(SimpleEbookChapter("全文", "")) }
            cacheKey = key
        }
        return cacheChapters
    }

    fun getChapterList(book: Book): ArrayList<BookChapter> {
        val chapters = chapters(book)
        val toc = ArrayList<BookChapter>(chapters.size)
        var totalWords = 0
        chapters.forEachIndexed { index, simple ->
            val chapter = BookChapter()
            chapter.bookUrl = book.bookUrl
            chapter.title = simple.title.ifBlank { "第 ${index + 1} 节" }
            chapter.index = index
            chapter.url = MD5Utils.md5Encode16(book.originName + index + chapter.title)
            chapter.wordCount = StringUtils.wordCountFormat(simple.body.length)
            totalWords += simple.body.length
            toc.add(chapter)
        }
        book.wordCount = StringUtils.wordCountFormat(totalWords)
        book.upKind()
        return toc
    }

    fun getContent(book: Book, chapter: BookChapter): String {
        val list = chapters(book)
        return list.getOrNull(chapter.index)?.body.orEmpty()
    }
}

/**
 * FB2（FictionBook，XML）解析：按 `body > section` 切章，取 section 的
 * title 标题与 p 段落纯文本；嵌套 section 按文档顺序展开为子章节。
 */
internal object Fb2File : SimpleFormatCache() {
    private val titleTag = "title"
    private val sectionTag = "section"

    override fun load(book: Book): List<SimpleEbookChapter> {
        val bytes = LocalBook.getBookInputStream(book).use { it.readBytes() }
        return parseString(decodeLocalBookText(bytes))
    }

    fun parseString(xml: String): List<SimpleEbookChapter> {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val body = doc.select("body").firstOrNull()
        val chapters = mutableListOf<SimpleEbookChapter>()
        if (body == null) {
            val text = doc.text().trim()
            return if (text.isBlank()) emptyList() else listOf(SimpleEbookChapter("全文", text))
        }
        // Traverse each section in document order. Cloning every parent used to duplicate
        // whole subtrees, and incorrectly moved the text following a subsection before it.
        fun walk(section: Element) {
            val children = section.children()
            val title = children.firstOrNull { it.tagName().equals(titleTag, true) }?.text().orEmpty()
            val lines = mutableListOf<String>()
            fun flush() {
                if (lines.isEmpty()) return
                chapters.add(SimpleEbookChapter(
                    title.ifBlank { "第 ${chapters.size + 1} 节" }, lines.joinToString("\n")
                ))
                lines.clear()
            }
            for (child in children) {
                when (child.tagName().lowercase()) {
                    titleTag -> Unit
                    sectionTag -> {
                        flush()
                        walk(child)
                    }
                    else -> child.select("p, v, subtitle, text-author").forEach { line ->
                        line.text().trim().takeIf { it.isNotEmpty() }?.let(lines::add)
                    }
                }
            }
            flush()
        }
        walk(body)
        if (chapters.isEmpty()) {
            val text = body.text().trim()
            if (text.isNotBlank()) chapters.add(SimpleEbookChapter("全文", text))
        }
        return chapters
    }

    fun upBookInfo(book: Book) {
        runCatching {
            val bytes = LocalBook.getBookInputStream(book).use { input ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                var total = 0
                while (total < 512 * 1024) {
                    val read = input.read(chunk)
                    if (read <= 0) break
                    buffer.write(chunk, 0, read)
                    total += read
                }
                buffer.toByteArray()
            }
            val doc = Jsoup.parse(decodeLocalBookText(bytes), "", Parser.xmlParser())
            val title = doc.selectFirst("title-info book-title")?.text()?.trim()
            if (!title.isNullOrBlank()) book.name = title
            val author = doc.selectFirst("title-info author")?.let { a ->
                listOf("first-name", "middle-name", "last-name")
                    .mapNotNull { tag -> a.selectFirst(tag)?.text()?.trim()?.takeIf { it.isNotEmpty() } }
                    .joinToString(" ")
            }
            if (!author.isNullOrBlank()) book.author = author
        }
    }
}

/**
 * 本地 HTML/HTM/XHTML：按 h1-h6 标题拆章，其余块元素（p/li/blockquote/pre）
 * 作为正文段落；无标题时整篇作为一章，标题取 `<title>` 或「全文」。
 */
internal object HtmlFile : SimpleFormatCache() {
    private val headingTags = setOf("h1", "h2", "h3", "h4", "h5", "h6")
    private val blockTags = setOf("p", "li", "blockquote", "pre", "div", "article", "section", "br", "tr")

    override fun load(book: Book): List<SimpleEbookChapter> {
        val bytes = LocalBook.getBookInputStream(book).use { it.readBytes() }
        return parseString(decodeLocalBookText(bytes))
    }

    fun parseString(html: String): List<SimpleEbookChapter> {
        val doc = Jsoup.parse(html)
        val body = doc.body() ?: return emptyList()
        val chapters = mutableListOf<SimpleEbookChapter>()
        var currentTitle: String? = null
        val currentBody = StringBuilder()
        val line = StringBuilder()
        fun endLine() {
            val text = line.toString().trim()
            if (text.isNotEmpty()) {
                if (currentBody.isNotEmpty()) currentBody.append('\n')
                currentBody.append(text)
            }
            line.setLength(0)
        }
        fun flush() {
            endLine()
            if (currentBody.isEmpty()) return
            chapters.add(SimpleEbookChapter(currentTitle ?: "第 ${chapters.size + 1} 节", currentBody.toString()))
            currentBody.setLength(0)
        }
        var heading = false
        body.select("script,style,noscript,template").remove()
        NodeTraversor.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                when (node) {
                    is TextNode -> if (!heading) line.append(node.text())
                    is Element -> when (node.normalName()) {
                        in headingTags -> {
                            flush()
                            currentTitle = node.text().trim().ifBlank { null }
                            heading = true
                        }
                        in blockTags -> endLine()
                    }
                }
            }
            override fun tail(node: Node, depth: Int) {
                if (node is Element) when (node.normalName()) {
                    in headingTags -> heading = false
                    in blockTags -> endLine()
                }
            }
        }, body)
        flush()
        if (chapters.isEmpty()) {
            val fallback = body.text().trim()
            if (fallback.isNotBlank()) {
                val title = doc.title().trim().ifBlank { "全文" }
                chapters.add(SimpleEbookChapter(title, fallback))
            }
        }
        return chapters
    }
}

/**
 * 本地 DOCX（Office Open XML）：解压 word/document.xml，按段落文本抽取；
 * Word 标题样式（Heading1..6 / Title）作为章节边界，否则整篇「全文」。
 */
internal object DocxFile : SimpleFormatCache() {
    private val headingStyleRegex = Regex("^(?:heading\\s*[1-6]|标题\\s*[1-6]|title)$", RegexOption.IGNORE_CASE)

    override fun load(book: Book): List<SimpleEbookChapter> =
        LocalBook.getBookInputStream(book).use { parseStream(it) }

    fun parseBytes(bytes: ByteArray): List<SimpleEbookChapter> = parseStream(ByteArrayInputStream(bytes))

    private fun parseStream(input: java.io.InputStream): List<SimpleEbookChapter> {
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && entry.name.replace('\\', '/') == "word/document.xml") {
                    return parseXml(zip.bufferedReader(Charsets.UTF_8).readText())
                }
            }
        }
        return emptyList()
    }

    fun parseXml(xml: String): List<SimpleEbookChapter> {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val paragraphs = doc.getAllElements().filter {
            it.tagName().equals("w:p", ignoreCase = true) || it.tagName().equals("p", ignoreCase = true)
        }
        val chapters = mutableListOf<SimpleEbookChapter>()
        var currentTitle: String? = null
        val currentBody = StringBuilder()
        fun flush() {
            val text = currentBody.toString().trim()
            if (text.isNotBlank()) {
                chapters.add(
                    SimpleEbookChapter(
                        currentTitle?.ifBlank { null } ?: "第 ${chapters.size + 1} 节",
                        text,
                    )
                )
            }
            currentBody.setLength(0)
        }
        for (paragraph in paragraphs) {
            val elements = paragraph.allElements
            val text = buildString {
                for (element in elements) when (element.tagName().substringAfter(':').lowercase()) {
                    "t" -> append(element.wholeText())
                    "br", "cr" -> append('\n')
                    "tab" -> append('\t')
                }
            }.trim()
            if (text.isEmpty()) continue
            val style = elements.firstOrNull { it.tagName().substringAfter(':').equals("pStyle", true) }
                ?.let { el -> el.attr("w:val").ifBlank { el.attr("val") }.ifBlank { el.text() } }
            if (style != null && headingStyleRegex.matches(style.trim())) {
                flush()
                currentTitle = text
            } else {
                if (currentBody.isNotEmpty()) currentBody.append('\n')
                currentBody.append(text)
            }
        }
        flush()
        return chapters
    }
}
