package io.legado.app.eink.feature.reader

import io.legado.app.eink.contract.ReaderImageSlot
import io.legado.app.eink.designsystem.refresh.EInkRefreshIntent

/** 原生章末文字、小气泡和紧凑评论条跟随正文刷新，普通插图单独清残影。 */
internal fun ReaderImageSlot.needsCleanup(fontPx: Float): Boolean =
    nativeReview == null && needsImageCleanup(x1 - x0, lineHeight, fontPx, source, action)

internal fun needsImageCleanup(
    width: Float,
    height: Float,
    fontPx: Float,
    source: String = "",
    action: String? = null,
): Boolean {
    if (fontPx <= 0f) return true
    if (width <= fontPx * 4 && height <= fontPx * 2) return false
    // 墨阅的神评条为 720×100，缩放到 Leaf5 页面宽度时约高 3 个字。
    val compactStrip = height > 0f && height <= fontPx * 4 && width >= height * 6 &&
        !action.isNullOrBlank() && source.startsWith("data:image/svg+xml", ignoreCase = true)
    return !compactStrip
}

/** One controller per reading session. Compose draws content changes independently. */
internal class ReaderRefreshPolicy {
    private var chapter = -1
    private var index = -1
    private var hadImages = false
    private var turns = 0
    private var overlayVisible = false

    fun page(chapterIndex: Int, pageIndex: Int, images: Boolean, interval: Int): EInkRefreshIntent? {
        val moved = chapterIndex != chapter || pageIndex != index
        if (!moved && images == hadImages) return null
        val nextChapter = chapter >= 0 && chapterIndex != chapter
        chapter = chapterIndex
        index = pageIndex
        hadImages = images
        if (moved) turns++
        // Keep image cleanup and one GC across a chapter boundary, not two consecutive GCs.
        if (images || nextChapter || (interval > 0 && turns >= interval)) {
            turns = 0
            return EInkRefreshIntent.FullRedraw
        }
        return EInkRefreshIntent.PageTurn
    }

    fun overlay(visible: Boolean): EInkRefreshIntent? {
        val refresh = visible != overlayVisible
        overlayVisible = visible
        return if (refresh) EInkRefreshIntent.Overlay else null
    }
}
