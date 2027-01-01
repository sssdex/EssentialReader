package io.legado.app.eink.bridge

import android.content.Context
import io.legado.app.eink.contract.AppUpdateEngine
import io.legado.app.eink.contract.ReaderEngine

internal object ProductEngines {
    val reader: ReaderEngine get() = ReaderEngineImpl
    val updates: AppUpdateEngine? = null
    val login: ((String) -> Boolean)? = null
    val analyticsInitializer: ((Context) -> Unit)? = null
}
