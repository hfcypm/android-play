package com.playhm.android.core.network.mapper

import com.playhm.android.core.model.Article
import com.playhm.android.core.model.Banner
import com.playhm.android.core.model.CoinRankEntry
import com.playhm.android.core.model.CoinRecord
import com.playhm.android.core.model.CollectArticle
import com.playhm.android.core.model.ProjectItem
import com.playhm.android.core.model.ProjectTab
import com.playhm.android.core.model.TreeChapter
import com.playhm.android.core.model.TreeSection
import com.playhm.android.core.model.User
import com.playhm.android.core.model.WxChapter
import com.playhm.android.core.network.dto.ArticleDto
import com.playhm.android.core.network.dto.BannerDto
import com.playhm.android.core.network.dto.CoinInfoDto
import com.playhm.android.core.network.dto.CoinRankEntryDto
import com.playhm.android.core.network.dto.CoinRecordDto
import com.playhm.android.core.network.dto.CollectArticleDto
import com.playhm.android.core.network.dto.ProjectDto
import com.playhm.android.core.network.dto.ProjectTabDto
import com.playhm.android.core.network.dto.TreeDto
import com.playhm.android.core.network.dto.UserDto
import com.playhm.android.core.network.dto.WxChapterDto

/**
 * DTO -> Domain model mappers
 * (1:1 parity with `next-play-hm/src/lib/wan/mappers/*.ts`).
 */
object WanHtmlTextCleaner {
    private val htmlTagRegex = Regex("<[^>]+>")
    private val numericEntityRegex = Regex("&#(\\d+);")
    private val hexEntityRegex = Regex("&#[xX]([0-9a-fA-F]+);")

    fun clean(raw: String): String {
        if (raw.isEmpty()) return raw
        val withoutTags = if (raw.contains('<')) raw.replace(htmlTagRegex, "") else raw
        if (!withoutTags.contains('&')) return withoutTags
        return withoutTags
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&ldquo;", "“")
            .replace("&rdquo;", "”")
            .replace("&lsquo;", "‘")
            .replace("&rsquo;", "’")
            .replace("&middot;", "·")
            .replace("&nbsp;", " ")
            .replace(numericEntityRegex) { m ->
                m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
            }
            .replace(hexEntityRegex) { m ->
                m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
            }
    }
}

object WanMappers {
    const val ANONYMOUS_AUTHOR = "匿名作者"

    private fun resolveAuthor(author: String, shareUser: String): String = when {
        author.isNotEmpty() -> author
        shareUser.isNotEmpty() -> shareUser
        else -> ANONYMOUS_AUTHOR
    }

    private fun resolveChapter(superChapter: String, chapter: String): String = when {
        superChapter.isNotEmpty() && chapter.isNotEmpty() -> "$superChapter/$chapter"
        superChapter.isNotEmpty() -> superChapter
        else -> chapter
    }

    private fun cleanHtmlEntities(raw: String): String = WanHtmlTextCleaner.clean(raw)

    fun ArticleDto.toDomain(): Article = Article(
        id = id,
        title = cleanHtmlEntities(title),
        author = resolveAuthor(author, shareUser),
        chapter = resolveChapter(superChapterName, chapterName),
        time = niceDate,
        desc = cleanHtmlEntities(desc),
        link = link,
        collect = collect,
    )

    /**
     * Collect item: non-positive `originId` normalizes to `-1` (WanAndroid uncollect contract).
     */
    fun CollectArticleDto.toDomain(): CollectArticle = CollectArticle(
        id = id,
        title = cleanHtmlEntities(title),
        author = resolveAuthor(author, shareUser),
        chapter = resolveChapter(superChapterName, chapterName),
        time = niceDate,
        desc = cleanHtmlEntities(desc),
        link = link,
        originId = if (originId > 0L) originId else -1L,
    )

    fun BannerDto.toDomain(): Banner = Banner(
        id = id,
        title = cleanHtmlEntities(title),
        imageUrl = imagePath,
        link = url,
    )

    fun ProjectTabDto.toDomain(): ProjectTab = ProjectTab(
        id = id,
        name = cleanHtmlEntities(name),
    )

    fun ProjectDto.toDomain(): ProjectItem = ProjectItem(
        id = id,
        title = cleanHtmlEntities(title),
        desc = cleanHtmlEntities(desc),
        cover = envelopePic,
        author = resolveAuthor(author, shareUser),
        time = niceDate,
        link = link,
    )

    fun TreeDto.toDomain(): TreeChapter = TreeChapter(
        id = id,
        name = cleanHtmlEntities(name),
        sections = children.map { child ->
            TreeSection(
                id = child.id,
                name = cleanHtmlEntities(child.name),
            )
        },
    )

    fun WxChapterDto.toDomain(): WxChapter = WxChapter(
        id = id,
        name = cleanHtmlEntities(name),
    )

    fun UserDto.toDomain(coinInfo: CoinInfoDto? = null): User = User(
        id = id,
        username = username,
        nickname = nickname,
        email = email,
        icon = icon,
        coinCount = coinInfo?.coinCount ?: coinCount,
        level = coinInfo?.level ?: 0,
        rank = coinInfo?.rank ?: 0,
    )

    fun CoinRecordDto.toDomain(): CoinRecord = CoinRecord(
        id = id,
        coinCount = coinCount,
        date = date,
        desc = desc,
        reason = reason,
    )

    fun CoinRankEntryDto.toDomain(): CoinRankEntry = CoinRankEntry(
        userId = userId,
        username = username,
        nickname = nickname,
        rank = rank,
        coinCount = coinCount,
        level = level,
    )
}
