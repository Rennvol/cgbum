package eu.kanade.tachiyomi.extension.id.magadaxx

import eu.kanade.tachiyomi.source.model.FilterList
import keiyoushi.annotation.Source
import keiyoushi.network.Fetch
import keiyoushi.network.get
import keiyoushi.network.rateLimit
import keiyoushi.source.KeiSource
import keiyoushi.source.model.MangasPage
import keiyoushi.source.model.Page
import keiyoushi.source.model.SChapter
import keiyoushi.source.model.SManga
import keiyoushi.source.model.SMangaUpdate
import keiyoushi.utils.parseAs
import keiyoushi.utils.tryParse
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.time.Instant

@Source
abstract class MagaDaxX : KeiSource() {

    override fun OkHttpClient.Builder.configureClient() = apply { rateLimit(3) }

    private val groupId = "9c1485d9-9736-4f07-b58f-ffd4ff02e68f" // Mus World
    private val apiBase = "https://api.mangadex.org"

    /** Sumber "MagaDaxX" = seluruh MangaDex; sumber "(Mus World)" dibatasi ke grup itu. */
    private val musWorldOnly: Boolean get() = name.contains("Mus World")
    private val perPage = 20
    private val ratings = listOf("safe", "suggestive", "erotica", "pornographic")

    private fun mangaIdOf(manga: SManga): String = manga.url.substringAfterLast("/")

    private suspend fun mangaList(
        page: Int,
        order: String,
        query: String? = null,
        filters: FilterList = FilterList(),
    ): MangasPage {
        val offset = (page - 1) * perPage
        val url = "$apiBase/manga".toHttpUrl().newBuilder()
            .addQueryParameter("availableTranslatedLanguage[]", "id")
            .addQueryParameter("includes[]", "cover_art")
            .addQueryParameter("order[$order]", "desc")
            .addQueryParameter("limit", "$perPage")
            .addQueryParameter("offset", "$offset")
        ratings.forEach { url.addQueryParameter("contentRating[]", it) }
        if (musWorldOnly) url.addQueryParameter("group", groupId)
        if (!query.isNullOrBlank()) url.addQueryParameter("title", query)
        filters.filterIsInstance<StatusFilter>().firstOrNull()?.value?.takeIf { it.isNotEmpty() }
            ?.let { url.addQueryParameter("status[]", it) }
        filters.filterIsInstance<TagList>().forEach { it.addToUrl(url) }
        val dto = client.get(url.build(), Fetch.XHR).parseAs<MangaListResponse>()
        return MangasPage(dto.data.map { it.toSManga() }, offset + dto.data.size < dto.total)
    }

    override suspend fun getPopularMangaList(page: Int): MangasPage = mangaList(page, "followedCount")

