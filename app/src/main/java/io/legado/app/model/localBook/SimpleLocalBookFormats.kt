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
        fun walk(section: Element) {
            val clone = section.clone()
            clone.select(sectionTag).remove()
            val title = clone.select(titleTag).firstOrNull()?.text()?.trim().orEmpty()
            clone.select(titleTag).remove()
            val text = clone.select("p").map { it.text().trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            if (text.isNotBlank()) {
                chapters.add(
                    SimpleEbookChapter(
                        title = title.ifBlank { "第 ${chapters.size + 1} 节" },
                        body = text,
                    )
                )
            }
            section.children()
                .filter { it.tagName().equals(sectionTag, ignoreCase = true) }
                .forEach { walk(it) }
        }
        body.children()
            .filter { it.tagName().equals(sectionTag, ignoreCase = true) }
            .forEach { walk(it) }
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
    private val blockTags = setOf("p", "li", "blockquote", "pre")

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
        for (element in body.getAllElements()) {
            val tag = element.tagName().lowercase()
            if (element === body) continue
            if (tag in headingTags) {
                val title = element.text().trim()
                if (title.isNotBlank()) {
                    val prevText = currentBody.toString().trim()
                    if (prevText.isNotBlank()) {
                        chapters.add(
                            SimpleEbookChapter(
                                currentTitle?.ifBlank { null } ?: "第 ${chapters.size + 1} 节",
                                prevText,
                            )
                        )
                    }
                    currentTitle = title
                    currentBody.setLength(0)
                }
            } else if (tag in blockTags) {
                // 跳过嵌套块中重复的父级文本（如 li 内的 p）：仅取最内层块文本
                // （children 而非 select("*")：Jsoup 的 select 可能包含自身）
                if (element.children().any { child ->
                        val childTag = child.tagName().lowercase()
                        childTag in blockTags || child.select("*").any { it.tagName().lowercase() in blockTags }
                    }
                ) continue
                val text = element.text().trim()
                if (text.isNotEmpty()) {
                    if (currentBody.isNotEmpty()) currentBody.append('\n')
                    currentBody.append(text)
                }
            }
        }
        val tail = currentBody.toString().trim()
        if (tail.isNotBlank()) {
            chapters.add(
                SimpleEbookChapter(
                    currentTitle?.ifBlank { null } ?: "第 ${chapters.size + 1} 节",
                    tail,
                )
            )
        }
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

    override fun load(book: Book): List<SimpleEbookChapter> {
        val bytes = LocalBook.getBookInputStream(book).use { it.readBytes() }
        return parseBytes(bytes)
    }

    fun parseBytes(bytes: ByteArray): List<SimpleEbookChapter> {
        var documentXml: String? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && entry.name.replace('\\', '/').endsWith("word/document.xml")) {
                    documentXml = zip.readBytes().toString(Charsets.UTF_8)
                    break
                }
            }
        }
        val xml = documentXml ?: return emptyList()
        return parseXml(xml)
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
            val text = paragraph.allElements
                .filter { it.tagName().endsWith(":t", ignoreCase = true) || it.tagName().equals("t", ignoreCase = true) }
                .joinToString("") { it.text() }
                .trim()
            if (text.isEmpty()) continue
            val style = paragraph.allElements
                .firstOrNull {
                    it.tagName().endsWith(":pStyle", ignoreCase = true) ||
                        it.tagName().equals("pStyle", ignoreCase = true)
                }
                ?.let { el ->
                    el.attr("w:val").ifBlank { el.attr("val") }.ifBlank { el.text() }
                }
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
