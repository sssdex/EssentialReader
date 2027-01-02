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
    if (isRejectedChapterBody(text)) return true
    val trimmed = text.trim()
    if (trimmed.isEmpty() || trimmed.length > 300) return false
    return cachedErrorMarkers.any { trimmed.contains(it) }
}

private val cachedErrorMarkers = listOf(
    "获取正文失败",
    "加载正文失败",
    "加载正文出错",
    "章节是图片",
    "暂时不支持显示图片",
    "暂不支持显示图片",
    "已有数据，暂时不支持",
    "请先看小说章节",
    "不支持显示图片",
    // 书源侧访问限制/登录/VIP 提示：登录或次数重置后重下应可恢复
    "免登录访问次数已达上限",
    "访问次数已达上限",
    "请登录后",
    "登录后刷新",
    "VIP专属内容",
    "VIP收费章节",
    "开通VIP后可阅读",
)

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
