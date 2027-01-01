package io.legado.app.eink.feature.common

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 墨水屏灰阶抖动（16 级，Floyd–Steinberg）。
 *
 * 墨水屏只能显示 16 级灰阶，普通彩色封面直接经系统灰度转换后大面积渐变会
 * 出现断层/色带，中灰区域要么糊成一块要么丢失细节。这里先按亮度公式转灰，
 * 再用 Floyd–Steinberg 误差扩散把量化误差摊到右/左下/下/右下邻居，保留
 * 灰度层次且输出严格落在 16 级（0, 17, 34, …, 255）。
 *
 * 纯像素函数与 Android Bitmap 解耦，JVM 单测可直接验证；alpha 原样保留。
 */
internal const val EINK_GRAY_LEVELS = 16
private const val GRAY_STEP = 255f / (EINK_GRAY_LEVELS - 1)

internal fun ditherToEInkGray(pixels: IntArray, width: Int, height: Int): IntArray {
    if (width <= 0 || height <= 0 || pixels.size < width * height) return pixels
    val out = pixels.copyOf()
    val buf = FloatArray(width * height)
    for (i in 0 until width * height) {
        val p = pixels[i]
        val r = (p ushr 16) and 0xFF
        val g = (p ushr 8) and 0xFF
        val b = p and 0xFF
        buf[i] = 0.299f * r + 0.587f * g + 0.114f * b
    }
    for (y in 0 until height) {
        for (x in 0 until width) {
            val idx = y * width + x
            val old = buf[idx].coerceIn(0f, 255f)
            val quantized = (old / GRAY_STEP).roundToInt().coerceIn(0, EINK_GRAY_LEVELS - 1) * GRAY_STEP
            val err = old - quantized
            buf[idx] = quantized
            if (x + 1 < width) buf[idx + 1] += err * 7f / 16f
            if (y + 1 < height) {
                if (x > 0) buf[idx + width - 1] += err * 3f / 16f
                buf[idx + width] += err * 5f / 16f
                if (x + 1 < width) buf[idx + width + 1] += err * 1f / 16f
            }
            val gray = quantized.roundToInt().coerceIn(0, 255)
            val a = (pixels[idx] ushr 24) and 0xFF
            out[idx] = (a shl 24) or (gray shl 16) or (gray shl 8) or gray
        }
    }
    return out
}

/**
 * 把封面原始字节解码、限制最大边长、做 16 级灰阶抖动并重新编码为 PNG。
 * 失败返回 null，调用方回退原始字节，保证坏图/动图不会让封面加载失败。
 */
internal suspend fun ditherCoverBytes(
    bytes: ByteArray,
    maxDimension: Int = 1280,
): ByteArray? = withContext(Dispatchers.Default) {
    try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxDimension) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: return@withContext null
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        bitmap.recycle()
        val dithered = ditherToEInkGray(pixels, w, h)
        val output = Bitmap.createBitmap(dithered, w, h, Bitmap.Config.ARGB_8888)
        val stream = ByteArrayOutputStream()
        output.compress(Bitmap.CompressFormat.PNG, 100, stream)
        output.recycle()
        stream.toByteArray()
    } catch (_: Throwable) {
        null
    }
}

/** 全站图片统一去色（保留 alpha）；缓存同步路径与异步路径共用。 */
internal val EInkGrayscaleColorFilter: ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix().apply { setToSaturation(0f) }
)
