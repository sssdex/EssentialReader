package io.legado.app.eink.bridge

import android.net.Uri
import android.util.Base64
import io.legado.app.eink.contract.ReaderChapterReviewCard
import io.legado.app.eink.contract.ReaderChapterReviewPreview
import io.legado.app.feature.reader.core.model.ReaderElement
import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.legacy.LegacyReaderImageOptionsResolver
import kotlinx.coroutines.CancellationException
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.File
import java.util.IdentityHashMap

private const val MAX_SVG = 48 * 1024
private const val MAX_PREVIEWS = 3
private val reviewTotal = Regex("""^(\d{1,9})\s*条评论""")

internal class PreparedChapterReview(val action: String, val card: ReaderChapterReviewCard)
internal typealias ChapterReviews = Map<ReaderElement.Image, PreparedChapterReview>

/** 分页协程已取得插图尺寸。这时只读原图，结果随相同页对象在三章窗口中淘汰。 */
internal fun prepareChapterReviews(pages: List<ReaderPage>, cachedImage: (String) -> File?): ChapterReviews {
    var cards: IdentityHashMap<ReaderElement.Image, PreparedChapterReview>? = null
    for (page in pages) {
        for (element in page.elements) {
            if (element !is ReaderElement.Image || element.inline) continue
            val source = element.source
            val embedded = source.startsWith("data:image/svg+xml;", true)
            if (!embedded && !source.contains("/chapter_review_svg")) continue
            val action = element.action ?: LegacyReaderImageOptionsResolver.legacyScript(source) ?: continue
            val parsed = try {
                val url = extractReviewActionUrl(action) ?: continue
                parseReviewUrl(url) ?: continue
            } catch (_: IllegalArgumentException) {
                continue
            }
            if (parsed.kind != ReviewKind.CHAPTER) continue
            if (!embedded && (parsed.platform != ReviewPlatform.GUANGYU || !isGuangyuCard(source))) continue
            val label = if (parsed.platform == ReviewPlatform.MOYUE) "本章说" else "章节互动"
            val card = try {
                val svg = if (embedded) decodeInlineCard(source) else cachedImage(source)?.readCard()
                svg?.let { parseChapterReviewCard(it, label) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (cards == null) cards = IdentityHashMap()
            cards[element] = PreparedChapterReview(action, card ?: ReaderChapterReviewCard(label))
        }
    }
    return cards ?: emptyMap()
}

private fun isGuangyuCard(source: String): Boolean {
    val uri = Uri.parse(source.substringBefore('?').substringBefore(','))
    val host = uri.host?.lowercase() ?: return false
    return (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
        uri.userInfo == null && (host == "qingtian618.com" || host.endsWith(".qingtian618.com")) &&
        uri.path?.trimEnd('/') == "/chapter_review_svg"
}

private fun decodeInlineCard(source: String): String? {
    val start = source.indexOf(',')
    if (start !in 1..120 || !source.substring(0, start).endsWith(";base64", true)) return null
    val end = source.indexOf(',', start + 1).let { if (it < 0) source.length else it }
    if (end - start - 1 !in 1..MAX_SVG * 4 / 3) return null
    return String(Base64.decode(source.substring(start + 1, end), Base64.DEFAULT), Charsets.UTF_8)
}

private fun File.readCard(): String? {
    val size = length()
    if (size !in 1L..MAX_SVG.toLong()) return null
    val bytes = ByteArray(size.toInt())
    inputStream().use { stream -> java.io.DataInputStream(stream).readFully(bytes) }
    return String(bytes, Charsets.UTF_8)
}

/** 只读取根节点下的文本。两源的作者为左对齐粗体，点赞右对齐且可省略，正文可能分行。 */
internal fun parseChapterReviewCard(svg: String, label: String): ReaderChapterReviewCard? {
    if (svg.length > MAX_SVG || svg.contains("<!DOCTYPE", true)) return null
    val root = Jsoup.parse(svg, "", Parser.xmlParser()).children().firstOrNull() ?: return null
    if (root.tagName() != "svg") return null
    val rows = ArrayList<ReaderChapterReviewPreview>(MAX_PREVIEWS)
    var count: Int? = null
    var author = ""
    var likes: Int? = null
    val body = StringBuilder()
    fun finishRow() {
        if (author.isNotEmpty() && body.isNotEmpty()) {
            rows += ReaderChapterReviewPreview(author, body.toString(), likes)
        }
        body.clear()
        likes = null
    }
    for (node in root.children()) {
        if (node.tagName() != "text") continue
        val text = node.ownText().trim()
        if (text.isBlank()) continue
        when (node.attr("text-anchor")) {
            "middle" -> continue
            "end" -> if (author.isEmpty()) {
                count = reviewTotal.find(text)?.groupValues?.get(1)?.toIntOrNull()
            } else {
                likes = text.toIntOrNull()?.takeIf { it >= 0 }
            }
            else -> if (node.attr("font-weight") in boldWeights) {
                finishRow()
                if (rows.size == MAX_PREVIEWS) break
                author = text.take(96)
            } else if (author.isNotEmpty() && body.length < 512) {
                body.append(text.take(512 - body.length))
            }
        }
    }
    finishRow()
    // 光遇部分卡片在有真实评论时仍写 0 条，不能把占位数字当成实际总数。
    return ReaderChapterReviewCard(label, count?.takeIf { it >= rows.size }, rows)
}

private val boldWeights = setOf("bold", "700")
