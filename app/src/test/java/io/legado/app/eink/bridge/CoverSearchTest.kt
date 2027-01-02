package io.legado.app.eink.bridge

import io.legado.app.data.entities.SearchBook
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CoverSearchTest {
    @Test fun timeoutDoesNotCancelOtherSources() = runBlocking {
        val slow = async { coverSourceResult(30) { awaitCancellation() } }
        val fast = async { coverSourceResult(1000) { listOf(SearchBook(bookUrl = "fast")) } }
        assertEquals(listOf("fast"), awaitAll(slow, fast).flatten().map { it.bookUrl })
    }

    @Test fun externalCancellationPropagates() {
        val failure = runCatching {
            runBlocking { coverSourceResult(1000) { throw CancellationException() } }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }

    @Test fun ignoresFormattingButRejectsAnotherAuthor() {
        assertTrue(matchesCoverBook("书名", "作者", "《书 名》", "作 者 著"))
        assertFalse(matchesCoverBook("书名", "作者", "书名", "他人"))
        assertFalse(matchesCoverBook("书名", "", "书名续", "作者"))
    }
}
