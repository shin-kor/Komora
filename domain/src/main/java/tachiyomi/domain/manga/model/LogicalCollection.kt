package tachiyomi.domain.manga.model

import exh.source.MERGED_SOURCE_ID

object LogicalCollection {
    const val URL_PREFIX = "komora-collection:"
    fun isCollection(manga: Manga): Boolean = manga.source == MERGED_SOURCE_ID && manga.url.startsWith(URL_PREFIX)
    fun belongsTo(manga: Manga, vendor: String): Boolean = isCollection(manga) && manga.url.startsWith("$URL_PREFIX$vendor:")
}
