package com.playhm.android.core.data.repository

import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.data.cache.PublicCacheCoordinator
import com.playhm.android.core.domain.repository.HomeRepository
import com.playhm.android.core.domain.repository.OfficialRepository
import com.playhm.android.core.domain.repository.ProjectRepository
import com.playhm.android.core.domain.repository.SystemRepository
import com.playhm.android.core.model.Article
import com.playhm.android.core.model.Banner
import com.playhm.android.core.model.PageData
import com.playhm.android.core.model.ProjectItem
import com.playhm.android.core.model.ProjectTab
import com.playhm.android.core.model.TreeChapter
import com.playhm.android.core.model.WxChapter
import com.playhm.android.core.network.client.WanHttpClient
import com.playhm.android.core.network.dto.ArticlePageDto
import com.playhm.android.core.network.dto.BannerDto
import com.playhm.android.core.network.dto.ProjectPageDto
import com.playhm.android.core.network.dto.ProjectTabDto
import com.playhm.android.core.network.dto.TreeDto
import com.playhm.android.core.network.dto.WxChapterDto
import com.playhm.android.core.network.mapper.WanMappers.toDomain
import com.playhm.android.core.network.policy.WanEndpoints
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.builtins.ListSerializer

@Singleton
class DefaultHomeRepository @Inject constructor(
    private val wanHttpClient: WanHttpClient,
    private val cache: PublicCacheCoordinator,
) : HomeRepository {

    private val bannerListSerializer = ListSerializer(BannerDto.serializer())

    /**
     * Banner failures degrade silently to `emptyList()` so Home article feed is never blocked
     * (1:1 parity with `next-play-hm` §5.4 "banner 失败是例外 —— 静默降级成空数组，不影响文章流").
     */
    override suspend fun getBanners(forceRefresh: Boolean): AppResult<List<Banner>> {
        val path = WanEndpoints.banners()
        val result = cache.fetchCached(
            cacheKey = "wan:$path",
            tag = "wan:banner",
            ttlMillis = PublicCacheCoordinator.PUBLIC_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = bannerListSerializer,
            networkFetch = { wanHttpClient.requestData(bannerListSerializer, path) },
            mapper = { list -> list.map { it.toDomain() } },
        )
        return when (result) {
            is AppResult.Success -> result
            is AppResult.Error -> AppResult.Success(emptyList())
        }
    }

    override suspend fun getHomeArticles(
        page: Int,
        forceRefresh: Boolean,
    ): AppResult<PageData<Article>> {
        val path = WanEndpoints.articleList(page)
        return cache.fetchCached(
            cacheKey = "wan:$path",
            tag = "wan:article",
            ttlMillis = PublicCacheCoordinator.PUBLIC_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = ArticlePageDto.serializer(),
            networkFetch = { wanHttpClient.requestData(ArticlePageDto.serializer(), path) },
            mapper = { dto ->
                PageData(
                    items = dto.datas.map { it.toDomain() },
                    over = dto.over,
                    total = dto.total,
                )
            },
        )
    }
}

@Singleton
class DefaultProjectRepository @Inject constructor(
    private val wanHttpClient: WanHttpClient,
    private val cache: PublicCacheCoordinator,
) : ProjectRepository {

    private val tabListSerializer = ListSerializer(ProjectTabDto.serializer())

    override suspend fun getProjectTabs(forceRefresh: Boolean): AppResult<List<ProjectTab>> {
        val path = WanEndpoints.projectTabs()
        return cache.fetchCached(
            cacheKey = "wan:$path",
            tag = "wan:project-tabs",
            ttlMillis = PublicCacheCoordinator.PUBLIC_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = tabListSerializer,
            networkFetch = { wanHttpClient.requestData(tabListSerializer, path) },
            mapper = { list -> list.map { it.toDomain() } },
        )
    }

    override suspend fun getProjectArticles(
        cid: Long,
        page: Int,
        forceRefresh: Boolean,
    ): AppResult<PageData<ProjectItem>> {
        val path = WanEndpoints.projectList(cid, page)
        return cache.fetchCached(
            cacheKey = "wan:$path",
            tag = "wan:project:$cid",
            ttlMillis = PublicCacheCoordinator.PUBLIC_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = ProjectPageDto.serializer(),
            networkFetch = { wanHttpClient.requestData(ProjectPageDto.serializer(), path) },
            mapper = { dto ->
                PageData(
                    items = dto.datas.map { it.toDomain() },
                    over = dto.over,
                    total = dto.total,
                )
            },
        )
    }
}

