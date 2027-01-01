package io.legado.app.eink.feature.reader

import io.legado.app.eink.designsystem.refresh.EInkRefreshIntent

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
        val refresh = visible || overlayVisible
        overlayVisible = visible
        return if (refresh) EInkRefreshIntent.Overlay else null
    }
}
