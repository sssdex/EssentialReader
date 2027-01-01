package io.legado.app.eink.bridge

import android.content.Context
import io.legado.app.eink.contract.AppUpdateEngine
import io.legado.app.eink.contract.ReaderEngine
import io.legado.app.eink.SourceLoginActivity

internal object ProductEngines {
    val reader: ReaderEngine get() = ReaderEngineImpl
    val updates: AppUpdateEngine? = null
    val login: ((String) -> Boolean)? = { key ->
        val activity = EInkBridge.hostActivity()
        activity?.startActivity(SourceLoginActivity.createIntent(activity, key))
        activity != null
    }
    val analyticsInitializer: ((Context) -> Unit)? = null
}
