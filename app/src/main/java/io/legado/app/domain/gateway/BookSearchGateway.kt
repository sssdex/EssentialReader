package io.legado.app.domain.gateway

import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.model.BookSearchScope

interface BookSearchGateway {
    /** Full rows in dispatch order when the store can fetch the scope in bulk. */
    suspend fun loadSearchSources(scope: BookSearchScope): List<BookSource>? = null

    suspend fun getBookSourceParts(scope: BookSearchScope): List<BookSourcePart>
    suspend fun getBookSource(sourceUrl: String): BookSource?
    suspend fun saveSearchBooks(books: List<SearchBook>)
}
