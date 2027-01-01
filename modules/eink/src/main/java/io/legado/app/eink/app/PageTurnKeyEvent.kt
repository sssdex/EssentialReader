package io.legado.app.eink.app

import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import android.view.KeyEvent.KEYCODE_DPAD_DOWN
import android.view.KeyEvent.KEYCODE_DPAD_LEFT
import android.view.KeyEvent.KEYCODE_DPAD_RIGHT
import android.view.KeyEvent.KEYCODE_DPAD_UP
import android.view.KeyEvent.KEYCODE_PAGE_DOWN
import android.view.KeyEvent.KEYCODE_PAGE_UP
import android.view.KeyEvent.KEYCODE_VOLUME_DOWN
import android.view.KeyEvent.KEYCODE_VOLUME_UP

/**
 * 翻页按键事件语义（纯函数）：阅读页与分页列表的自定义翻页键 + 音量键
 * 判定共用同一套，实参注入开关与模态在场状态——本函数不持有按键枢纽
 * 与设置端口（读取在同包 [hubPagingKeyEvent]）。
 *
 * 语义（判定优先级对齐宿主完整模式 ReadBookController.onKeyDown）：
 *  - 页内模态弹框在场（[io.legado.app.eink.designsystem.control.EInkModalPresence]）
 *    → 返回 false，按键放行系统；
 *  - 自定义键（[prevKeyCodes]/[nextKeyCodes]）**不受音量开关控制**：
 *    命中即翻页并消费——三项翻页输入（自定义键/音量键/滚轮）各自独立
 *    开关，自定义键优先于音量键判定（音量键被录为自定义键时按自定义
 *    方向生效，与完整模式一致）；
 *  - 标准翻页键（与完整模式阅读器 ReadBookController 的上一页/下一页
 *    键码对齐，**不含空格**）：PageUp/方向上/方向左 上一页，PageDown/
 *    方向下/方向右 下一页；不受音量开关控制，判定优先级在自定义键之后。
 *    翻页键先于 Compose 树交给枢纽，空格若算翻页键，输入框里敲空格会
 *    变成翻页，故不纳入。完整模式阅读器的媒体上一曲/下一曲是切章语义，
 *    不纳入翻页；
 *  - 音量+ 上一页、音量- 下一页（受 [volumePagingEnabled] 控制）；
 *  - 长按连翻：三类翻页键共享 [longPressRepeat] 策略——首按（repeatCount == 0）
 *    立即翻；长按后系统重复事件按策略触发：达到 startRepeat 才开始连翻，
 *    加速前每 2 次重复翻一页（较慢间隔），accelerateAfter 之后每次重复都翻
 *    （加速）；策略关闭时退回仅首按翻页；
 *  - 命中键（自定义/标准翻页键或生效中的音量键）抬起吞掉（true），
 *    保证按键对整体被消费；
 *  - 翻页边界不做判定：回调方（阅读页/各分页器）内部 canPage 守卫，
 *    到头不动作、按键仍被消费。
 */
/**
 * 长按连翻策略（纯数据）：硬件重复事件的 repeatCount 为 1,2,3…
 * 达到 [startRepeat] 后才翻第一页（等效长按延迟），[accelerateAfter] 之前
 * 每 2 次重复翻一页（间隔较慢），之后每次重复都翻（间隔减半，等效加速）。
 */
internal data class LongPressRepeatPolicy(
    val enabled: Boolean = true,
    val startRepeat: Int = 2,
    val accelerateAfter: Int = 6,
) {
    fun shouldRepeat(repeatCount: Int): Boolean {
        if (!enabled || repeatCount < startRepeat) return false
        if (repeatCount >= accelerateAfter) return true
        return (repeatCount - startRepeat) % 2 == 0
    }
}

internal fun pagingKeyEvent(
    action: Int,
    keyCode: Int,
    repeatCount: Int,
    volumePagingEnabled: Boolean,
    prevKeyCodes: Set<Int>,
    nextKeyCodes: Set<Int>,
    modalPresent: Boolean,
    onPageUp: () -> Unit,
    onPageDown: () -> Unit,
    longPressRepeat: LongPressRepeatPolicy = LongPressRepeatPolicy(),
): Boolean {
    if (modalPresent) return false
    val pageNow = repeatCount == 0 || longPressRepeat.shouldRepeat(repeatCount)
    val isPrev = keyCode in prevKeyCodes
    val isNext = keyCode in nextKeyCodes
    if (isPrev || isNext) {
        return when (action) {
            ACTION_DOWN -> {
                if (pageNow) {
                    if (isPrev) onPageUp() else onPageDown()
                }
                true
            }

            ACTION_UP -> true

            else -> false
        }
    }
    val isStandardPrev = keyCode == KEYCODE_PAGE_UP ||
        keyCode == KEYCODE_DPAD_UP ||
        keyCode == KEYCODE_DPAD_LEFT
    val isStandardNext = keyCode == KEYCODE_PAGE_DOWN ||
        keyCode == KEYCODE_DPAD_DOWN ||
        keyCode == KEYCODE_DPAD_RIGHT
    if (isStandardPrev || isStandardNext) {
        return when (action) {
            ACTION_DOWN -> {
                if (pageNow) {
                    if (isStandardPrev) onPageUp() else onPageDown()
                }
                true
            }

            ACTION_UP -> true

            else -> false
        }
    }
    if (!volumePagingEnabled) return false
    return when (action) {
        ACTION_DOWN -> when (keyCode) {
            KEYCODE_VOLUME_UP -> {
                if (pageNow) onPageUp()
                true
            }

            KEYCODE_VOLUME_DOWN -> {
                if (pageNow) onPageDown()
                true
            }

            else -> false
        }

        ACTION_UP ->
            keyCode == KEYCODE_VOLUME_UP || keyCode == KEYCODE_VOLUME_DOWN

        else -> false
    }
}
