package io.legado.app.eink.feature.home

import org.junit.Assert.assertEquals
import org.junit.Test

/** 缓存管理页纯函数：体积格式化。 */
class CacheManageUiLogicTest {

    @Test
    fun `字节格式化到 B KB MB GB`() {
        assertEquals("0 B", formatCacheSize(0))
        assertEquals("0 B", formatCacheSize(-1))
        assertEquals("512 B", formatCacheSize(512))
        assertEquals("1.0 KB", formatCacheSize(1024))
        assertEquals("1.5 KB", formatCacheSize(1536))
        assertEquals("1.0 MB", formatCacheSize(1024L * 1024))
        assertEquals("2.5 MB", formatCacheSize((2.5 * 1024 * 1024).toLong()))
        assertEquals("1.0 GB", formatCacheSize(1024L * 1024 * 1024))
    }
}
