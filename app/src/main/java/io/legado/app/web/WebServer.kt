package io.legado.app.web

internal interface WebServer {
    fun start()
    fun startWebSocket(wsPort: Int)
    fun stop()
}
