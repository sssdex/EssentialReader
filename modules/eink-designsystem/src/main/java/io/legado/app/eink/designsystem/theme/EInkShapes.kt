package io.legado.app.eink.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import io.legado.app.eink.designsystem.theme.EInkShapes.large
import io.legado.app.eink.designsystem.theme.EInkShapes.medium
import io.legado.app.eink.designsystem.theme.EInkShapes.none
import io.legado.app.eink.designsystem.theme.EInkShapes.small

/**
 * Corner-radius scale for E-Ink optimized UI.
 *
 * E-Ink 只能呈现 16 级灰阶，圆角抗锯齿边缘会产生中间灰的毛边并留下残影，
 * 因此纯墨水屏主题全部使用直角矩形：所有档位都返回 0dp 的 [Shape]，保留
 * 旧名称只为避免改动大量调用点。
 *
 *  - [none]    0dp : sharp corners
 *  - [small]   0dp : 与 none 等价的直角
 *  - [medium]  0dp : 与 none 等价的直角
 *  - [large]   0dp : 与 none 等价的直角
 */
@Stable
data object EInkShapes {
    /** 0dp — sharp corners. */
    val none: Shape = RoundedCornerShape(0.dp)

    /** 0dp — 直角（与 [none] 相同，保留旧名避免改动调用点）。 */
    val small: Shape = RoundedCornerShape(0.dp)

    /** 0dp — 直角（与 [none] 相同，保留旧名避免改动调用点）。 */
    val medium: Shape = RoundedCornerShape(0.dp)

    /** 0dp — 直角（与 [none] 相同，保留旧名避免改动调用点）。 */
    val large: Shape = RoundedCornerShape(0.dp)

    /** 0dp — 直角（纯墨水屏不画胶囊圆角）。 */
    val capsule: Shape = RoundedCornerShape(0.dp)
}