@Singleton
class DefaultOfficialRepository @Inject constructor(
    private val wanHttpClient: WanHttpClient,
    private val cache: PublicCacheCoordinator,
) : OfficialRepository {

    private val chapterListSerializer = ListSerializer(WxChapterDto.serializer())

    override suspend fun getWxChapters(forceRefresh: Boolean): AppResult<List<WxChapter>> {
        val path = WanEndpoints.wxChapters()
        return cache.fetchCached(
            cacheKey = "wan:$path",
            tag = "wan:wx-chapters",
            ttlMillis = PublicCacheCoordinator.PUBLIC_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = chapterListSerializer,
            networkFetch = { wanHttpClient.requestData(chapterListSerializer, path) },
            mapper = { list -> list.map { it.toDomain() } },
        )
    }

    override suspend fun getWxArticles(
        chapterId: Long,
        page: Int,
        forceRefresh: Boolean,
    ): AppResult<PageData<Article>> {
        val path = WanEndpoints.wxArticleList(chapterId, page)
        return cache.fetchCached(
            cacheKey = "wan:$path",
            tag = "wan:wx:$chapterId",
            ttlMillis = PublicCacheCoordinator.PUBLIC_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = ArticlePageDto.serializer(),
            networkFetch = { wanHttpClient.requestData(ArticlePageDto.serializer(), path) },
            mapper = { dto ->
                PageData(
                    items = dto.datas.map { it.toDomain() },
                    over = dto.over,
                    total = dto.total,
                )
            },
        )
    }
}

@Singleton
class DefaultSystemRepository @Inject constructor(
    private val wanHttpClient: WanHttpClient,
    private val cache: PublicCacheCoordinator,
) : SystemRepository {

    private val treeListSerializer = ListSerializer(TreeDto.serializer())

    override suspend fun getTreeChapters(forceRefresh: Boolean): AppResult<List<TreeChapter>> {
        val path = WanEndpoints.tree()
        return cache.fetchCached(
            cacheKey = "wan:$path",
            tag = "wan:tree",
            ttlMillis = PublicCacheCoordinator.TREE_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = treeListSerializer,
            networkFetch = { wanHttpClient.requestData(treeListSerializer, path) },
            mapper = { list -> list.map { it.toDomain() } },
        )
    }

    override suspend fun getChapterById(
        chapterId: Long,
        forceRefresh: Boolean,
    ): AppResult<TreeChapter?> = when (val result = getTreeChapters(forceRefresh)) {
        is AppResult.Success -> AppResult.Success(result.data.firstOrNull { it.id == chapterId })
        is AppResult.Error -> result
    }

    override suspend fun getTreeArticles(
        cid: Long,
        page: Int,
        forceRefresh: Boolean,
    ): AppResult<PageData<Article>> {
        val path = WanEndpoints.treeArticles(cid, page)
        val ttl = if (page == 0) {
            PublicCacheCoordinator.TREE_ARTICLES_TTL_MS
        } else {
            PublicCacheCoordinator.PUBLIC_TTL_MS
        }
        return cache.fetchCached(
            cacheKey = "wan:$path",
            tag = "wan:tree-articles:$cid",
            ttlMillis = ttl,
            forceRefresh = forceRefresh,
            serializer = ArticlePageDto.serializer(),
            networkFetch = { wanHttpClient.requestData(ArticlePageDto.serializer(), path) },
            mapper = { dto ->
                PageData(
                    items = dto.datas.map { it.toDomain() },
                    over = dto.over,
                    total = dto.total,
                )
            },
        )
    }
}
