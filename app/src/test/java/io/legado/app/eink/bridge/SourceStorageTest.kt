package io.legado.app.eink.bridge

import android.app.Application
import androidx.room.Room
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import kotlin.system.measureNanoTime

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class SourceStorageTest {
    @Test
    fun batchReadPreservesSourceOrderAndDiscoveryParameters() {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao = db.bookSourceDao
            val sources = List(180) { index ->
                BookSource(bookSourceUrl = "https://example.org/$index", bookSourceName = "source $index",
                    customOrder = index, searchUrl = "/search?q={{key}}", enabled = true)
            }
            dao.insert(*sources.toTypedArray())
            fun individual() = dao.allEnabledPart.mapNotNull { dao.getBookSource(it.bookSourceUrl) }
            fun batch() = dao.allEnabled.inSearchOrder()
            assertEquals(individual().map { it.bookSourceUrl }, batch().map { it.bookSourceUrl })
            val old = mutableListOf<Long>()
            val fresh = mutableListOf<Long>()
            repeat(7) {
                old += measureNanoTime { assertEquals(180, individual().size) }
                fresh += measureNanoTime { assertEquals(180, batch().size) }
            }
            println("source DAO median micros individual=" + old.sorted()[3] / 1000 +
                " bulk=" + fresh.sorted()[3] / 1000)
            val record = SearchBook(bookUrl = "https://example.org/b,{\"method\":\"POST\"}",
                origin = sources.first().bookSourceUrl, variable = "{\"id\":\"abc\"}", tocUrl = "/toc?id=abc")
            db.searchBookDao.insert(listOf(record))
            val book = db.searchBookDao.getSearchBook(record.bookUrl)!!.toBook()
            assertEquals(record.bookUrl, book.bookUrl)
            assertEquals(record.variable, book.variable)
            assertEquals(record.tocUrl, book.tocUrl)
            assertEquals(record.origin, book.origin)
        } finally {
            db.close()
        }
    }
}
