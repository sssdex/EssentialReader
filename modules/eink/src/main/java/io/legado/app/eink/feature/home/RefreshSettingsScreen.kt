package io.legado.app.eink.feature.home

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.designsystem.R as DesignSystemR
import io.legado.app.eink.designsystem.content.EInkHorizontalDivider
import io.legado.app.eink.designsystem.content.EInkListItem
import io.legado.app.eink.designsystem.content.EInkText
import io.legado.app.eink.designsystem.content.einkVerticalScroll
import io.legado.app.eink.designsystem.control.EInkButton
import io.legado.app.eink.designsystem.control.EInkSwitchRow
import io.legado.app.eink.designsystem.navigation.EInkOperationBar
import io.legado.app.eink.designsystem.navigation.EInkOperationBarIcon
import io.legado.app.eink.designsystem.refresh.EInkRefreshIntent
import io.legado.app.eink.designsystem.refresh.LocalEInkRefreshController
import io.legado.app.eink.designsystem.theme.EInkSpacing
import io.legado.app.eink.designsystem.theme.EInkTheme
import io.legado.app.eink.platform.DeviceRefreshController
import io.legado.app.eink.platform.OnyxFrontLight

/**
 * 刷新设置页（入口：「我的 → 刷新设置」，目的地
 * [io.legado.app.eink.app.EInkScreen.RefreshSettings]）：
 *
 * - 设备信息：机型、刷新后端（文石原生 / 系统 eink 服务 / sysfs 节点 /
 *   无接口）、Regal 支持 —— 只读展示运行期探测结果；
 * - 自动刷新编排总开关、翻页全刷间隔（每 4/6/10/20 页或关闭）、刷新档位
 *   覆盖（auto/fast/partial/full/regal）；
 * - 一键全刷（[EInkRefreshIntent.ClearGhosting]）。
 *
 * 无 ViewModel（对齐翻页设置 / 字体设置先例）：端口读写 + Compose 本地
 * 乐观状态。非文石设备同样可进入本页：信息区如实展示通用后端或「无硬件
 * 接口」，操作行按能力空操作，不影响正常使用。
 */
