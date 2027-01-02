package io.legado.app.model.webBook

import io.legado.app.data.entities.BookChapter
import io.legado.app.exception.NoStackTraceException

/** Only a complete, short error response qualifies. Never match prose by substring. */
internal fun isRejectedChapterBody(text: String): Boolean =
    text.length <= 48 && when (text.trim().trimEnd('。', '！', '!')) {
        "参数错误", "请求参数错误", "参数有误", "参数不正确" -> true
        else -> false
    }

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
