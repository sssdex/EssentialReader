package io.legado.app.eink

import android.content.Context
import android.content.Intent
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfigStore
import io.legado.app.ui.main.MainIntent

class EInkMainActivity : ReaderHostActivity() {
    override fun onExitToFullMode(context: Context) {
        // E-Ink 存续期间没有完整模式的 BaseActivity 在同步网关的系统
        // 深浅色状态（跟随系统的完整模式依赖它），退出前补偿一次。深浅
        // 读基类跟踪的 State——入口包装冻结了 resources.configuration，
        // 存续期间切换系统深浅后它是旧值
        appUiConfigurationGateway.synchronizeSystemDarkTheme(isSystemDarkTheme)
        // 完整模式（View UI）——导入导出等管理功能在完整模式中完成，
        // 再次进入经 我的 页顶部「墨水屏模式」开关。退出只关 eInkMode（模式
        // 状态），「墨水屏显示」门控不受影响——条目仍显示、开关已回弹：
        // 同步写 AppConfigStore 无竞态，preferencesFlow 派生的 LabSettings 流
        // 会随之更新；MainActivity 冷启动分流立即读该键，不会被弹回
        AppConfigStore.putBoolean(PreferKey.eInkMode, false)
        // 不能显式指向 MainActivity：切换图标后该组件被禁用，
        // 须解析当前启用的 launcher 组件（主类或 Launcher 别名）
        context.startActivity(
            MainIntent.createLauncherIntent(context)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
    }
}
