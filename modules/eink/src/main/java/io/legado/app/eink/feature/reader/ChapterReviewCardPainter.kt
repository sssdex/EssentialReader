package io.legado.app.eink.feature.reader

import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import io.legado.app.eink.contract.ReaderImageSlot

/** 双栏、窄屏仍在原图框内排版。高度不足时先减少预览条数，保留标题与入口。 */
internal fun chapterPreviewRows(width: Float, height: Float, density: Float, available: Int): Int {
    if (width <= 0f || height <= 0f || density <= 0f) return 0
    val minimum = minOf(12f * density, width / 18f)
    return ((height / minimum - 2.3f) / 3.4f).toInt().coerceIn(0, available.coerceIn(0, 3))
}

/** 阅读画布与屏保共用同一套黑白文字排版。仅缓存本画笔最近一块卡片的测量结果。 */
internal class ChapterReviewCardPainter {
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        // 彩色表情字体会忽略文字颜色，也需要跟随墨水屏灰阶。
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
    }
    private class Label(val text: String, val x: Float, val baseline: Float, val size: Float, val bold: Boolean)
    private val labels = ArrayList<Label>(14)
    private val dividers = FloatArray(3)
    private var dividerCount = 0
    private var lastSlot: ReaderImageSlot? = null
    private var lastDensity = 0f
    private var lastFont = 0f

    fun draw(canvas: Canvas, slot: ReaderImageSlot, style: ReaderPageRenderStyle, fontPx: Float) {
        if (slot.x1 <= slot.x0 || slot.lineBottom <= slot.lineTop) return
        if (slot !== lastSlot || style.density != lastDensity || fontPx != lastFont) {
            layout(slot, style.density, fontPx)
            lastSlot = slot
            lastDensity = style.density
            lastFont = fontPx
        }
        val stroke = style.density.coerceAtLeast(1f)
        val inset = stroke * 1.5f
        val saved = canvas.save()
        canvas.clipRect(slot.x0, slot.lineTop, slot.x1, slot.lineBottom)
        paint.style = Paint.Style.FILL
        paint.color = style.backgroundColorArgb
        canvas.drawRect(slot.x0, slot.lineTop, slot.x1, slot.lineBottom, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = style.textColorArgb
        canvas.drawRect(slot.x0 + inset, slot.lineTop + inset, slot.x1 - inset, slot.lineBottom - inset, paint)
        for (i in 0 until dividerCount) {
            paint.strokeWidth = if (i == 0) stroke else 1f
            val pad = if (i == 0) inset else (slot.x1 - slot.x0) * .028f
            canvas.drawLine(slot.x0 + pad, dividers[i], slot.x1 - pad, dividers[i], paint)
        }
        paint.style = Paint.Style.FILL
        for (i in labels.indices) {
            val label = labels[i]
            setFont(label.size, label.bold)
            canvas.drawText(label.text, label.x, label.baseline, paint)
        }
        canvas.restoreToCount(saved)
    }

    private fun layout(slot: ReaderImageSlot, density: Float, fontPx: Float) {
        labels.clear()
        dividerCount = 0
        val card = requireNotNull(slot.nativeReview)
        val width = slot.x1 - slot.x0
        val height = slot.lineBottom - slot.lineTop
        val left = slot.x0 + width * .03f
        val right = slot.x1 - width * .03f
        val rows = chapterPreviewRows(width, height, density, card.previews.size)
        val preferred = fontPx.coerceIn(15f * density, 21f * density)
        val size = minOf(preferred, width / 14f, height / (2.3f + 3.4f * rows))
        val header = if (rows == 0) height else size * 2.2f
        val titleY = slot.lineTop + header / 2f
        val detail = when (card.count) {
            null -> "查看全部  ›"
            0 -> "暂无评论  ›"
            else -> "${card.count} 条评论  ›"
        }
        val titleEnd = label(detail, left + width * .43f, right, titleY, size * .88f, alignEnd = true)
        label(card.label, left, titleEnd - size * .4f, titleY, size * 1.08f, bold = true)
        if (rows == 0) return
        val rowHeight = (height - header) / rows
        for (i in 0 until rows) {
            val row = card.previews[i]
            val top = slot.lineTop + header + i * rowHeight
            dividers[dividerCount++] = top
            setFont(size, false)
            val split = if (rowHeight >= size * 4.35f) {
                paint.breakText(row.content, true, right - left, null)
            } else row.content.length
            val twoLines = split in 1 until row.content.length
            val authorY = top + rowHeight * .5f - size * (if (twoLines) 1.3f else .68f)
            val authorEnd = row.likes?.let {
                label("$it 赞", left + width * .6f, right, authorY, size * .8f, alignEnd = true) - size
            } ?: right
            label(row.author, left, authorEnd, authorY, size * .85f, bold = true)
            val bodyY = authorY + size * 1.32f
            if (twoLines) {
                label(row.content.substring(0, split), left, right, bodyY, size)
                label(row.content.substring(split), left, right, bodyY + size * 1.3f, size)
            } else {
                label(row.content, left, right, bodyY, size)
            }
        }
    }

    private fun setFont(size: Float, bold: Boolean) {
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        paint.textSize = size
    }

    private fun label(
        value: String, left: Float, right: Float, centerY: Float, size: Float,
        bold: Boolean = false, alignEnd: Boolean = false,
    ): Float {
        if (right <= left) return right
        setFont(size, bold)
        val text = TextUtils.ellipsize(value, paint, right - left, TextUtils.TruncateAt.END).toString()
        val x = if (alignEnd) right - paint.measureText(text) else left
        labels += Label(text, x, centerY - (paint.ascent() + paint.descent()) / 2f, size, bold)
        return x
    }
}
