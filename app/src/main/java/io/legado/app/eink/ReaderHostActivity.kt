package io.legado.app.eink

import android.Manifest
import android.content.res.Configuration
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.domain.gateway.AppUiConfigurationGateway
import io.legado.app.eink.bridge.EInkBridge
import io.legado.app.eink.contract.EInkHostActivity
import io.legado.app.help.http.LocalNetworkBlockedNotifier
import io.legado.app.ui.theme.rememberCustomFont
import io.legado.app.utils.eventBus.FlowEventBus
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/** 负责权限、字体与主题同步，入口由产品 Manifest 决定。 */
abstract class ReaderHostActivity : EInkHostActivity() {
    protected val appUiConfigurationGateway: AppUiConfigurationGateway =
        GlobalContext.get().get()

    private val localNetworkRequestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        // 未授权时提示授予方式（与完整模式 MainActivity 同文案同行为）
        if (!granted) toastOnUi(R.string.local_network_permission_required)
    }
    private var localNetworkPermissionJob: Job? = null

    override fun onInstallEngines() = EInkBridge.install()

    /**
     * 挂载为端口弹层的宿主 Activity（段评 WebView 等宿主 DialogFragment
     * 的事务宿主与生命周期作用域；见 EInkBridge.attachHostActivity）。
     * 基类 onCreate 为 final 编排，onStart/onStop 是可用的生命周期挂点。
     */
    override fun onStart() {
        super.onStart()
        EInkBridge.attachHostActivity(this)
        // Android 17 本地网络保护：书源/WebDAV 访问局域网被系统在网络栈拦截时，
        // 网络层兜底（LocalNetworkBlockedNotifier）置标记并发事件，由前台
        // Activity 领取后申请权限。完整模式在 MainActivity 领取；墨水屏模式
        // 常驻本 Activity，必须同样接住，否则用户只看到超时与 Toast 提示、
        // 永远等不到系统权限框（低版本隐式授予，不会触发申请）。
        requestLocalNetworkPermissionIfBlocked()
        localNetworkPermissionJob = lifecycleScope.launch {
            FlowEventBus.with<Unit>(EventBus.LOCAL_NETWORK_PERMISSION_REQUIRED).collect {
                requestLocalNetworkPermissionIfBlocked()
            }
        }
    }

    override fun onStop() {
        localNetworkPermissionJob?.cancel()
        localNetworkPermissionJob = null
        EInkBridge.detachHostActivity(this)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // 后台期间系统深浅色可能变化，回前台按当前配置复核主题感知缓存
        EInkBridge.onHostThemeChanged()
        // 后台期间失败置位的补授权标记，回到前台时领取（与 MainActivity.onResume 同位）
        requestLocalNetworkPermissionIfBlocked()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        EInkBridge.onHostThemeChanged()
    }

    private fun requestLocalNetworkPermissionIfBlocked() {
        if (!LocalNetworkBlockedNotifier.consumePermissionRequest()) return
        localNetworkRequestPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }

    /**
     * E-Ink 界面 UI 字体跟随宿主「外观 → 字体」（appFontPath）：复用
     * [rememberCustomFont] 的进程级缓存与异步加载（完整模式同一份缓存，
     * 跨模式往返首帧即命中）；字体文件加载完成前先以 null（平台默认）
     * 渲染，就位后重组替换。订阅网关状态流——完整模式改动字体后回到
     * E-Ink（Activity 未重建）也能实时生效。
     */
    @Composable
    override fun uiFontFamily(): FontFamily? {
        val configuration by appUiConfigurationGateway.configuration
            .collectAsStateWithLifecycle(appUiConfigurationGateway.currentConfiguration)
        return rememberCustomFont(configuration.theme.appFontPath)
    }
}