@Composable
fun RefreshSettingsRoute(onBack: () -> Unit) {
    val settings = EInkEngineRegistry.globalSettings
    val controller = LocalEInkRefreshController.current
    val profile = (controller as? DeviceRefreshController)?.profile
    var enabled by remember { mutableStateOf(settings.refreshControlEnabled) }
    var interval by remember { mutableStateOf(settings.fullRefreshPageInterval) }
    var modeOverride by remember { mutableStateOf(settings.refreshModeOverride) }
    val context = LocalContext.current
    val hasFrontLight = remember { OnyxFrontLight.available() }
    var warmLight by remember {
        mutableStateOf(if (hasFrontLight) OnyxFrontLight.currentWarm(context) else 0)
    }
    var coldLight by remember {
        mutableStateOf(if (hasFrontLight) OnyxFrontLight.currentCold(context) else 0)
    }
    val warmMax = remember { OnyxFrontLight.maxWarm() }
    val coldMax = remember { OnyxFrontLight.maxCold() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(EInkTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                contentAlignment = Alignment.Center,
            ) {
                EInkText(text = "刷新设置", style = EInkTheme.typography.titleLarge)
            }
            EInkHorizontalDivider()

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .einkVerticalScroll(),
            ) {
                SectionTitle("设备信息")
                InfoRow("设备", profile?.displayName ?: "未知设备")
                InfoRow("刷新后端", backendLabel(profile?.refreshBackend?.name))
                InfoRow(
                    "Regal 支持",
                    if (profile?.onyxRegalSupported == true) "支持" else "未检测到",
                )
                EInkHorizontalDivider()

                SectionTitle("刷新策略")
                EInkSwitchRow(
                    label = "自动刷新编排",
                    description = "关闭后使用系统默认刷新行为",
                    checked = enabled,
                    onToggle = {
                        val next = !enabled
                        settings.refreshControlEnabled = next
                        (controller as? DeviceRefreshController)?.releaseWaveform()
                        enabled = next
                    },
                )
                EInkHorizontalDivider()
                OptionRow(
                    label = "全刷间隔",
                    value = if (interval <= 0) "关闭" else "每 $interval 页",
                    onClick = {
                        val next = nextFullRefreshInterval(interval)
                        settings.fullRefreshPageInterval = next
                        interval = next
                    },
                )
                EInkHorizontalDivider()
                OptionRow(
                    label = "刷新档位",
                    value = refreshModeLabel(modeOverride),
                    onClick = {
                        val next = nextRefreshModeOverride(modeOverride)
                        settings.refreshModeOverride = next
                        (controller as? DeviceRefreshController)?.releaseWaveform()
                        modeOverride = next
                    },
                )
                EInkHorizontalDivider()

                if (hasFrontLight) {
                    SectionTitle("前光")
                    FrontLightRow(
                        label = "暖光",
                        value = warmLight,
                        max = warmMax,
                        onSet = { next ->
                            if (OnyxFrontLight.setWarm(context, next)) warmLight = next
                        },
                    )
                    EInkHorizontalDivider()
                    FrontLightRow(
                        label = "冷光",
                        value = coldLight,
                        max = coldMax,
                        onSet = { next ->
                            if (OnyxFrontLight.setCold(context, next)) coldLight = next
                        },
                    )
                    EInkHorizontalDivider()
                }

                if (!hasFrontLight && profile?.isOnyx == true) {
                    SectionTitle("前光")
                    OptionRow(
                        label = "前光亮度（系统设置）",
                        value = "打开系统显示设置",
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_DISPLAY_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                    )
                    EInkHorizontalDivider()
                }

                SectionTitle("手动操作")
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(EInkSpacing.m),
                ) {
                    EInkButton(
                        text = "立即全刷（清残影）",
                        onClick = { controller.requestRefresh(EInkRefreshIntent.ClearGhosting) },
                        modifier = Modifier.fillMaxWidth(),
                        height = 44.dp,
                    )
                }
                EInkHorizontalDivider()
            }

            EInkOperationBar(
                tabs = emptyList(),
                selectedTabIndex = 0,
                onTabSelect = {},
                navigationIcon = {
                    EInkOperationBarIcon(
                        icon = painterResource(DesignSystemR.drawable.eink_ic_arrow_back),
                        contentDescription = "返回",
                        label = "返回",
                        onClick = onBack,
                    )
                },
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    EInkText(
        text = text,
        style = EInkTheme.typography.titleMedium,
        color = EInkTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(
            start = EInkSpacing.m,
            end = EInkSpacing.m,
            top = EInkSpacing.m,
            bottom = EInkSpacing.xxs,
        ),
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    EInkListItem(
        headline = label,
        supportingText = value,
        trailing = null,
        headlineStyle = EInkTheme.typography.bodyLarge,
        contentPadding = PaddingValues(horizontal = EInkSpacing.m, vertical = EInkSpacing.s),
    )
}

@Composable
private fun OptionRow(label: String, value: String, onClick: () -> Unit) {
    EInkListItem(
        headline = label,
        supportingText = value,
        onClick = onClick,
        headlineStyle = EInkTheme.typography.titleMedium,
        contentPadding = PaddingValues(horizontal = EInkSpacing.m, vertical = EInkSpacing.m),
    )
}

/** 后端枚举名 → 展示文案。 */
internal fun backendLabel(backendName: String?): String = when (backendName) {
    "ONYX" -> "文石原生（Onyx EPD）"
    "EINK_SERVICE" -> "系统 eink 服务"
    "SYSFS_MODE" -> "sysfs 模式节点"
    "NONE" -> "无硬件接口（使用系统默认刷新）"
    else -> "未知"
}

/** 刷新档位覆盖值 → 展示文案。 */
internal fun refreshModeLabel(value: String?): String = when (value?.trim()?.lowercase()) {
    "fast" -> "快速（DU）"
    "partial" -> "局部（GU）"
    "full" -> "全刷（GC）"
    "regal" -> "Regal"
    else -> "自动"
}

/** 全刷间隔循环档位：4 → 6 → 10 → 20 → 关闭（0）→ 4。 */
internal fun nextFullRefreshInterval(current: Int): Int {
    val steps = listOf(4, 6, 10, 20, 0)
    val index = steps.indexOf(current)
    return steps[(index + 1).mod(steps.size)]
}

/** 刷新档位覆盖循环档位：auto → fast → partial → full → regal → auto。 */
internal fun nextRefreshModeOverride(current: String?): String {
    val steps = listOf("auto", "fast", "partial", "full", "regal")
    val index = steps.indexOf(current?.trim()?.lowercase())
    return steps[(index + 1).mod(steps.size)]
}

@Composable
private fun FrontLightRow(
    label: String,
    value: Int,
    max: Int,
    onSet: (Int) -> Unit,
) {
    val step = (max / 4).coerceAtLeast(1)
    Column(modifier = Modifier.fillMaxWidth()) {
        EInkText(
            text = "$label：$value / $max",
            style = EInkTheme.typography.bodyMedium,
            color = EInkTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(
                start = EInkSpacing.m,
                end = EInkSpacing.m,
                top = EInkSpacing.xs,
            ),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
        ) {
            EInkButton(
                text = "关闭",
                onClick = { onSet(0) },
                bordered = true,
                height = 38.dp,
                modifier = Modifier.weight(1f),
            )
            EInkButton(
                text = "-$step",
                onClick = { onSet((value - step).coerceAtLeast(0)) },
                bordered = true,
                height = 38.dp,
                modifier = Modifier.weight(1f),
            )
            EInkButton(
                text = "+$step",
                onClick = { onSet((value + step).coerceAtMost(max)) },
                bordered = true,
                height = 38.dp,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
