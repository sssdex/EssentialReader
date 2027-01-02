package io.legado.app.model.webBook

import io.legado.app.data.entities.BookChapter
import io.legado.app.exception.NoStackTraceException

/** Only a complete, short error response qualifies. Never match prose by substring. */
internal fun isRejectedChapterBody(text: String): Boolean =
    text.length <= 48 && when (text.trim().trimEnd('。', '！', '!')) {
        "参数错误", "请求参数错误", "参数有误", "参数不正确" -> true
        else -> false
    }

/**
 * 保存在章节缓存里的“错误/不支持”占位文案（来源异常时被当正文落盘）：
 * 读取缓存时按未命中处理，打开章节/刷新后可重新拉取；用户手动编辑的缓存
 * 由调用方以 userEditStamp 排除。
 */
internal fun isInvalidCachedChapterBody(text: String): Boolean {
    // Avoid trimming or scanning a full novel chapter on every cache hit.
    if (text.length > 384) return false
    if (isRejectedChapterBody(text)) return true
    val body = text.trim()
    if (body.isEmpty() || body.length > 300) return false
    // Dialogues and narration mentioning a paywall are valid text.
    if (body.any { it in "“”「」『』" }) return false
    if (failurePrefixes.any { body.startsWith(it) }) return true
    if (imagePrefixes.any { body.startsWith(it) }) return true
    val notice = body.removePrefix("提示：").removePrefix("温馨提示：")
        .removePrefix("很抱歉，").trimStart()
    if (notice.startsWith("请登录后") || notice.startsWith("登录后刷新")) return true
    return limitNotice.containsMatchIn(notice) || vipNotice.containsMatchIn(notice)
}

private val failurePrefixes = listOf("获取正文失败", "加载正文失败", "加载正文出错")
private val imagePrefixes = listOf(
    "章节是图片", "本章节是图片", "该章节是图片", "已有数据，暂时不支持",
    "暂时不支持显示图片", "暂不支持显示图片", "不支持显示图片", "请先看小说章节",
)
private val limitNotice = Regex("""^(?:您|你)?(?:今日|今天|当日)?(?:的)?(?:免登录)?访问次数已达上限""")
private val vipNotice = Regex("""^(?:本章|本章节|该章节|此章节)?(?:为|是)?(?:VIP专属内容|VIP收费章节|开通VIP后可阅读)""", RegexOption.IGNORE_CASE)

internal class ChapterParametersRejected :
    NoStackTraceException("书源返回参数错误，请刷新目录或换源")

/** Never put a different chapter into the old cache slot if the TOC was reordered. */
internal fun matchingRefreshedChapter(old: BookChapter, chapters: List<BookChapter>): BookChapter? {
    if (old.title.isBlank() || old.isVolume) return null
    return chapters.getOrNull(old.index)?.takeIf {
        !it.isVolume && it.index == old.index && it.bookUrl == old.bookUrl &&
            it.title.trim() == old.title.trim() && it.url.isNotBlank()
    }
}
