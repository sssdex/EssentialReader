package io.legado.app.eink.bridge

import android.content.Context
import io.legado.app.eink.contract.AppUpdateEngine
import io.legado.app.eink.contract.ReaderEngine
import io.legado.app.eink.SourceLoginActivity
import io.legado.app.utils.FirebaseManager

internal object ProductEngines {
    val reader: ReaderEngine get() = ComicReaderEngine
    val updates: AppUpdateEngine? get() = AppUpdateEngineImpl
    val login: ((String) -> Boolean)? = { key ->
        val activity = EInkBridge.hostActivity()
        activity?.startActivity(SourceLoginActivity.createIntent(activity, key))
        activity != null
    }
    val analyticsInitializer: ((Context) -> Unit)? = FirebaseManager::init
}