    override suspend fun getLatestMangaList(page: Int): MangasPage = mangaList(page, "latestUploadedChapter")

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val order = filters.filterIsInstance<SortFilter>().firstOrNull()?.value
            ?: if (query.isBlank()) "followedCount" else "relevance"
        val sort = if (query.isBlank()) order else "relevance"
        return mangaList(page, sort, query, filters)
    }

    override fun getFilterList(data: JsonElement?): FilterList = FilterList(mangaFilters())

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val mangaId = mangaIdOf(manga)
        return SMangaUpdate(
            manga = {
                if (!fetchDetails) {
                    manga
                } else {
                    val url = "$apiBase/manga/$mangaId".toHttpUrl().newBuilder()
                        .addQueryParameter("includes[]", "cover_art")
                        .addQueryParameter("includes[]", "author")
                        .addQueryParameter("includes[]", "artist")
                        .build()
                    client.get(url, Fetch.XHR).parseAs<MangaResponse>().data?.toSMangaDetails() ?: manga
                }
            },
            chapters = {
                if (!fetchChapters) {
                    chapters
                } else {
                    // MangaDex sering menandai manga "tersedia bahasa id" padahal semua chapter id-nya
                    // sudah dihapus/DMCA (isUnavailable=true) → daftar kosong. Fallback ke bahasa lain.
                    val id = fetchChapters(mangaId, "id")
                    (id.ifEmpty { fetchChapters(mangaId, null) })
                        .map { it.toSChapter() }
                        .sortedByDescending { it.number ?: 0.0 }
                }
            },
        )
    }

    /** [lang] null = semua bahasa (fallback kalau chapter bahasa Indonesia tidak tersedia). */
    private suspend fun fetchChapters(mangaId: String, lang: String?): List<ChapterData> {
        // /feed: satu panggilan, limit besar (endpoint /chapter dibatasi 100 untuk query non-feed).
        val url = "$apiBase/manga/$mangaId/feed".toHttpUrl().newBuilder()
            .addQueryParameter("order[chapter]", "desc")
            .addQueryParameter("order[volume]", "desc")
            .addQueryParameter("limit", "500")
            .addQueryParameter("includes[]", "scanlation_group")
        if (lang != null) url.addQueryParameter("translatedLanguage[]", lang)
        ratings.forEach { url.addQueryParameter("contentRating[]", it) }
        url.addQueryParameter("includeFuturePublishAt", "0")
            .addQueryParameter("includeEmptyPages", "0")
        return client.get(url.build(), Fetch.XHR).parseAs<ChapterListResponse>().data
            .filter { it.attributes?.isUnavailable != true }
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val chapterId = chapter.url.substringAfterLast("/")
        val url = "$apiBase/at-home/server/$chapterId".toHttpUrl()
        val dto = client.get(url, Fetch.XHR, CacheControl.FORCE_NETWORK).parseAs<AtHomeResponse>()
        val host = dto.baseUrl
        val hash = dto.chapter.hash
        return dto.chapter.data.mapIndexed { i, file ->
            Page(i, imageUrl = "$host/data/$hash/$file")
        }
    }

    override fun getMangaUrl(manga: SManga): String = "https://mangadex.org/title/${mangaIdOf(manga)}"

    override fun getChapterUrl(chapter: SChapter): String = "https://mangadex.org" + chapter.url

    override fun getImageRequest(page: Page): Request = Request.Builder().url(page.imageUrl!!).headers(headers).build()

    private fun MangaData.toSManga(): SManga = SManga(
        url = "/manga/$id",
        title = title,
        thumbnailUrl = coverUrl(),
    )

    private fun MangaData.toSMangaDetails(): SManga = SManga(
        url = "/manga/$id",
        title = title,
        thumbnailUrl = coverUrl(),
        author = relationships.firstOrNull { it.type == "author" }?.attributes?.name,
        artist = relationships.firstOrNull { it.type == "artist" }?.attributes?.name,
        status = when (attributes?.status) {
            "ongoing" -> SManga.Status.ONGOING
            "completed" -> SManga.Status.COMPLETED
            "hiatus" -> SManga.Status.ON_HIATUS
            "cancelled" -> SManga.Status.CANCELLED
            else -> SManga.Status.UNKNOWN
        },
        genres = attributes?.tags?.mapNotNull { it.attributes?.name?.get("en") }.orEmpty(),
        description = buildString {
            val desc = attributes?.description?.get("id") ?: attributes?.description?.get("en").orEmpty()
            if (desc.isNotBlank()) append(desc)
            val alt = attributes?.altTitles?.mapNotNull { it["id"] ?: it["en"] }?.joinToString(", ").orEmpty()
            if (alt.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append("Alt: $alt")
            }
        },
    )

    private val MangaData.title: String
        get() = attributes?.title?.get("id")
            ?: attributes?.altTitles?.firstNotNullOfOrNull { it["id"] }
            ?: attributes?.title?.get("en")
            ?: attributes?.altTitles?.firstNotNullOfOrNull { it["en"] }
            ?: attributes?.title?.values?.firstOrNull()
            ?: id

    private fun MangaData.coverUrl(): String? = relationships.firstOrNull { it.type == "cover_art" }?.attributes?.fileName?.let { fn ->
        "https://uploads.mangadex.org/covers/$id/$fn.512.jpg"
    }

    private fun ChapterData.toSChapter(): SChapter {
        val a = attributes
        val vol = a?.volume?.takeIf { it.isNotBlank() }?.let { "Vol.$it " } ?: ""
        val ch = a?.chapter?.takeIf { it.isNotBlank() }?.let { "Ch.$it" } ?: "Oneshot"
        val lang = a?.translatedLanguage?.takeIf { it.isNotBlank() && it != "id" }?.let { " [$it]" } ?: ""
        val t = a?.title?.takeIf { it.isNotBlank() }?.let { " - $it" } ?: ""
        return SChapter(
            url = "/chapter/$id",
            name = "$vol$ch$lang$t".trim(),
            number = a?.chapter?.toDoubleOrNull(),
            dateUpload = a?.publishAt?.let { Instant.tryParse(it) } ?: 0L,
            scanlators = relationships.filter { it.type == "scanlation_group" }.mapNotNull { it.attributes?.name },
        )
    }

    @Serializable
    class MangaResponse(val result: String = "", val data: MangaData? = null)

    @Serializable
    class MangaListResponse(
        val result: String = "",
        val data: List<MangaData> = emptyList(),
        val total: Int = 0,
    )

    @Serializable
    class MangaData(
        val id: String = "",
        val attributes: MangaAttributes? = null,
        val relationships: List<Relation> = emptyList(),
    )

    @Serializable
    class MangaAttributes(
        val title: Map<String, String> = emptyMap(),
        val altTitles: List<Map<String, String>> = emptyList(),
        val description: Map<String, String> = emptyMap(),
        val status: String? = null,
        val tags: List<Tag> = emptyList(),
    )

    @Serializable
    class Tag(val attributes: TagAttr? = null)

    @Serializable
    class TagAttr(val name: Map<String, String> = emptyMap())

    @Serializable
    class Relation(
        val id: String = "",
        val type: String = "",
        val attributes: RelationAttr? = null,
    )

    @Serializable
    class RelationAttr(
        val fileName: String? = null,
        val name: String? = null,
    )

    @Serializable
    class ChapterListResponse(val result: String = "", val data: List<ChapterData> = emptyList())

    @Serializable
    class ChapterData(
        val id: String = "",
        val attributes: ChapterAttr? = null,
        val relationships: List<Relation> = emptyList(),
    )

    @Serializable
    class ChapterAttr(
        val title: String? = null,
        val volume: String? = null,
        val chapter: String? = null,
        val publishAt: String? = null,
        val translatedLanguage: String? = null,
        val isUnavailable: Boolean = false,
    )

    @Serializable
    class AtHomeResponse(val baseUrl: String = "", val chapter: AtHomeChapter = AtHomeChapter())

    @Serializable
    class AtHomeChapter(val hash: String = "", val data: List<String> = emptyList())
}
