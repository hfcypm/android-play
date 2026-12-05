package com.playhm.android.core.model

/**
 * Domain models (1:1 parity with `next-play-hm/src/lib/wan/models.ts`).
 */

/** Article item shared by Home feed, Official accounts, System secondary list, and My Shares. */
data class Article(
    val id: Long,
    val title: String,
    val author: String,
    /** Concatenated `superChapterName/chapterName` */
    val chapter: String,
    /** Raw `niceDate` string */
    val time: String,
    val desc: String,
    val link: String,
    val collect: Boolean = false,
)

/** Favorite/collected article item: includes `originId` required for uncollecting. */
data class CollectArticle(
    val id: Long,
    val title: String,
    val author: String,
    val chapter: String,
    val time: String,
    val desc: String,
    val link: String,
    /** Original article id before collecting; `-1` if manually added without origin. */
    val originId: Long,
) {
    fun toArticle(): Article = Article(
        id = id,
        title = title,
        author = author,
        chapter = chapter,
        time = time,
        desc = desc,
        link = link,
    )
}

/** Home carousel banner. */
data class Banner(
    val id: Long,
    val title: String,
    val imageUrl: String,
    val link: String,
)

/** Project category tab. */
data class ProjectTab(
    val id: Long,
    val name: String,
)

/** Project item with cover image. */
data class ProjectItem(
    val id: Long,
    val title: String,
    val desc: String,
    val cover: String,
    val author: String,
    val time: String,
    val link: String,
)

/** Knowledge hierarchy primary chapter + nested secondary sections. */
data class TreeChapter(
    val id: Long,
    val name: String,
    val sections: List<TreeSection>,
)

data class TreeSection(
    val id: Long,
    val name: String,
)

/** Generic paginated result: `over == false && items.isNotEmpty()` means more pages exist. */
data class PageData<out T>(
    val items: List<T>,
    val over: Boolean,
    val total: Int? = null,
) {
    val hasNextPage: Boolean
        get() = !over && items.isNotEmpty()
}

/** Official WeChat account chapter. */
data class WxChapter(
    val id: Long,
    val name: String,
)

/** Logged-in WanAndroid user profile + coin summary. */
data class User(
    val id: Long,
    val username: String,
    val nickname: String,
    val email: String,
    val icon: String,
    val coinCount: Int,
    val level: Int,
    val rank: Int,
) {
    /** Nickname preferred, falling back to username (`userDisplayName` in next-play-hm). */
    val displayName: String
        get() = nickname.trim().ifEmpty { username }
}

/** Coin transaction record (`/lg/coin/list/{page}/json`). */
data class CoinRecord(
    val id: Long,
    val coinCount: Int,
    /** Millisecond epoch timestamp */
    val date: Long,
    val desc: String,
    val reason: String,
)

/** Coin leaderboard entry (`/coin/rank/{page}/json`). */
data class CoinRankEntry(
    val userId: Long,
    val username: String,
    val nickname: String,
    val rank: Int,
    val coinCount: Int,
    val level: Int,
) {
    val displayName: String
        get() = nickname.trim().ifEmpty { username }
}

/** Local browsing history entry (`HistoryEntry` in `next-play-hm/src/lib/history.ts`). */
data class HistoryEntry(
    val link: String,
    val title: String,
    val visitedAt: Long,
)
